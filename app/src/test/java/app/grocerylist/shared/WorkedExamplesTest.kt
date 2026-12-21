package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.CAROL
import app.grocerylist.shared.Lists.DAN
import app.grocerylist.shared.Lists.orders
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.joinAll
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import app.grocerylist.shared.Lists

/** The worked examples of spec section 6, A4 (rows 1 to 6), each a test. */
class WorkedExamplesTest {
    private val cat = "CAT00001"
    private val catTwo = "CAT00002"

    /** Every order of the same states gives one result. */
    private fun sameEverywhere(vararg states: ListState): ListState {
        val results = orders(states.toList()).map { joinAll(it) }
        val bytes = results.map { ListCodec.encode(it).toList() }.toSet()
        assertEquals("one result for every order", 1, bytes.size)
        return results.first()
    }

    @Test
    fun row1_unitNewestCounterWinsEqualCounterLargerKeyWins_numberToBuyStays() {
        val base = empty().withCategory(ALICE, cat, "Fruit").withItem(ALICE, "APP00001", cat, "Apple")
        val alice = done(setUnit(base, ALICE, "APP00001", "kg"))
        val bob = done(setUnit(base, BOB, "APP00001", "g"))
        val carol = done(setBuyQty(base, CAROL, "APP00001", 3))
        val merged = sameEverywhere(alice, bob, carol)
        val apple = merged.items.getValue("APP00001")
        assertEquals("g", apple.unit.value)            // same counter; BOB's key is larger
        assertEquals(3L, apple.buyQty.value)           // Carol's change to another field stays
    }

    @Test
    fun row2_twoItemsDraggedToTheTop_bothOnTop_sameOrderEverywhere() {
        val base = empty().withCategory(ALICE, cat, "Fruit")
            .withItem(ALICE, "APP00001", cat, "Apple")
            .withItem(ALICE, "APP00002", cat, "Pear")
            .withItem(ALICE, "APP00003", cat, "Plum")
        val alice = done(moveItem(base, ALICE, "APP00003", 0))  // Plum to the top
        val bob = done(moveItem(base, BOB, "APP00002", 0))      // Pear to the top
        val merged = sameEverywhere(alice, bob)
        // both are placed between no item and Apple: same key, so the id decides: APP00002 before APP00003
        assertEquals(listOf("APP00002", "APP00003", "APP00001"), itemsOf(merged, cat))
        assertEquals(merged.items.getValue("APP00002").position.value, merged.items.getValue("APP00003").position.value)
    }

    @Test
    fun row3_deletedItemStaysDeleted_renameAndPurchaseOfOthersDoNotBringItBack() {
        val base = empty().withCategory(ALICE, cat, "Herbs").withItem(ALICE, "APP00001", cat, "Mint")
        val alice = done(deleteItem(base, ALICE, "APP00001"))
        val bob = done(renameItem(base, BOB, "APP00001", "Mint tea"))
        val carol = done(tick(base, CAROL, "APP00001", inventoryOn = true, bought = 2))
        val merged = sameEverywhere(alice, bob, carol)
        assertTrue("APP00001" !in merged.items)
        assertTrue("APP00001" in merged.deletedItems)
        // a phone that was off for 8 months still has the item; its copy cannot bring it back
        val oldPhone = done(plus(base, DAN, "APP00001"))
        assertTrue("APP00001" !in joinAll(listOf(oldPhone, merged)).items)
    }

    @Test
    fun row4_deletedCategoryReturnsWithItemAddedMeanwhile_movedItemIsDeleted() {
        val base = empty().withCategory(ALICE, cat, "Drinks").withCategory(ALICE, catTwo, "Fresh")
            .withItem(ALICE, "APP00001", cat, "Water").withItem(ALICE, "APP00002", cat, "Juice")
            .withItem(ALICE, "APP00003", cat, "Tea").withItem(ALICE, "APP00004", cat, "Soda")
            .withItem(ALICE, "APP00005", cat, "Milk").withItem(ALICE, "APP00006", cat, "Beer")
            .withItem(ALICE, "APP00008", catTwo, "Lettuce")
        val alice = done(deleteCategoryWithItems(base, ALICE, cat, itemsOf(base, cat)))          // BEVANDE deleted, 6 items
        val bob = done(addItem(done(changeCategory(base, BOB, "APP00003", catTwo)), BOB, "APP00007", cat, "Lemonade"))
        val merged = sameEverywhere(alice, bob)
        assertEquals(listOf(Group(cat, "Drinks", listOf("APP00007")), Group(catTwo, "Fresh", listOf("APP00008"))),
            groups(merged))
        assertTrue("APP00003" !in merged.items)   // Bob moved it out; Alice had marked it
    }

    @Test
    fun row4_moveTheItemsThenBobAddsToTheDeletedCategory_itemsInTarget_categoryReturnsWithNewItemOnly() {
        val base = empty().withCategory(ALICE, cat, "Drinks").withCategory(ALICE, catTwo, "Fresh")
            .withItem(ALICE, "APP00001", cat, "Water").withItem(ALICE, "APP00002", cat, "Juice")
            .withItem(ALICE, "APP00008", catTwo, "Lettuce")
        val alice = done(deleteCategoryMovingItems(base, ALICE, cat, catTwo, itemsOf(base, cat)))
        val bob = done(addItem(base, BOB, "APP00007", cat, "Lemonade"))
        val merged = sameEverywhere(alice, bob)
        assertEquals(listOf(Group(cat, "Drinks", listOf("APP00007")), Group(catTwo, "Fresh", listOf("APP00008", "APP00001", "APP00002"))),
            groups(merged))
        assertEquals(catTwo, merged.items.getValue("APP00001").categoryId.value)
    }

    @Test
    fun row5_stockThreeAliceTwoBobTwoCarolMinusOneIsSix() {
        val base = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, "APP00001", cat, "Rice").withStock(CAROL, "APP00001", 3)
        val alice = base.withStock(ALICE, "APP00001", 2)
        val bob = base.withStock(BOB, "APP00001", 2)
        val carol = done(minus(base, CAROL, "APP00001"))
        val merged = sameEverywhere(alice, bob, carol)
        assertEquals(6L, stock(merged, "APP00001").shown)
    }

    @Test
    fun row5_stockShowsEightAliceAndBobBothTypeFiveIsFive() {
        val base = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, "APP00001", cat, "Rice").withStock(CAROL, "APP00001", 8)
        assertEquals(8L, stock(base, "APP00001").shown)
        val alice = done(typeStock(base, ALICE, "APP00001", 5))
        val bob = done(typeStock(base, BOB, "APP00001", 5))
        assertEquals(5L, stock(sameEverywhere(alice, bob), "APP00001").shown)
    }

    @Test
    fun row5_stockAliceTypesFiveWhileBobBuysTwoIsSeven() {
        val base = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, "APP00001", cat, "Rice").withStock(CAROL, "APP00001", 3)
        val alice = done(typeStock(base, ALICE, "APP00001", 5))
        val bob = done(tick(base, BOB, "APP00001", inventoryOn = true, bought = 2))
        assertEquals(7L, stock(sameEverywhere(alice, bob), "APP00001").shown)
    }

    @Test
    fun row5_stockOneAliceAndBobEachUseOneCarolBuysTwoIsTwo_thenCarolAndDanBuyTwoIsFour() {
        val zed = Lists.key(0xe5)
        val base = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, "APP00001", cat, "Rice").withStock(zed, "APP00001", 1)
        val usedByAlice = done(minus(base, ALICE, "APP00001"))
        val usedByBob = done(minus(base, BOB, "APP00001"))
        val afterUses = sameEverywhere(usedByAlice, usedByBob)
        assertEquals(0L, stock(afterUses, "APP00001").shown)
        val carolBuys = done(tick(afterUses, CAROL, "APP00001", inventoryOn = true, bought = 2))
        val afterCarol = joinAll(listOf(carolBuys, afterUses))
        assertEquals(2L, stock(afterCarol, "APP00001").shown)
        // Dan has not seen Carol's purchase: he also starts from the true -1
        val danBuys = done(tick(afterUses, DAN, "APP00001", inventoryOn = true, bought = 2))
        assertEquals(4L, stock(sameEverywhere(carolBuys, danBuys), "APP00001").shown)
    }

    @Test
    fun row6_mergeNeverReadsTheClock() {
        // The clock rule is about relay events (Phase 2c); here the merge code must not read any clock.
        val sources = listOf("Merge.kt", "Edits.kt", "Positions.kt")
        for (file in sources) {
            val text = java.io.File("src/main/java/app/grocerylist/shared/$file").readText()
            for (word in listOf("System.", "Instant", "Date(", "Clock", "currentTime", "nanoTime")) {
                assertTrue("$file mentions $word", !text.contains(word))
            }
        }
    }

    private fun itemsOf(s: ListState, categoryId: String): List<String> =
        groups(s).first { it.categoryId == categoryId }.items
}
