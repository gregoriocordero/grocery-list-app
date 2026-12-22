package app.grocerylist.shared

import app.grocerylist.shared.RandomEdits.Phone
import org.junit.Assert.assertArrayEquals
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

/** Laws of merge on random states: commutative, associative, idempotent, and an older copy changes nothing. */
@RunWith(RobolectricTestRunner::class)  // decodes snapshots: the codec reads org.json
class MergeLawsTest {
    /** States of three phones from one random history (edits and some merges), in the order they were made. */
    private fun history(seed: Long, steps: Int): List<ListState> {
        val rng = Random(seed)
        val phones = (0 until 3).map { Phone(RandomEdits.key(rng), tallies = true, inventoryOn = true) }
        val states = MutableList(3) { Lists.empty() }
        val all = ArrayList<ListState>()
        repeat(steps) {
            val r = rng.nextInt(3)
            if (rng.nextInt(6) == 0) states[r] = merge(states[r], states[rng.nextInt(3)])
            else (RandomEdits.step(rng, states[r], phones[r]) as? Outcome.Done)?.let { states[r] = it.state }
            all += states[r]
        }
        return all
    }

    /** The states one phone had, in order: each is an ancestor of the next, as a copy it kept. */
    private fun chain(seed: Long, steps: Int): List<ListState> {
        val rng = Random(seed)
        val phone = Phone(RandomEdits.key(rng), tallies = true, inventoryOn = true)
        var s = Lists.empty()
        return List(steps) {
            (RandomEdits.step(rng, s, phone) as? Outcome.Done)?.let { s = it.state }
            s
        }
    }

    private fun bytes(s: ListState) = ListCodec.encode(s).toList()

    @Test
    fun commutativeAssociativeIdempotentOnRandomStates() {
        val rng = Random(7)
        for (seed in 1L..20L) {
            val states = history(seed, 120)
            repeat(40) {
                val a = states[rng.nextInt(states.size)]
                val b = states[rng.nextInt(states.size)]
                val c = states[rng.nextInt(states.size)]
                assertEquals("commutative, seed $seed", bytes(merge(a, b)), bytes(merge(b, a)))
                assertEquals("associative, seed $seed", bytes(merge(merge(a, b), c)), bytes(merge(a, merge(b, c))))
                assertEquals("idempotent, seed $seed", bytes(a), bytes(merge(a, a)))
            }
        }
    }

    @Test
    fun olderCopyOfItselfChangesNothing() {
        for (seed in 1L..20L) {
            val states = chain(seed, 150)
            for (i in states.indices step 5) {
                for (j in i until states.size step 7) {
                    // an older copy of the same phone: merging it into the newer state changes nothing
                    assertArrayEquals("seed $seed: $i into $j", bytes(states[j]).toByteArray(), bytes(merge(states[j], states[i])).toByteArray())
                }
            }
        }
    }

    @Test
    fun joiningWithAnEmptyCopyOfTheSameListChangesNothing() {
        val s = Lists.empty().withCategory(Lists.ALICE, "CAT00001", "Fruit")
        assertEquals(bytes(s), bytes(merge(s, Lists.empty())))
    }

    private val keys = (0 until 5).map { Lists.key(0x100 + it) }
    private val catIds = (1..6).map { "CAT0000$it" }
    private val itemIds = (1..8).map { "APP0000$it" }
    private val invIds = (1..3).map { "NVT0000$it" }
    private val hosts = listOf("relay.one.example", "relay.two.example", "r.example")
    private val names = listOf("Pear", "Umlaut \"q\"\\", "tab\tnl\n", "\u202Eabc", "\uD83C\uDF4E", "", "\u0001\u007f\u0085")
    private val positions = listOf("b", "n", "ab", "an", "zz", "abz", "m", "c")
    private val secret = "Zz9_-aB0cD1eF2gH3iJ4kA"

    private fun counter(r: Random): Long = when (r.nextInt(8)) {
        0 -> 0L
        1 -> 1L
        2 -> 2L
        3 -> MAX_COUNTER
        4 -> MAX_COUNTER - 1
        5 -> r.nextInt(5).toLong()
        else -> (r.nextDouble() * MAX_COUNTER).toLong()
    }
    private fun stamp(r: Random) = Stamp(counter(r), keys[r.nextInt(keys.size)])
    private fun <T> field(r: Random, v: T) = Field(stamp(r), v)
    private fun num(r: Random): Long = when (r.nextInt(4)) {
        0 -> 0L
        1 -> MAX_COUNTER
        2 -> 1L
        else -> (r.nextDouble() * MAX_COUNTER).toLong()
    }
    private fun hex(r: Random) = (1..64).map { "0123456789abcdef"[r.nextInt(16)] }.joinToString("")
    private fun position(r: Random): String =
        if (r.nextInt(60) == 0) "n".repeat(5000) else positions[r.nextInt(positions.size)] + (if (r.nextBoolean()) positions[r.nextInt(positions.size)] else "")
    private fun tallies(r: Random): Map<String, Tally> =
        if (r.nextInt(60) == 0) (0 until 2000).associate { hex(r) to Tally(num(r), num(r)) }
        else (keys.shuffled(r).take(r.nextInt(4)) + (if (r.nextInt(4) == 0) listOf(hex(r)) else emptyList()))
            .associateWith { Tally(num(r), num(r)) }

    /** The reviewer's generator: hostile, often refused, sometimes accepted. Equal stamps, marks on both sides, missing categories. */
    private fun hostileState(r: Random): ListState {
        val cats = catIds.shuffled(r).take(r.nextInt(5)).associateWith {
            CategoryRecord(field(r, names[r.nextInt(names.size)]), field(r, position(r)), field(r, r.nextBoolean()))
        }
        val items = itemIds.shuffled(r).take(r.nextInt(7)).associateWith {
            val count = if (r.nextBoolean()) null else CountRecord(stamp(r), num(r), tallies(r))
            ItemRecord(
                name = field(r, names[r.nextInt(names.size)]),
                unit = field(r, if (r.nextBoolean()) null else names[r.nextInt(names.size)]),
                toBuy = field(r, r.nextBoolean()),
                buyQty = field(r, if (r.nextBoolean()) null else num(r)),
                categoryId = field(r, (catIds + listOf("CAT0000Z")).let { it[r.nextInt(it.size)] }),
                position = field(r, position(r)),
                tallies = tallies(r),
                count = count,
            )
        }
        val raw = ListState(
            id = Lists.ID,
            hi = when (r.nextInt(4)) { 0 -> 0L; 1 -> MAX_COUNTER; else -> (r.nextDouble() * MAX_COUNTER).toLong() },
            name = field(r, names[r.nextInt(names.size)]),
            creatorName = field(r, if (r.nextBoolean()) null else names[r.nextInt(names.size)]),
            categories = cats,
            items = items,
            deletedItems = itemIds.shuffled(r).take(r.nextInt(4)).toSet() - items.keys,
            adds = (0 until r.nextInt(3)).map {
                AddRecord(hex(r), names[r.nextInt(names.size)], hex(r), hex(r) + hex(r), invIds[r.nextInt(invIds.size)])
            }.toSet(),
            invitations = invIds.shuffled(r).take(r.nextInt(3)).associateWith { Invitation(it, secret, num(r), r.nextBoolean(), r.nextBoolean()) },
            relays = hosts.shuffled(r).take(r.nextInt(4)).toSet(),
        )
        // hi raised to cover the counters, so that most states are accepted; the rest stay hostile
        return raw.copy(hi = maxOf(raw.hi, counters(raw)))
    }

    /** Decode refuses a hi below a counter, and an item that is both live and deleted. */
    @Test
    fun hiBelowACounterAndALiveDeletedItemAreRefused() {
        val s = Lists.empty().withCategory(Lists.ALICE, "CAT00001", "Shelf").withItem(Lists.ALICE, "APP00001", "CAT00001", "Rice")
        assertTrue(ListCodec.decode(ListCodec.encode(s)) is Decoded.Ok)
        assertEquals(Decoded.Malformed("hi below a counter"), ListCodec.decode(ListCodec.encode(s.copy(hi = 0))))
        assertEquals(Decoded.Malformed("item both live and deleted"), ListCodec.decode(ListCodec.encode(s.copy(deletedItems = setOf("APP00001")))))
    }

    /** merge(a, a) == a for every state the codec accepts (decoded back to the same state). */
    @Test
    fun mergeWithItselfChangesNothingForEveryAcceptedState() {
        val r = Random(5)
        var accepted = 0
        repeat(200) {
            val s = hostileState(r)
            val d = ListCodec.decode(ListCodec.encode(s))
            if (d is Decoded.Ok && d.state == s) {
                accepted++
                assertArrayEquals("accepted state $it", bytes(s).toByteArray(), bytes(merge(s, s)).toByteArray())
            }
        }
        assertTrue("accepted states in the sample: $accepted", accepted >= 10)
    }
}
