package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryLimits
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.RelayClient
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * Two relays on real sockets (TestRelay, the app's RelayClient); one of them misbehaves in one way per test.
 * [timedOut] lists the URLs whose time-out is injected: they answer UNREACHABLE at once, as a time-out would, instead of
 * a 500 ms wait on a silent socket.
 */
class MappedNetRelays(private val map: Map<String, String>, private val timedOut: () -> Set<String> = { emptySet() }) : RelayPort {
    private val client = RelayClient()
    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> = coroutineScope {
        urls.map { async { it to (if (it in timedOut()) PublishResult(PublishStatus.UNREACHABLE) else client.publish(map.getValue(it), event, TIMEOUT_MS)) } }.awaitAll().toMap()
    }

    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = coroutineScope {
        urls.map { async { it to (if (it in timedOut()) QueryResult(QueryStatus.UNREACHABLE, emptyList()) else client.query(map.getValue(it), filter, QueryLimits(timeoutMs = TIMEOUT_MS))) } }.awaitAll().toMap()
    }

    private companion object { const val TIMEOUT_MS = 500L }
}

@RunWith(RobolectricTestRunner::class)
class SyncSocketTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun scenario(fault: (app.grocerylist.relay.TestRelay.Faults) -> Unit) {
        var now = 1_800_000_000L
        val a = app.grocerylist.relay.TestRelay { now }.start()
        val b = app.grocerylist.relay.TestRelay { now }.start()
        try {
            val c = Cluster(tmp.newFolder(), Cluster.ctx(), FakeRelays(Random(5)), 5) { now }
            c.setUp()
            val net = MappedNetRelays(mapOf("wss://relay-a.example/" to a.url, "wss://relay-b.example/" to b.url, "wss://relay-c.example/" to b.url)) {
                if (a.faults.silent) setOf("wss://relay-a.example/") else emptySet()
            }
            val syncs = c.phones.map { Sync(it.store, it.keys, net, { now }) }
            fun round(i: Int) = runBlocking { syncs[i].round(c.listId, emptyList()) }
            val creator = c.creatorPhone
            val id = Ids.next(emptySet(), c.rnd)
            runBlocking {
                creator.store.update(c.listId) { s -> (addCategory(s, creator.hex, "CAT00001", "Cat") as Outcome.Done).state }
                creator.store.update(c.listId) { s -> (addItem(s, creator.hex, id, "CAT00001", "Item") as Outcome.Done).state }
            }
            repeat(2) { (0..2).forEach { round(it) } }
            fault(a.faults)
            now += 10
            val done = runBlocking { c.phones[1].store.update(c.listId) { s -> (plus(s, c.phones[1].hex, id) as? Outcome.Done)?.state ?: s } }
            assertTrue(stock(done, id).total == 1L)
            round(1); round(2)
            clearFaults(a.faults)
            now += 10
            repeat(2) { (0..2).forEach { round(it) } }
            val bytes = c.phones.map { it.stateBytes(c.listId) }
            assertTrue("phones differ", bytes.all { it.contentEquals(bytes[0]) })
            assertEquals(1L, stock(runBlocking { c.creatorPhone.store.read(c.listId)!! }, id).total)
        } finally {
            a.close(); b.close()
        }
    }

    private fun clearFaults(f: app.grocerylist.relay.TestRelay.Faults) {
        f.silent = false; f.dropConnection = false; f.refuseAll = false
        f.withholdEvents = false; f.olderVersions = false; f.duplicateAndReverse = false
    }

    @Test fun silentRelay() = scenario { it.silent = true }
    @Test fun droppedConnections() = scenario { it.dropConnection = true }
    @Test fun withheldEvents() = scenario { it.withholdEvents = true }
    @Test fun olderVersionsAndDuplicates() = scenario { it.olderVersions = true; it.duplicateAndReverse = true }
    @Test fun refusedWithRateLimit() = scenario { it.refuseAll = true }
}
