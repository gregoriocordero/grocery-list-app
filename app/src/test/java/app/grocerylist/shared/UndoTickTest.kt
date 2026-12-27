package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Taking back a mistaken tick: stock goes down by the number, at most what is there. Invented data. */
@RunWith(RobolectricTestRunner::class)  // same runner as the other shared tests (codec reads org.json)
class UndoTickTest {
    private val cat = "CAT00001"
    private val rice = "APP00001"

    private fun base() = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, rice, cat, "Rice")

    /** Rice at a true total of -1: BOB added 1, ALICE wrote count 0 seeing it, BOB then used 1. */
    private fun negativeBase(): ListState {
        val seen = done(plus(base(), BOB, rice))
        val counted = done(typeStock(seen, ALICE, rice, 0))
        val used = done(minus(seen, BOB, rice))
        return merge(counted, used)
    }

    private fun toBuy(s: ListState) = s.items.getValue(rice).toBuy.value

    @Test
    fun tickThenUndoFromZeroGivesTheStockAndToBuyFromBefore() {
        val s = base()
        val u = done(undoTick(done(tick(s, ALICE, rice, true, 3)), ALICE, rice, 3))
        assertEquals(stock(s, rice), stock(u, rice))
        assertEquals(Stock(0, 0), stock(u, rice))
        assertEquals(toBuy(s), toBuy(u))
    }

    @Test
    fun tickThenUndoFromFiveGivesFive() {
        val s = base().withStock(BOB, rice, 5)
        val u = done(undoTick(done(tick(s, ALICE, rice, true, 3)), ALICE, rice, 3))
        assertEquals(Stock(5, 5), stock(u, rice))
        assertEquals(toBuy(s), toBuy(u))
    }

    @Test
    fun tickThenUndoWithACountRecordGivesTheCountAgain() {
        val s = done(typeStock(base(), BOB, rice, 4))
        val u = done(undoTick(done(tick(s, ALICE, rice, true, 2)), ALICE, rice, 2))
        assertEquals(Stock(4, 4), stock(u, rice))
        assertEquals(toBuy(s), toBuy(u))
    }

    @Test
    fun fromANegativeTotalTheUndoLeavesZeroBecauseTheTickWroteZero() {
        // Stock -1 (true). The tick writes count 0 first and adds 2: shown 2. Undo takes 2 back: true 0, shown 0.
        val s = negativeBase()
        val t = done(tick(s, ALICE, rice, true, 2))
        assertEquals(Stock(2, 2), stock(t, rice))
        val u = done(undoTick(t, ALICE, rice, 2))
        assertEquals(Stock(0, 0), stock(u, rice))
        assertEquals(0L, u.items.getValue(rice).count?.value)
        assertEquals(toBuy(s), toBuy(u))
    }

    @Test
    fun partOfTheTickUsedByAnotherPhoneMeanwhileIsTakenBackAsFarAsThereIs() {
        val t = done(tick(base(), ALICE, rice, true, 3))
        val m = done(minus(t, BOB, rice))                       // BOB used 1: shown 2
        val u = done(undoTick(m, ALICE, rice, 3))
        assertEquals(Stock(0, 0), stock(u, rice))               // takes back 2, not 3
        assertEquals(2L, u.items.getValue(rice).tallies.getValue(ALICE).used)
        assertEquals(true, toBuy(u))
    }

    @Test
    fun aCountTypedByAnotherPhoneAfterTheTickIsKeptAndTheItemIsToBuyAgain() {
        val t = done(tick(base(), ALICE, rice, true, 3))
        val typed = done(typeStock(t, BOB, rice, 5))            // count 5 saw ALICE's 3
        val u = done(undoTick(typed, ALICE, rice, 3))
        assertEquals(Stock(5, 5), stock(u, rice))               // the typed number is the truth
        assertEquals(true, toBuy(u))
    }

    @Test
    fun aCountTypedByAliceherselfAfterHerTickIsKept() {
        val t = done(tick(base(), ALICE, rice, true, 3))
        val typed = done(typeStock(t, ALICE, rice, 5))
        val u = done(undoTick(typed, ALICE, rice, 3))
        assertEquals(Stock(5, 5), stock(u, rice))
        assertEquals(true, toBuy(u))
    }

    @Test
    fun aCountTypedConcurrentlyDoesNotSeeTheTickSoTheTickStillCountsAndUndoTakesItBack() {
        val s = base()
        val a = done(tick(s, ALICE, rice, true, 3))             // ALICE's phone
        val b = done(typeStock(s, BOB, rice, 5))                // BOB types 5 without seeing the tick
        assertEquals(Stock(8, 8), stock(merge(a, b), rice))     // the tick is still on top
        assertEquals(merge(a, b), merge(b, a))
        val a2 = done(undoTick(a, ALICE, rice, 3))              // ALICE undoes on her phone
        val merged = merge(a2, b)
        assertEquals(merged, merge(b, a2))
        assertEquals(Stock(5, 5), stock(merged, rice))
        assertEquals(Stock(5, 5), stock(done(undoTick(merge(a, b), ALICE, rice, 3)), rice))
        assertEquals(true, toBuy(merged))
    }

    @Test
    fun aAlreadyToBuyItemIsNotChangedAtAll() {
        val s = base()
        assertSame(s, done(undoTick(s, ALICE, rice, 3)))
        // stock 2 is left by BOB: a second undo must not take it again
        val withBob = base().withStock(BOB, rice, 2)
        val u = done(undoTick(done(tick(withBob, ALICE, rice, true, 3)), ALICE, rice, 3))
        assertEquals(Stock(2, 2), stock(u, rice))
        assertSame(u, done(undoTick(u, ALICE, rice, 3)))
    }

    @Test
    fun boughtZeroIsUntick() {
        val t = done(tick(base(), ALICE, rice, true, 0))
        assertEquals(done(untick(t, ALICE, rice)), done(undoTick(t, ALICE, rice, 0)))
    }

    @Test
    fun goneItemIsRefused() {
        val s = done(deleteItem(base(), BOB, rice))
        assertEquals(Outcome.Refused(Refusal.ITEM_GONE), undoTick(s, ALICE, rice, 1))
    }

    @Test
    fun limitsRefuseTheWholeCall() {
        val t = done(tick(base(), ALICE, rice, true, 3))
        assertEquals(Outcome.Refused(Refusal.NUMBER_LIMIT), undoTick(t, ALICE, rice, MAX_COUNTER + 1))
        assertEquals(Outcome.Refused(Refusal.COUNTER_LIMIT), undoTick(t.copy(hi = MAX_COUNTER), ALICE, rice, 3))
    }

    @Test
    fun aNegativeNumberIsRequired() {
        assertThrows(IllegalArgumentException::class.java) { undoTick(base(), ALICE, rice, -1) }
    }

    @Test
    fun twoPhonesTickingTheSameItemMergeInBothOrders() {
        val s = base()
        val a = done(undoTick(done(tick(s, ALICE, rice, true, 2)), ALICE, rice, 2))  // ALICE ticks, then takes back
        val b = done(tick(s, BOB, rice, true, 5))                                    // BOB ticks and keeps it
        val ab = merge(a, b)
        assertEquals(ab, merge(b, a))
        assertEquals(Stock(5, 5), stock(ab, rice))              // ALICE 2 added, 2 used; BOB 5 kept
        // Known: ALICE's undo has counter hi+2, BOB's tick hi+1: the larger toBuy stamp wins, so the item shows
        // "to buy" with stock 5. The stock is right; the flag is the existing per-field rule (see the report).
        assertEquals(Stamp(s.hi + 2, ALICE), ab.items.getValue(rice).toBuy.stamp)
        assertEquals(true, toBuy(ab))
    }

    @Test
    fun twoUndoCallsSubtractOnlyOnce() {
        val t = done(tick(base().withStock(BOB, rice, 2), ALICE, rice, true, 3))   // stock 5
        val u1 = done(undoTick(t, ALICE, rice, 3))                                // stock 2
        val u2 = done(undoTick(u1, ALICE, rice, 3))
        assertSame(u1, u2)
        assertEquals(Stock(2, 2), stock(u2, rice))
    }
}
