package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The creator's round puts the newest bundle on every usable relay. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class SyncCorrectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private fun bundlesOn(c: Cluster, url: String): List<NostrEvent> = runBlocking {
        c.relays.query(listOf(url), Filter(kinds = listOf(GROCERY_KIND), authors = listOf(Hex.encode(c.creator.publicKey)), dTags = listOf(Derive.dBundle(c.listId16))))
            .values.flatMap { it.events }
    }

    @Test
    fun onlyTheCreatorSendsTheBundleAgainAndWithTheSameBytes() = runBlocking {
        val c = Cluster(tmp.root, Cluster.ctx(), FakeRelays(Random(71)).apply { healthy() }, 71) { now }
        c.setUp()
        val creator = c.creatorPhone
        c.relays.relay(c.urls[0]).refuse = true
        val removal = Remove(creator.store, creator.keys, creator.sync, { now }, c.rnd).remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertTrue("$removal", removal is Remove.Made.Ok)
        c.relays.healthy()
        assertEquals(0, bundlesOn(c, c.urls[0]).size)
        c.phones[2].sync.round(c.listId, emptyList()) // a member's round: no bundle sent
        assertEquals(0, bundlesOn(c, c.urls[0]).size)
        creator.sync.round(c.listId, emptyList())
        val first = bundlesOn(c, c.urls[2]).single()
        assertEquals(first, bundlesOn(c, c.urls[0]).single())
        assertEquals(first, bundlesOn(c, c.urls[1]).single())
    }

    private fun joinSetup(seed: Int): Triple<Cluster, Invitations.Made.Ok, Phone> = runBlocking {
        val c = Cluster(tmp.newFolder("j$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed.toLong()) { now }
        c.setUp()
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        Triple(c, made, c.freshPhone(tmp.newFolder("jp$seed"), c.relays, seed + 1))
    }

    @Test
    fun anExpiredJoinStillFindsAWelcomeThatCameInTime() = runBlocking {
        val (c, made, joiner) = joinSetup(81)
        var t = now
        val join = Join(joiner.store, joiner.keys, joiner.sync, { t })
        join.start(made.link, "Bob", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        val creator = c.creatorPhone
        val ok = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd)
            .approve(c.listId, made.id, Hex.encode(kp.publicKey), Derive.checkCode(c.listId16, kp.publicKey), "Bob", emptyList())
        assertTrue("\$ok", ok is Approve.Made.Ok)
        t += 8 * 86_400
        assertEquals(JoinState.Joined(c.listId), join.check(c.listId, emptyList()))
    }

    @Test
    fun anExpiredJoinNobodyClosedIsDeletedSevenDaysAfterTheExpiry() = runBlocking {
        val (c, made, joiner) = joinSetup(82)
        var t = now
        val join = Join(joiner.store, joiner.keys, joiner.sync, { t })
        join.start(made.link, "Bob", emptyList())
        val expiry = now + 86_400
        t = expiry + 3_600
        assertEquals(JoinState.Expired, join.check(c.listId, emptyList()))
        assertEquals(listOf(c.listId), join.pending())
        t = expiry + 6 * 86_400
        assertEquals(JoinState.Expired, join.check(c.listId, emptyList()))
        assertEquals(listOf(c.listId), join.pending())
        t = expiry + 7 * 86_400 + 1
        assertEquals(JoinState.Expired, join.check(c.listId, emptyList()))
        assertTrue(join.pending().isEmpty())
    }
}
