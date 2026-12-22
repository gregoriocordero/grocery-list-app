package app.grocerylist.sync

import app.grocerylist.shared.Ids
import app.grocerylist.shared.RandomEdits
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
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
 * Seeded random runs: edits, rounds, and relays that go silent, drop answers, keep old versions. After a quiet
 * pass each phone must hold the same bytes, and every item's stock must equal the number of successful "plus"
 * edits: a round never counts a change twice and never loses one.
 */
@RunWith(RobolectricTestRunner::class)
class SyncRandomTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun plusOnlyRunsMatchStockOracle() {
        val relays = FakeRelays(Random(1))
        var now = 1_800_000_000L
        val runs = 30
        val cluster = Cluster(tmp.root, Cluster.ctx(), relays, 1, { now })
        cluster.setUp()
        repeat(runs) { run ->
            if (run > 0) { cluster.reset(); cluster.setUp() }
            val r = Random(run.toLong())
            val plusCount = HashMap<String, Int>()
            repeat(8) {
                now += r.nextLong(0, 30)
                val p = cluster.phones[r.nextInt(cluster.phones.size)]
                when (r.nextInt(10)) {
                    in 0..3 -> edit(cluster, p, r, plusCount)
                    in 4..7 -> runBlocking { p.sync.round(cluster.listId, emptyList()) }
                    8 -> {
                        val f = relays.relay(cluster.urls[r.nextInt(cluster.urls.size)])
                        when (r.nextInt(4)) {
                            0 -> f.silent = !f.silent
                            1 -> f.withhold = !f.withhold
                            2 -> f.dropQueries = !f.dropQueries
                            else -> f.oldVersions = !f.oldVersions
                        }
                    }
                }
            }
            relays.healthy()
            repeat(2) { cluster.phones.forEach { p -> runBlocking { p.sync.round(cluster.listId, emptyList()) } } }
            val states = cluster.phones.map { runBlocking { it.store.read(cluster.listId)!! } }
            val bytes = cluster.phones.map { it.stateBytes(cluster.listId) }
            assertTrue("run $run: phones differ", bytes.all { it.contentEquals(bytes[0]) })
            for ((id, _) in states[0].items) {
                assertEquals("run $run item $id", (plusCount[id] ?: 0).toLong(), stock(states[0], id).total)
            }
        }
    }

    private fun edit(cluster: Cluster, p: Phone, r: Random, plusCount: MutableMap<String, Int>) {
        val s = runBlocking { p.store.read(cluster.listId)!! }
        val known = s.categories.keys + s.items.keys + s.deletedItems
        val catId = s.categories.keys.firstOrNull()
        var done: String? = null
        runBlocking {
            p.store.update(cluster.listId) { st ->
                val o: Outcome = when {
                    catId == null -> addCategory(st, p.hex, Ids.next(known, cluster.rnd), "Cat")
                    st.items.isEmpty() || r.nextInt(3) == 0 -> Ids.next(known, cluster.rnd).let { id ->
                        addItem(st, p.hex, id, catId, "Item").also { if (it is Outcome.Done) done = "" }
                    }
                    else -> st.items.keys.random(r).let { id -> plus(st, p.hex, id).also { if (it is Outcome.Done) done = id } }
                }
                (o as? Outcome.Done)?.state ?: st
            }
        }
        done?.takeIf { it.isNotEmpty() }?.let { plusCount[it] = (plusCount[it] ?: 0) + 1 }
    }

    /** Every kind of edit from RandomEdits, 30 runs: after quiet rounds every phone holds the same bytes. */
    @Test
    fun randomEditsOfEveryKindConverge() {
        val relays = FakeRelays(Random(2))
        var now = 1_800_000_000L
        val cluster = Cluster(tmp.root, Cluster.ctx(), relays, 2, { now })
        cluster.setUp()
        repeat(30) { run ->
            if (run > 0) { cluster.reset(); cluster.setUp() }
            val r = Random(100L + run)
            val rng = java.util.Random(100L + run)
            val kinds = cluster.phones.map { RandomEdits.Phone(it.hex, tallies = true, inventoryOn = true) }
            repeat(10) {
                now += r.nextLong(0, 30)
                val i = r.nextInt(cluster.phones.size)
                val p = cluster.phones[i]
                when (r.nextInt(10)) {
                    in 0..4 -> runBlocking {
                        p.store.update(cluster.listId) { s -> (RandomEdits.step(rng, s, kinds[i]) as? Outcome.Done)?.state ?: s }
                    }
                    in 5..7 -> runBlocking { p.sync.round(cluster.listId, emptyList()) }
                    8 -> {
                        val f = relays.relay(cluster.urls[r.nextInt(cluster.urls.size)])
                        when (r.nextInt(4)) {
                            0 -> f.silent = !f.silent
                            1 -> f.withhold = !f.withhold
                            2 -> f.dropQueries = !f.dropQueries
                            else -> f.oldVersions = !f.oldVersions
                        }
                    }
                }
            }
            relays.healthy()
            repeat(2) { cluster.phones.forEach { p -> runBlocking { p.sync.round(cluster.listId, emptyList()) } } }
            val bytes = cluster.phones.map { it.stateBytes(cluster.listId) }
            assertTrue("run $run: phones differ", bytes.all { it.contentEquals(bytes[0]) })
        }
    }
}
