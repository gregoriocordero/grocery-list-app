package app.grocerylist.shared

import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.RandomEdits.Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Random

/**
 * 1,000 seeded runs, 3 to 5 phones: random edits of every kind; snapshots delivered late, twice, out of order;
 * some only at the end. Own class so that it can run alone.
 */
class ReplicaOrdersTest {
    /** What the phones wrote, from the diffs of their own edits. The oracle reads only this. */
    private class Log {
        val added = HashSet<String>()
        val deleted = HashSet<String>()
        val writes = HashMap<String, MutableList<CountRecord>>()
        /** Net of added minus used, per item and phone key. */
        val net = HashMap<String, Long>()
        /** Every field value this phone wrote, per "item|field". */
        val fieldWrites = HashMap<String, MutableList<Field<*>>>()

        fun observe(phone: Phone, before: ListState, out: Outcome) {
            if (out !is Outcome.Done || out.state == before) return
            val after = out.state
            for ((id, item) in after.items) {
                val old = before.items[id]
                val prior = old?.fields().orEmpty()
                for ((name, field) in item.fields()) if (prior[name] != field) fieldWrites.getOrPut("$id|$name") { mutableListOf() } += field
                if (old == null) {
                    added += id
                    continue
                }
                if (item.count != old.count && item.count != null) writes.getOrPut(id) { mutableListOf() } += item.count
                val now = item.tallies[phone.key]
                val was = old.tallies[phone.key]
                val delta = (now?.let { it.added - it.used } ?: 0L) - (was?.let { it.added - it.used } ?: 0L)
                if (delta != 0L) net.merge("$id|${phone.key}", delta, Long::plus)
            }
            deleted += before.items.keys.filter { it !in after.items }
        }

        /** Value of the newest write (stamp, then the codec text), plus every net change, minus what it had seen. */
        fun expectedStock(id: String): Long {
            val list = writes[id].orEmpty()
            val newest = list.maxWithOrNull { a, b ->
                when {
                    a.stamp.counter != b.stamp.counter -> a.stamp.counter.compareTo(b.stamp.counter)
                    a.stamp.key != b.stamp.key -> a.stamp.key.compareTo(b.stamp.key)
                    else -> ListCodec.countJson(a).compareTo(ListCodec.countJson(b))
                }
            }
            val value = newest?.value ?: 0L
            val seen = newest?.seen.orEmpty().values.sumOf { it.added - it.used }
            val changes = net.filterKeys { it.startsWith("$id|") }.values.sum()
            return value + changes - seen
        }
    }

    private class Outcome1(val stateCount: Int, val merges: Int, val edits: Int, val refused: Int, val shared: Boolean)

    private var nonZeroStock = 0

    private fun runOne(seed: Long): Outcome1 {
        val rng = Random(seed)
        val n = 3 + rng.nextInt(3)
        val shared = rng.nextInt(3) == 0
        val keys = MutableList(n) { RandomEdits.key(rng) }
        if (shared) keys[1] = keys[0]            // two phones with one member key: equal stamps, no tallies
        val phones = keys.indices.map { i ->
            Phone(keys[i], tallies = !(shared && i <= 1), inventoryOn = rng.nextBoolean())
        }
        val states = MutableList(n) { Lists.empty() }
        val pool = mutableListOf<ListState>()
        val log = Log()
        var merges = 0
        var edits = 0
        var refused = 0
        repeat(60 + rng.nextInt(140)) {
            val r = rng.nextInt(n)
            when (rng.nextInt(10)) {
                0 -> pool += states[r]                                              // a snapshot goes out
                1 -> if (pool.isNotEmpty()) {                                       // one arrives: old, late or twice
                    states[r] = merge(states[r], pool[rng.nextInt(pool.size)])
                    merges++
                }
                else -> {
                    val before = states[r]
                    val out = RandomEdits.step(rng, before, phones[r])
                    edits++
                    if (out is Outcome.Refused) refused++
                    log.observe(phones[r], before, out)
                    if (out is Outcome.Done) states[r] = out.state
                }
            }
        }
        // the final exchange: everything reaches everyone, each in its own random order, one of them twice
        pool += states
        val finals = states.indices.map { r ->
            var s = states[r]
            val order = pool.shuffled(Random(seed * 31 + r))
            for (snap in order) { s = merge(s, snap); merges++ }
            for (snap in order.take(3)) { s = merge(s, snap); merges++ }
            s
        }
        val bytes = finals.map { ListCodec.encode(it) }
        val digests = bytes.map { MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } }
        assertEquals("seed $seed: identical bytes", 1, bytes.map { it.toList() }.toSet().size)
        assertEquals("seed $seed: identical hashes", 1, digests.toSet().size)
        val f = finals[0]
        assertEquals("seed $seed: same view", groups(f), groups(finals[n - 1]))
        for (id in log.deleted) {
            assertTrue("seed $seed: deleted item $id is back", id !in f.items && id in f.deletedItems)
        }
        for (id in log.added - log.deleted) {
            assertTrue("seed $seed: item $id added and never deleted is not visible",
                groups(f).any { g -> id in g.items })
        }
        for (id in f.items.keys) {
            assertEquals("seed $seed: stock of $id", log.expectedStock(id), stock(f, id).total)
            if (stock(f, id).total != 0L) nonZeroStock++
        }
        for ((id, item) in f.items) for ((name, field) in item.fields()) {
            val newest = log.fieldWrites["$id|$name"].orEmpty().maxWithOrNull { a, b -> ListCodec.compareFields(a, b) }
            assertEquals("seed $seed: $id.$name ends with its newest write", newest, field)
        }
        return Outcome1(f.items.size, merges, edits, refused, shared)
    }

    /** Intent: after renameItem the name is the input, and nothing else of the item changes. */
    @Test
    fun renameItemSetsTheNameToTheInput() {
        val s = Lists.empty().withCategory(Lists.ALICE, "CAT00001", "Shelf").withItem(Lists.ALICE, "APP00001", "CAT00001", "Rice")
        val before = s.items.getValue("APP00001")
        val after = Lists.done(renameItem(s, Lists.BOB, "APP00001", "Brown rice")).items.getValue("APP00001")
        assertEquals("Brown rice", after.name.value)
        assertEquals(before.position, after.position)
        assertEquals(before.categoryId, after.categoryId)
    }

    @Test
    fun thousandRandomRuns() {
        var merges = 0
        var edits = 0
        var refused = 0
        var sharedRuns = 0
        var liveItems = 0
        for (seed in 1L..1000L) {
            val r = runOne(seed)
            merges += r.merges
            edits += r.edits
            refused += r.refused
            if (r.shared) sharedRuns++
            liveItems += r.stateCount
        }
        assertTrue("enough items", liveItems > 5000)
        assertTrue("enough non-zero stock", nonZeroStock > 1000)
    }
}

/** The fields of an item record, by name. */
private fun ItemRecord.fields(): Map<String, Field<*>> = mapOf(
    "name" to name, "unit" to unit, "toBuy" to toBuy, "buyQty" to buyQty, "categoryId" to categoryId, "position" to position,
)
