package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.ListKeys
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Counts the connections open at once: each call holds one per URL, for a short time. */
class CountingRelays(private val inner: RelayPort) : RelayPort {
    val inFlight = AtomicInteger(0)
    val peak = AtomicInteger(0)

    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
        track(urls.size) { inner.publish(urls, event) }

    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
        track(urls.size) { inner.query(urls, filter) }

    private suspend fun <T> track(n: Int, body: suspend () -> T): T {
        peak.accumulateAndGet(inFlight.addAndGet(n), ::maxOf)
        try {
            delay(20)
            return body()
        } finally {
            inFlight.addAndGet(-n)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class SyncConnectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(13))
    private lateinit var c: Cluster

    @Before
    fun setUpCluster() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { 1_800_000_000L }
        c.setUp()
    }

    /** A second and third list that the first phone creates, with eight relays each. */
    private fun makeList(n: Int, hosts: List<String>): String {
        val phone = c.phones[0]
        val nonce = Fixture.nonce(40 + n)
        val listId16 = Fixture.listId(phone.kp, nonce)
        val id = Derive.listIdToken(listId16)
        val state = Fixture.state(listId16, phone.kp, hi = 5, relays = hosts.toSet())
        runBlocking {
            phone.store.createList(state, LocalList(id, phone.hex, Base64Text.encodeUrl(nonce), phone.hex, 0, LocalState.NORMAL))
        }
        phone.keys.update { d -> d.copy(lists = d.lists + (id to ListKeys(phone.secret, 0, mapOf(0L to c.k0)))) }
        return id
    }

    @Test
    fun twelveConnectionsAcrossAllListsOfOnePhone() {
        val phone = c.phones[0]
        val counting = CountingRelays(relays)
        val sync = Sync(phone.store, phone.keys, counting, { 1_800_000_000L })
        val second = makeList(2, (1..8).map { "h2-$it.example" })
        val third = makeList(3, (1..8).map { "h3-$it.example" })
        val lists = listOf(c.listId, second, third)
        runBlocking {
            lists.map { id -> async(Dispatchers.Default) { sync.round(id, emptyList()) } }.awaitAll()
        }
        assertTrue("peak ${counting.peak.get()} connections", counting.peak.get() in 8..12)
    }

    /** Fairness: a round that needs all 12 connections is not starved by rounds of a 3-relay list. */
    @Test
    fun bigRoundIsNotStarvedBySmallRounds() {
        val phone = c.phones[0]
        val counting = CountingRelays(relays)
        val sync = Sync(phone.store, phone.keys, counting, { 1_800_000_000L })
        val big = makeList(4, (1..12).map { "big-$it.example" })
        runBlocking {
            val busy = (1..3).map { async(Dispatchers.Default) { repeat(10) { sync.round(c.listId, emptyList()) } } }
            withTimeout(60_000) { sync.round(big, emptyList()) }
            busy.awaitAll()
        }
        assertTrue(counting.peak.get() <= 12)
    }

    /** Two Sync objects (the worker makes one per run, the app another) never run two rounds of one list at once. */
    @Test
    fun twoSyncObjectsNeverOverlapRoundsOfOneList() {
        val phone = c.phones[0]
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val port = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent) = relays.publish(urls, event)
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                try {
                    delay(5)
                    return relays.query(urls, filter)
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val one = Sync(phone.store, phone.keys, port, { 1_800_000_000L })
        val two = Sync(phone.store, phone.keys, port, { 1_800_000_000L })
        runBlocking {
            listOf(one, two).map { s -> async(Dispatchers.Default) { repeat(4) { s.round(c.listId, emptyList()) } } }.awaitAll()
        }
        assertEquals(1, peak.get())
    }

    /** Two lists of one phone synced at the same time both finish, each with its own items. */
    @Test
    fun twoListsSyncedAtTheSameTime() {
        val phone = c.phones[0]
        val second = makeList(5, listOf("h5-1.example", "h5-2.example", "h5-3.example"))
        val sync = Sync(phone.store, phone.keys, relays, { 1_800_000_000L })
        val item = Ids.next(emptySet(), c.rnd)
        runBlocking {
            phone.store.update(second) { s -> (addCategory(s, phone.hex, "CAT00001", "Cat") as Outcome.Done).state }
            phone.store.update(second) { s -> (addItem(s, phone.hex, item, "CAT00001", "Item") as Outcome.Done).state }
            listOf(c.listId, second).map { id -> async(Dispatchers.Default) { repeat(2) { sync.round(id, emptyList()) } } }.awaitAll()
            val one = phone.store.read(c.listId)!!
            val two = phone.store.read(second)!!
            assertTrue(one.items.isEmpty())
            assertTrue(two.items.containsKey(item))
            listOf(c.listId, second).forEach { id ->
                val l = phone.store.local(id)!!
                assertTrue(l.syncedAt > 0L && l.acceptedRelays == 3 && l.pendingEvent == null)
            }
        }
    }
}
