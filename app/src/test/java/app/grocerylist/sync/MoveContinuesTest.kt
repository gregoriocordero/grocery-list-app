package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/**
 * An open move confirmation goes on by itself: one round of the scheduler and one syncShared each finish
 * it; nothing is called when nothing is open and no list is shared. GroceryApp itself needs the device, so its two
 * lambdas are copied here: the scheduler's round (GroceryApp.kt, the scheduler) and syncShared (GroceryApp.kt:71-74).
 * Invented data only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MoveContinuesTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(41))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    /** Counts every call that reaches the relays. */
    private class CountingRelays(private val inner: RelayPort) : RelayPort {
        var calls = 0
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            inner.publish(urls, event).also { calls++ }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            inner.query(urls, filter).also { calls++ }
    }

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 41) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone, sync: Sync = p.sync) = MoveIn(p.store, p.keys, sync, c.rnd) { p.hook(it) }

    /** The new phone, with its relay calls counted. */
    private fun countedPhone(counting: CountingRelays): Phone {
        val bytes = c.secretOf(88)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), counting, { now }, c.rnd)
    }

    /** The new phone confirms a move while no relay takes the acknowledgement: the confirmation is open afterwards. */
    private fun openMove(): Pair<Phone, CountingRelays> {
        fresh()
        val old = c.phones[1]
        val counting = CountingRelays(relays)
        val n = countedPhone(counting)
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        c.urls.forEach { relays.relay(it).refuse = true }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = false), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        relays.healthy()
        counting.calls = 0
        return n to counting
    }

    /** GroceryApp.syncShared, copied: the open move first, then one round per shared list. */
    private suspend fun syncShared(p: Phone, sync: Sync, inn: MoveIn) {
        inn.resume(emptyList())
        sharedLists(p.store, p.keys, emptyList()).forEach { sync.round(it.listId, it.ownRelays) }
    }

    @Test
    fun oneRoundOfTheSchedulerFinishesAnOpenMove() {
        val (n, counting) = openMove()
        val inn = inOf(n)
        runTest {
            val scheduler = SyncScheduler(
                scope = this,
                nowMs = { testScheduler.currentTime },
                shared = { sharedLists(n.store, n.keys, emptyList()) },
                // As the scheduler of GroceryApp: the open move goes on first, then the round.
                round = { id, r -> inn.resume(r); n.sync.round(id, r) },
            )
            scheduler.foreground()
        }
        assertTrue(counting.calls > 0)
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
    }

    @Test
    fun syncSharedFinishesAnOpenMove() {
        val (n, counting) = openMove()
        runBlocking { syncShared(n, n.sync, inOf(n)) }
        assertTrue(counting.calls > 0)
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
    }

    @Test
    fun nothingIsCalledWhenNothingIsOpenAndNoListIsShared() {
        fresh()
        val p = c.phones[0]
        runBlocking { p.store.update(c.listId) { it.copy(relays = emptySet()) } }
        val counting = CountingRelays(relays)
        val sync = Sync(p.store, p.keys, counting, { now })
        val inn = inOf(p, sync)
        runTest {
            val scheduler = SyncScheduler(
                scope = this,
                nowMs = { testScheduler.currentTime },
                shared = { sharedLists(p.store, p.keys, emptyList()) },
                round = { id, r -> inn.resume(r); sync.round(id, r) },
            )
            scheduler.edited(c.listId)
            scheduler.foreground()
            scheduler.startPeriodic()
            testScheduler.advanceTimeBy(SyncScheduler.PERIOD_MS * 2)
        }
        runBlocking { syncShared(p, sync, inn) }
        assertEquals(0, counting.calls)
    }
}
