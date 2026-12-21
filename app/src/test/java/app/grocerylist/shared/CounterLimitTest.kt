package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The 2^53 rule: accepted at the limit, every edit refused past it; the codec refuses 2^53 + 1 (decode, then merge). */
@RunWith(RobolectricTestRunner::class)
class CounterLimitTest {
    private val limit = MAX_COUNTER

    @Test
    fun counterTwoToTheFiftyThreeIsAcceptedThenEveryEditIsRefused() {
        val nearLimit = empty().withCategory(ALICE, "CAT00001", "Pantry").copy(hi = limit - 1)
        val last = done(renameList(nearLimit, ALICE, "Last"))
        assertEquals(limit, last.hi)                                              // 2^53 is written
        assertEquals(limit, last.name.stamp.counter)
        val edits = listOf(
            renameList(last, ALICE, "Over"),
            addCategory(last, ALICE, "CAT00002", "Over"),
            renameCategory(last, ALICE, "CAT00001", "Over"),
            addItem(last, ALICE, "APP00001", "CAT00001", "Over"),
            plus(last, ALICE, "APP00001"),
            addRelay(last, ALICE, "relay.example"),
            deleteCategoryWithItems(last, ALICE, "CAT00001", itemsOf(last, "CAT00001")),
        )
        for (e in edits) assertEquals(Outcome.Refused(Refusal.COUNTER_LIMIT), e)
    }

    @Test
    fun aNewStateAtTheLimitRefusesEvenANoChangeEdit() {
        val s = empty().copy(hi = limit)
        assertEquals(Outcome.Refused(Refusal.COUNTER_LIMIT), renameList(s, BOB, "Shop"))
    }

    @Test
    fun twoToTheFiftyThreePlusOneIsRefusedByTheCodecOnThePathDecodeThenMerge() {
        val a = empty().withCategory(ALICE, "CAT00001", "Pantry").copy(hi = limit - 1)
        val atLimit = done(renameList(a, ALICE, "Edge"))          // counter 2^53 from Alice
        val bytes = ListCodec.encode(atLimit)
        val decoded = ListCodec.decode(bytes) as Decoded.Ok        // accepted: the decode path reads it
        val other = ListCodec.decode(ListCodec.encode(empty().withCategory(BOB, "CAT00002", "Fresh"))) as Decoded.Ok
        val merged = merge(decoded.state, other.state)
        assertEquals(limit, merged.hi)
        // the same snapshot with one more: the codec says so before any merge runs
        val text = String(bytes, Charsets.UTF_8).replaceFirst("\"hi\":$limit", "\"hi\":${limit + 1}")
        assertEquals(Decoded.ImpossibleCounter, ListCodec.decode(text.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun tickWithTwoToTheFiftyThreeTwiceIsRefusedAndTheKeptStateRoundTrips() {
        val base = empty().withCategory(ALICE, "CAT00001", "Pantry")
            .withItem(ALICE, "APP00001", "CAT00001", "Rice")
        val once = done(tick(base, ALICE, "APP00001", inventoryOn = true, bought = limit))
        assertEquals(limit, once.items.getValue("APP00001").tallies.getValue(ALICE).added)
        val twice = tick(once, ALICE, "APP00001", inventoryOn = true, bought = limit)
        assertEquals(Outcome.Refused(Refusal.NUMBER_LIMIT), twice)     // nothing is written
        val bytes = ListCodec.encode(once)
        assertEquals(once, (ListCodec.decode(bytes) as Decoded.Ok).state)
        assertEquals(Outcome.Refused(Refusal.NUMBER_LIMIT), typeStock(once, BOB, "APP00001", limit + 1))
    }
}
