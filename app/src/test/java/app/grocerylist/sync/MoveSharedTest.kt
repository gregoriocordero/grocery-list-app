package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * Lists that were never shared stay off the network and out of the move: a phone with one shared and two
 * unshared lists, all three with keys. The watch counts every call that reaches the fake relays and every d tag asked
 * or published, so a test can see whether an unshared list was ever touched. Invented names and keys only.
 */
@RunWith(RobolectricTestRunner::class)
class MoveSharedTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(23))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    /** Passes everything to the fake relays and keeps a record: calls, and the d tags asked or published. */
    private class Watch(val inner: RelayPort) : RelayPort {
        var calls = 0
        val dTags = HashSet<String>()

        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> {
            calls++
            event.tags.filter { it.firstOrNull() == "d" }.forEach { dTags += it.getOrElse(1) { "" } }
            return inner.publish(urls, event)
        }

        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
            calls++
            filter.dTags?.let { dTags += it }
            return inner.query(urls, filter)
        }
    }

    private fun fresh(): Cluster {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 7) { now }
        c.setUp()
        return c
    }

    /** A list made the way Lists.create makes one: keys on this phone, no relay in its state. Returns its token and the
     *  d tags that would reach the relays for it. */
    private fun addUnshared(p: Phone, nonce: Int): Pair<String, Set<String>> {
        val l16 = Fixture.listId(c.creator, Fixture.nonce(nonce))
        val token = Derive.listIdToken(l16)
        val key = ByteArray(32) { (it * 3 + nonce).toByte() }
        runBlocking {
            p.store.createList(
                Fixture.state(l16, c.creator, relays = emptySet()),
                LocalList(token, Hex.encode(c.creator.publicKey), Base64Text.encodeUrl(Fixture.nonce(nonce)), p.hex, 0, LocalState.NORMAL),
            )
        }
        p.keys.update { d -> d.copy(lists = d.lists + (token to ListKeys(p.secret, 0, mapOf(0L to key)))) }
        return token to setOf(Derive.dState(key), Derive.dBundle(l16))
    }

    @Test
    fun unsharedListsNeverReachTheRelaysThroughAMove() {
        fresh()
        val member = c.phones[1]
        val (u1, t1) = addUnshared(member, 31)
        val (u2, t2) = addUnshared(member, 32)
        val forbidden = t1 + t2
        val watch = Watch(relays)
        val sync = Sync(member.store, member.keys, watch, { now }, c.rnd)
        val out = MoveOut(member.store, member.keys, sync, { now }, c.rnd)

        val plan = runBlocking { out.plan() }
        assertEquals(listOf(c.listId), plan.moving)
        assertEquals(setOf(u1, u2), plan.notShared.toSet())

        val e = c.keyOf(c.secretOf(61))
        val started = runBlocking { out.start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        assertTrue("the move starts: $started", started is MoveOut.Started.Shown)
        assertEquals(setOf(u1, u2), (started as MoveOut.Started.Shown).notShared.toSet())
        assertEquals(LocalState.NORMAL, runBlocking { member.store.local(u1)!!.state })
        val hiBefore = runBlocking { member.store.read(u1)!!.hi }
        runBlocking { member.store.update(u1) { it.copy(hi = it.hi + 1) } }
        assertEquals("the unshared list stays editable", hiBefore + 1, runBlocking { member.store.read(u1)!!.hi })

        val check = runBlocking { out.checkAgain(emptyList()) }
        assertEquals(MoveOut.Check.Waiting(0, 1), check)
        assertTrue(runBlocking { out.deleteHere() })

        assertTrue("the unshared lists are still there after Done", runBlocking { member.store.read(u1) != null && member.store.read(u2) != null })
        assertTrue("and their keys", (member.keys.load() as KeyFile.Load.Ok).data.lists.keys.containsAll(listOf(u1, u2)))
        assertEquals(emptySet<String>(), watch.dTags.intersect(forbidden))
    }

    @Test
    fun cancelLeavesUnsharedListsAlone() {
        fresh()
        val member = c.phones[1]
        val (u1, t1) = addUnshared(member, 33)
        val watch = Watch(relays)
        val sync = Sync(member.store, member.keys, watch, { now }, c.rnd)
        val out = MoveOut(member.store, member.keys, sync, { now }, c.rnd)
        val e = c.keyOf(c.secretOf(62))
        runBlocking { out.start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        assertTrue(runBlocking { out.cancel() })
        assertEquals(LocalState.NORMAL, runBlocking { member.store.local(u1)!!.state })
        runBlocking { member.store.update(u1) { it.copy(hi = it.hi + 1) } }
        assertEquals(emptySet<String>(), watch.dTags.intersect(t1))
    }

    @Test
    fun syncRoundAloneNeverCallsTheNetworkForAnUnsharedList() {
        fresh()
        val member = c.phones[1]
        val (u1, t1) = addUnshared(member, 34)
        val watch = Watch(relays)
        val sync = Sync(member.store, member.keys, watch, { now }, c.rnd)
        val outcome = runBlocking { sync.round(u1, c.urls) }
        assertEquals(Sync.Outcome.Stopped("list is not shared"), outcome)
        assertEquals(0, watch.calls)
        assertEquals(emptySet<String>(), watch.dTags.intersect(t1))
        assertTrue(runBlocking { member.store.read(u1) != null })
    }
}
