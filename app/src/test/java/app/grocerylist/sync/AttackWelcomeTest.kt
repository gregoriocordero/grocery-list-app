package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.LinkResult
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Welcome
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Can the welcome checks be got around? A failing test is a finding. */
@RunWith(RobolectricTestRunner::class)
class AttackWelcomeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(201))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 201) { ATTACK_NOW }
        c.setUp()
    }

    private fun bundleOn(url: String): Int = runBlocking {
        relays.query(listOf(url), Filter(kinds = listOf(GROCERY_KIND), authors = listOf(Hex.encode(c.creator.publicKey)), dTags = listOf(Derive.dBundle(c.listId16))))
            .values.sumOf { it.events.size }
    }

    /** The creator removes member 1 while two relays are down; they come back. The bundle must reach them (the joiner reads only the link hosts). */
    @Test
    fun theCreatorGivesTheBundleToRelaysThatMissedIt() = runBlocking {
        val creator = c.creatorPhone
        val a = c.urls[0]; val b = c.urls[1]
        listOf(a, b).forEach { relays.relay(it).refuse = true }
        val removal = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertTrue("$removal", removal is Remove.Made.Ok)
        relays.healthy()
        repeat(3) { creator.sync.round(c.listId, emptyList()) }
        assertEquals("bundle on the relay that was up", 1, bundleOn(c.urls[2]))
        assertEquals("bundle on a relay that came back, after 3 rounds", 1, bundleOn(a))
        assertEquals("bundle on a relay that came back, after 3 rounds", 1, bundleOn(b))
    }

    /** End to end: link made before the removal, link hosts a and b were down during the removal; the removed member approves with an old Welcome. */
    @Test
    fun aRemovedMemberCannotLetSomebodyIntoTheOldEpochWhenTheLinkRelaysMissedTheBundle() = runBlocking {
        val creator = c.creatorPhone
        val removed = c.phones[1]
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val linkUrls = link.hosts.map { "wss://$it/" }
        linkUrls.forEach { relays.relay(it).refuse = true }
        val removal = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, removed.hex, emptySet(), emptySet(), emptyList())
        assertTrue("$removal", removal is Remove.Made.Ok)
        relays.healthy()
        // The joiner opens the link in the minutes before the creator's next round: no closed notice is on the link hosts yet.
        val joiner = c.freshPhone(tmp.root, relays, 202)
        val join = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW })
        join.start(made.link, "Dana", emptyList())
        val pub = joiner.pendingKeyPair(c.listId).publicKey
        val roster0 = Roster.compute(c.listId16, 0, Hex.encode(c.creator.publicKey), null, null, c.adds)
        val old = Welcome.approve(
            removed.kp, pub, "Dana", link.joinKey, made.id, c.listId16, 0L, c.k0,
            c.creator.publicKey, c.nonce, roster0, null, link.hosts, ATTACK_NOW, c.rnd,
        ) as Welcome.Made.Ok
        linkUrls.forEach { relays.relay(it).publish(old.event) }
        repeat(2) { creator.sync.round(c.listId, emptyList()) } // the creator's next rounds: notices go out to the relays that missed them
        val state = join.check(c.listId, emptyList())
        assertFalse("a removed member's Welcome of epoch 0 brought a stranger into the old copy: $state", state is JoinState.Joined)
    }

    /** A member who is not the creator signs a bundle with a huge epoch under the right d tag. */
    @Test
    fun aBundleOfAMemberWithAHugeEpochChangesNothing() = runBlocking {
        val member = c.phones[1]
        val roster = listOf(Roster.Member(member.hex, "Member1", Hex.encode(c.creator.publicKey)), Roster.Member(Hex.encode(c.creator.publicKey), null, null))
        val forged = Bundle.make(member.kp.let { it }, c.listId16, 99, ByteArray(32) { 5 }, roster, ATTACK_NOW + 5, c.rnd)
        c.urls.forEach { relays.relay(it).publish(forged) }
        val p = c.phones[2]
        val out = p.sync.round(c.listId, emptyList())
        assertTrue("$out", out is Sync.Outcome.Done)
        assertEquals(0L, p.store.local(c.listId)!!.epoch)
        assertFalse(p.store.local(c.listId)!!.notInList)
        // The same forged bundle carried inside a Welcome of the creator's list: the joiner's epoch check must not use it.
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 203)
        val join = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW })
        join.start(made.link, "Eva", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        val ok = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW })
            .approve(c.listId, made.id, Hex.encode(kp.publicKey), Derive.checkCode(c.listId16, kp.publicKey), "Eva", emptyList())
        assertTrue("$ok", ok is Approve.Made.Ok)
        assertEquals(JoinState.Joined(c.listId), join.check(c.listId, emptyList()))
    }

    /** A closed notice of list A (valid for A's link) is replayed against the link of list B, also with the same join secret. */
    @Test
    fun aClosedNoticeOfAnotherListClosesNothing() {
        val otherNonce = ByteArray(16) { 77 }
        val otherId = Derive.listId(c.creator.publicKey, otherNonce)
        val joinKey = ByteArray(16) { 3 }
        val notice = ClosedNotice.make(c.creator, otherNonce, joinKey, ATTACK_NOW, c.rnd)
        assertTrue(ClosedNotice.open(notice, otherId, joinKey) is ClosedNotice.Opened.Ok)
        assertFalse("replayed against this list", ClosedNotice.open(notice, c.listId16, joinKey) is ClosedNotice.Opened.Ok)
        // A member signs a notice with the real nonce of this list: the author must be the creator.
        val bad = ClosedNotice.make(c.phones[1].kp, c.nonce, joinKey, ATTACK_NOW, c.rnd)
        assertFalse("a member made a closed notice", ClosedNotice.open(bad, c.listId16, joinKey) is ClosedNotice.Opened.Ok)
    }

    /** The request changes its name twice between showing and approving; and a relay that replays old versions. */
    @Test
    fun aRequestThatChangesItsNameTwiceIsApprovedOnlyUnderTheNameShown() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val joiner = c.freshPhone(tmp.root, relays, 204)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Bob", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        val hex = Hex.encode(kp.publicKey)
        val code = Derive.checkCode(c.listId16, kp.publicKey)
        c.urls.forEach { u -> relays.relay(u).publish(JoinRequest.make(kp, "Eve", c.listId16, link.joinKey, ATTACK_NOW + 1, c.rnd)) }
        c.urls.forEach { u -> relays.relay(u).publish(JoinRequest.make(kp, "Zed", c.listId16, link.joinKey, ATTACK_NOW + 2, c.rnd)) }
        c.urls.forEach { relays.relay(it).oldVersions = true }
        val approve = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, c.rnd)
        repeat(6) { assertEquals(Approve.Made.Refused(SharingRefusal.RequestChanged), approve.approve(c.listId, made.id, hex, code, "Bob", emptyList())) }
        repeat(6) { assertEquals(Approve.Made.Refused(SharingRefusal.RequestChanged), approve.approve(c.listId, made.id, hex, code, "Eve", emptyList())) }
        val r = approve.approve(c.listId, made.id, hex, code, "Zed", emptyList())
        assertTrue("$r", r is Approve.Made.Ok)
        assertEquals("Zed", creator.store.read(c.listId)!!.adds.single { it.member == hex }.name)
    }
}
