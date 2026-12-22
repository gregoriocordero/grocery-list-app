package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** A list that is not shared causes no call to any relay, whatever the schedule does. Invented data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SharingCallsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L

    private class CountingRelays(private val inner: RelayPort) : RelayPort {
        var calls = 0
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            inner.publish(urls, event).also { calls++ }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            inner.query(urls, filter).also { calls++ }
    }

    private fun cluster(): Pair<Cluster, FakeRelays> {
        val relays = FakeRelays(Random(33))
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 7) { now }
        c.setUp()
        return c to relays
    }

    // The schedule reads the database on IO threads, so the assertions come after runTest has waited for every job.
    @Test
    fun anUnsharedListMakesNoCall() {
        val (c, relays) = cluster()
        val p = c.phones[0]
        runBlocking { p.store.update(c.listId) { it.copy(relays = emptySet()) } }
        val counting = CountingRelays(relays)
        val sync = Sync(p.store, p.keys, counting, { now })
        val rounds = mutableListOf<String>()
        runTest {
            val scheduler = SyncScheduler(
                scope = this,
                nowMs = { testScheduler.currentTime },
                shared = { sharedLists(p.store, p.keys, listOf("relay-a.example")) },
                round = { id, r -> rounds += id; sync.round(id, r) },
            )
            scheduler.edited(c.listId)
            scheduler.foreground()
            scheduler.background(scheduler.unsent() + c.listId)
            scheduler.startPeriodic()
            testScheduler.advanceTimeBy(SyncScheduler.PERIOD_MS * 2)
        }
        assertTrue(rounds.isEmpty())
        assertEquals(0, counting.calls)
        assertTrue(relays.relays.isEmpty())
    }

    @Test
    fun aSharedListGetsARoundAfterAnEdit() {
        val (c, _) = cluster()
        val p = c.phones[0]
        val rounds = mutableListOf<String>()
        runTest {
            val scheduler = SyncScheduler(
                scope = this,
                nowMs = { testScheduler.currentTime },
                shared = { sharedLists(p.store, p.keys, listOf("relay-a.example")) },
                round = { id, _ -> rounds += id },
            )
            scheduler.edited(c.listId)
            testScheduler.advanceTimeBy(SyncScheduler.EDIT_DELAY_MS + 1)
        }
        assertEquals(listOf(c.listId), rounds)
    }
}
