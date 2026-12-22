package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.KeyData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The joiner's side, from the link to the first round. */
@RunWith(RobolectricTestRunner::class)
class JoinTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private lateinit var c: Cluster
    private lateinit var joiner: Phone
    private val order = ArrayList<String>()

    private fun setUp(seed: Long) {
        c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        val kp = Schnorr.generate(c.rnd)
        joiner = Phone(kp, kp.secret.bytes(), tmp.newFolder("j$seed"), Cluster.ctx(), c.relays, { now }, c.rnd)
    }

    private fun join(p: Phone = joiner, stop: String? = null) = Join(p.store, p.keys, p.sync, { now }, c.rnd) { order += it; if (it == stop) throw Crash(it) }
    private fun invitations(p: Phone) = Invitations(p.store, p.keys, p.sync, { now }, c.rnd)
    private fun approve(p: Phone) = Approve(p.store, p.keys, p.sync, { now }, c.rnd)
    private suspend fun link(p: Phone = c.phones[0], single: Boolean = false): Pair<String, String> =
        (invitations(p).make(c.listId, single, emptyList()) as Invitations.Made.Ok).let { it.link to it.id }
    private fun pending(p: Phone = joiner) = (p.keys.load() as? KeyFile.Load.Ok)?.data?.joins?.get(c.listId)
    private fun hexOf(p: Phone = joiner) = Hex.encode(Schnorr.publicKey(app.grocerylist.crypto.SecretKey.fromBytes(pending(p)!!.member)!!))

    /** An approval by [by] of the person that waits on [who]. */
    private suspend fun approveJoiner(by: Phone, inv: String, who: Phone = joiner, name: String = "Bob") {
        val code = (join(who).state(c.listId) as JoinState.Waiting).code
        val made = approve(by).approve(c.listId, inv, hexOf(who), code, name, emptyList())
        assertTrue(made.toString(), made is Approve.Made.Ok)
    }

    @Test
    fun fromTheLinkToTheFirstRoundAndKeysThenRowsThenPendingDeleted() = runBlocking {
        setUp(101)
        val (link, inv) = link()
        val waiting = join().start("Join us: $link thanks", "Bob", emptyList()) as JoinState.Waiting
        assertEquals(c.listId, waiting.listId)
        assertEquals(now + 86_400, waiting.expiry)
        assertEquals(Derive.checkCode(c.listId16, Hex.decode(hexOf())!!), waiting.code)
        assertEquals(19, waiting.code.length)

        approveJoiner(c.phones[0], inv)
        assertEquals(JoinState.Joined(c.listId), join().check(c.listId, emptyList()))

        val lists = (joiner.keys.load() as KeyFile.Load.Ok).data
        assertTrue(lists.joins.isEmpty())
        assertArrayEquals(c.k0, lists.lists.getValue(c.listId).keys.getValue(0L))
        val local = joiner.store.local(c.listId)!!
        assertEquals(hexOf0(lists), local.ownMemberPub)
        assertEquals(Hex.encode(c.creator.publicKey), local.creatorPub)
        assertEquals(0L, local.epoch)
        val state = joiner.store.read(c.listId)!!
        assertEquals(c.phones[0].store.read(c.listId)!!.name, state.name)       // the first round merged the creator's list
        assertTrue(state.adds.any { it.member == local.ownMemberPub && it.name == "Bob" })
        assertTrue(local.syncedAt > 0)
        assertEquals(listOf("keys", "keys", "rows", "pending"), order.filter { it in setOf("keys", "rows", "pending") })
        // the person is a member now: the same link says so, and nothing changes
        val before = joiner.stateBytes(c.listId)
        assertEquals(JoinState.AlreadyMember, join().start(link, "Bob", emptyList()))
        assertArrayEquals(before, joiner.stateBytes(c.listId))
    }

    private fun hexOf0(d: KeyData): String =
        Hex.encode(Schnorr.publicKey(app.grocerylist.crypto.SecretKey.fromBytes(d.lists.getValue(c.listId).member)!!))

    @Test
    fun aSecondScanOfTheSameLinkMakesNoSecondMemberKey() = runBlocking {
        setUp(102)
        val (link, _) = link()
        val first = join().start(link, "Bob", emptyList()) as JoinState.Waiting
        val key = pending()!!.member.copyOf()
        val second = join().start(link, "Robert", emptyList()) as JoinState.Waiting
        assertEquals(first, second)
        assertArrayEquals(key, pending()!!.member)
        assertEquals("Bob", pending()!!.name)
        assertEquals(1, (joiner.keys.load() as KeyFile.Load.Ok).data.joins.size)
        // a different link of the same list replaces it
        val (other, _) = link()
        val third = join().start(other, "Bob", emptyList()) as JoinState.Waiting
        assertNotEquals(first.code, third.code)
    }

    @Test
    fun theOtherStatesOfThePage() = runBlocking {
        setUp(103)
        val (link, _) = link()
        assertEquals(JoinState.BrokenLink, join().start("hello", "Bob", emptyList()))
        assertEquals(JoinState.BrokenLink, join().start(link.substring(0, 60), "Bob", emptyList()))
        assertEquals(JoinState.NewerVersion, join().start(link.replace("#v1.", "#v2."), "Bob", emptyList()))
        assertEquals(JoinState.BadName, join().start(link, "  ", emptyList()))
        assertTrue(pending() == null)
        c.urls.forEach { c.relays.relay(it).silent = true }
        assertEquals(JoinState.NoRelay, join().start(link, "Bob", emptyList()))
        assertTrue("the pending join stays for a retry", pending() != null)
        c.relays.healthy()
        assertTrue(join().check(c.listId, emptyList()) is JoinState.Waiting)
        now += 86_400
        assertEquals(JoinState.Expired, join().check(c.listId, emptyList()))
        assertEquals(JoinState.Expired, join().start(link, "Bob", emptyList()))
        assertEquals(JoinState.Cancelled, join().cancel(c.listId))
        assertTrue(pending() == null)
    }

    @Test
    fun theWaitingStateSurvivesTheEndOfTheAppAndIsAFlow() = runBlocking {
        setUp(104)
        val (link, inv) = link()
        val waiting = join().start(link, "Bob", emptyList()) as JoinState.Waiting
        // the app was killed: new objects over the same files
        val again = Phone(joiner.kp, joiner.secret, java.io.File(tmp.root, "j104"), Cluster.ctx(), c.relays, { now }, c.rnd)
        val restarted = Join(joiner.store, again.keys, again.sync, { now }, c.rnd)
        assertEquals(listOf(c.listId), restarted.pending())
        assertEquals(waiting, restarted.state(c.listId))
        assertEquals(waiting, restarted.observe(c.listId, emptyList(), everyMs = 1).first())
        approveJoiner(c.phones[0], inv)
        val seen = restarted.observe(c.listId, emptyList(), everyMs = 1).toList()
        assertEquals(JoinState.Joined(c.listId), seen.last())
    }

    @Test
    fun aStopAfterEachWriteIsFinishedByTheNextCheck() = runBlocking {
        for ((n, stop) in listOf("keys", "rows", "pending").withIndex()) {
            setUp(110L + n)
            order.clear()
            val (link, inv) = link()
            join().start(link, "Bob", emptyList())
            approveJoiner(c.phones[0], inv)
            val first = runCatching { join(stop = stop).check(c.listId, emptyList()) }
            assertTrue("stop at $stop: ${first.getOrNull()}", first.exceptionOrNull() is Crash)
            val key = pending()?.member?.copyOf()
            assertEquals("the pending join is still there until its own write ($stop)", stop != "pending", pending() != null)
            if (stop == "rows" || stop == "pending") c.urls.forEach { c.relays.relay(it).silent = true } // the Welcome is not needed any more
            val done = join().check(c.listId, emptyList())
            assertEquals("after $stop", JoinState.Joined(c.listId), done)
            assertTrue(pending() == null)
            val d = (joiner.keys.load() as KeyFile.Load.Ok).data
            assertEquals(hexOf0(d), joiner.store.local(c.listId)!!.ownMemberPub)
            assertEquals(1, d.lists.size)
            assertTrue(key == null || key.isNotEmpty())
            assertEquals("no second member key", stop == "pending", key == null)
            c.relays.healthy()
        }
    }

    @Test
    fun aWelcomeWhoseEpochIsNotAboveTheStoredOneIsRefusedAndASecondOneChangesNothing() = runBlocking {
        setUp(120)
        val (link, inv) = link()
        join().start(link, "Bob", emptyList())
        approveJoiner(c.phones[0], inv)
        // this phone has a stored copy of the list at a higher epoch: the Welcome (epoch 0) must not change anything
        val kp = pending()!!
        joiner.keys.update { it.copy(lists = it.lists + (c.listId to app.grocerylist.messages.ListKeys(ByteArray(32) { 9 }.also { b -> b[0] = 1 }, 5, mapOf(5L to ByteArray(32))))) }
        val copy = c.phones[2].store.read(c.listId)!!
        joiner.store.createList(copy, app.grocerylist.data.LocalList(c.listId, Hex.encode(c.creator.publicKey), Base64Text.encodeUrl(c.nonce), "f".repeat(64), 5, app.grocerylist.data.LocalState.NORMAL, notInList = true))
        val keysBefore = KeyFile.encode((joiner.keys.load() as KeyFile.Load.Ok).data)
        val state = join().check(c.listId, emptyList())
        assertTrue(state.toString(), state is JoinState.Waiting)
        assertEquals(5L, joiner.store.local(c.listId)!!.epoch)
        assertEquals("f".repeat(64), joiner.store.local(c.listId)!!.ownMemberPub)
        assertArrayEquals(keysBefore, KeyFile.encode((joiner.keys.load() as KeyFile.Load.Ok).data))
        assertTrue(kp.member.isNotEmpty() && pending() != null)
    }

    @Test
    fun aRemovedPersonInvitedAgainKeepsTheReadOnlyCopyUntilTheNewWelcomeAndGoesOnInTheSameList() = runBlocking {
        setUp(130)
        val creator = c.phones[0]
        val removed = c.phones[2]
        c.rotate(1, members = listOf(0, 1))
        c.phones.forEach { it.sync.round(c.listId, emptyList()) }
        assertTrue(removed.store.local(c.listId)!!.notInList)
        val oldMember = removed.store.local(c.listId)!!.ownMemberPub
        val copyBefore = removed.store.read(c.listId)!!
        val (link, inv) = link(creator)
        val waiting = join(removed).start(link, "Member2", emptyList())
        assertTrue(waiting.toString(), waiting is JoinState.Waiting)
        assertEquals("until the new Welcome came the copy is unchanged", copyBefore, removed.store.read(c.listId))
        assertEquals(oldMember, removed.store.local(c.listId)!!.ownMemberPub)
        approveJoiner(creator, inv, who = removed, name = "Member2")

        assertEquals(JoinState.Joined(c.listId), join(removed).check(c.listId, emptyList()))
        val local = removed.store.local(c.listId)!!
        assertEquals(1L, local.epoch)
        assertNotEquals(oldMember, local.ownMemberPub)
        assertFalse(local.notInList)
        val d = (removed.keys.load() as KeyFile.Load.Ok).data
        assertEquals(hexOf0(d), local.ownMemberPub)
        assertTrue(d.joins.isEmpty())
        assertEquals(setOf(1L), d.lists.getValue(c.listId).keys.keys)
        assertEquals(copyBefore.name, removed.store.read(c.listId)!!.name)
        assertEquals(1, removed.store.observeOverview().first().size)
        // goes on in the same list: a round at epoch 1 works with the new key
        val round = removed.sync.round(c.listId, emptyList())
        assertTrue(round.toString(), round is Sync.Outcome.Done)
    }

    @Test
    fun aPersonWhoLeftOrLostTheKeyGetsInAgainAtTheStoredEpoch() = runBlocking {
        setUp(132)
        val m2 = c.phones[2]
        // A phone that left the list: a read-only copy at epoch 0 and no keys; invited again at the same epoch
        assertEquals(app.grocerylist.sync.LeaveResult.LEFT, Leave(m2.store, m2.keys).leave(c.listId))
        val (link, inv) = link()
        assertTrue(join(m2).start(link, "Mia", emptyList()) is JoinState.Waiting)
        approveJoiner(c.phones[0], inv, who = m2, name = "Mia")
        assertEquals(JoinState.Joined(c.listId), join(m2).check(c.listId, emptyList()))
        assertEquals(app.grocerylist.data.LocalState.NORMAL, m2.store.local(c.listId)!!.state)
        // A phone that still has its rows but lost the key: the same rule
        val m1 = c.phones[1]
        m1.keys.remove(c.listId)
        val (link2, inv2) = link()
        assertTrue(join(m1).start(link2, "Ann", emptyList()) is JoinState.Waiting)
        approveJoiner(c.phones[0], inv2, who = m1, name = "Ann")
        assertEquals(JoinState.Joined(c.listId), join(m1).check(c.listId, emptyList()))
    }
}
