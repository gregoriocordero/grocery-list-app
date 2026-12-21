package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.CAROL
import app.grocerylist.shared.Lists.DAN
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.joinAll
import app.grocerylist.shared.Lists.orders
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stock results listed in B5 (known results) and A3 (points 1 to 4), each a test. Every order of merges is checked. */
class StockExamplesTest {
    private val cat = "CAT00001"
    private val item = "APP00001"

    private fun shown(vararg states: ListState): Long {
        val results = orders(states.toList()).map { joinAll(it) }
        assertEquals(1, results.map { ListCodec.encode(it).toList() }.toSet().size)
        return stock(results.first(), item).shown
    }

    private fun base(stock: Int = 0): ListState {
        val s = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, item, cat, "Rice")
        return if (stock == 0) s else s.withStock(CAROL, item, stock)
    }

    @Test
    fun b5_twoPeopleAddTwoEachIsPlusFour() {
        val b = base()
        assertEquals(4L, shown(b.withStock(ALICE, item, 2), b.withStock(BOB, item, 2)))
    }

    @Test
    fun b5_bothTypeFiveWithShownEightIsFive() {
        val b = base(stock = 8)
        assertEquals(5L, shown(done(typeStock(b, ALICE, item, 5)), done(typeStock(b, BOB, item, 5))))
    }

    @Test
    fun b5_typeFiveWhileAnotherBuysTwoIsSeven() {
        val b = base(stock = 3)
        assertEquals(7L, shown(done(typeStock(b, ALICE, item, 5)), done(tick(b, BOB, item, true, 2))))
    }

    @Test
    fun b5_threeTypeFiveSixSevenIsSevenBecauseOfTheLargestKey() {
        val b = base(stock = 1)
        val five = done(typeStock(b, ALICE, item, 5))
        val six = done(typeStock(b, BOB, item, 6))
        val seven = done(typeStock(b, CAROL, item, 7))
        assertEquals(7L, shown(five, six, seven))
    }

    @Test
    fun b5_bothUseOneFromStockOneThenEachBuysTwoIsThreeNotFour() {
        val b = base(stock = 0).withStock(DAN, item, 1)
        val a = done(minus(b, ALICE, item))
        val bo = done(minus(b, BOB, item))
        val merged = joinAll(listOf(a, bo))
        assertEquals(0L, stock(merged, item).shown)
        val buyA = done(tick(a, ALICE, item, true, 2))
        val buyB = done(tick(bo, BOB, item, true, 2))
        assertEquals(3L, shown(buyA, buyB))
    }

    @Test
    fun b5_phoneOffForLongTypesFiveAfterTenPurchasesItNeverSawIsFifteen() {
        val old = base(stock = 0)
        var fresh = old
        repeat(10) { fresh = done(tick(fresh, ALICE, item, true, 1)) }
        val offline = done(typeStock(old, DAN, item, 5))
        assertEquals(15L, shown(fresh, offline))
    }

    @Test
    fun b5_stockOfAnItemDeletedAtTheSameTimeIsLost() {
        val b = base(stock = 2)
        val deleted = done(deleteItem(b, ALICE, item))
        val bought = done(plus(b, BOB, item))
        val merged = joinAll(listOf(deleted, bought))
        assertTrue(item !in merged.items)
    }

    @Test
    fun a3_point1_countFiveAfterOthersBoughtTenIsFifteen() {
        val b = base(stock = 0)
        var fresh = b
        repeat(10) { fresh = done(tick(fresh, BOB, item, true, 1)) }
        assertEquals(15L, shown(fresh, done(typeStock(b, ALICE, item, 5))))
    }

    /** A3 point 2 is the same case as b5_threeTypeFive: the test name says which. */
    @Test
    fun a3_point2_threeTypingFiveSixSevenIsSeven() {
        val b = base(stock = 1)
        assertEquals(7L, shown(done(typeStock(b, ALICE, item, 5)), done(typeStock(b, BOB, item, 6)), done(typeStock(b, CAROL, item, 7))))
    }

    @Test
    fun a3_point3_stockOneTwoUsesThenEachBuysTwoIsThree() {
        val b = base(stock = 0).withStock(DAN, item, 1)
        val buyA = done(tick(done(minus(b, ALICE, item)), ALICE, item, true, 2))
        val buyB = done(tick(done(minus(b, BOB, item)), BOB, item, true, 2))
        assertEquals(3L, shown(buyA, buyB))
    }

    @Test
    fun a3_point4_typeFiveWhileSomeoneBuysTwoIsSeven() {
        val b = base(stock = 3)
        assertEquals(7L, shown(done(typeStock(b, ALICE, item, 5)), done(tick(b, BOB, item, true, 2))))
    }
}
