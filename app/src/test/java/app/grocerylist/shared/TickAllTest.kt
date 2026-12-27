package app.grocerylist.shared

import app.grocerylist.crypto.Derive
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.StateMessage
import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

/** Tick all and untick all: one edit, one stamp, only the items shown. Invented data. */
@RunWith(RobolectricTestRunner::class)  // the size test seals snapshots: the codec reads org.json
class TickAllTest {
    private val cat = "CAT00001"
    private val rice = "APP00001"
    private val bread = "APP00002"
    private val milk = "APP00003"

    private fun base() = empty().withCategory(ALICE, cat, "Pantry")
        .withItem(ALICE, rice, cat, "Rice").withItem(ALICE, bread, cat, "Bread").withItem(ALICE, milk, cat, "Milk")

    @Test
    fun inventoryOffTicksEveryShownItemAndKeepsStockAndTallies() {
        val s = base().withStock(BOB, rice, 2)
        val r = done(tickAll(s, ALICE, inventoryOn = false, bought = mapOf(rice to 5L, bread to 1L)))
        assertEquals(false, r.items.getValue(rice).toBuy.value)
        assertEquals(false, r.items.getValue(bread).toBuy.value)
        assertEquals(true, r.items.getValue(milk).toBuy.value)
        assertEquals(s.items.getValue(rice).tallies, r.items.getValue(rice).tallies)
        assertEquals(s.items.getValue(rice).count, r.items.getValue(rice).count)
        assertEquals(Stock(2, 2), stock(r, rice))
    }

    @Test
    fun inventoryOnGivesEachItemItsOwnNumberAsSingleTickDoes() {
        val s = base()
        val r = done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 3L, bread to 0L)))
        assertEquals(done(tick(s, ALICE, rice, true, 3)).items.getValue(rice), r.items.getValue(rice))
        assertEquals(done(tick(s, ALICE, bread, true, 0)).items.getValue(bread), r.items.getValue(bread))
        assertEquals(Stock(3, 3), stock(r, rice))
        assertEquals(Stock(0, 0), stock(r, bread))
        assertEquals(true, r.items.getValue(milk).toBuy.value)
    }

    @Test
    fun aSingleItemMapEqualsSingleTickExactly() {
        val s = base().withStock(BOB, rice, 1)
        assertEquals(done(tick(s, ALICE, rice, true, 4)), done(tickAll(s, ALICE, true, mapOf(rice to 4L))))
    }

    @Test
    fun alreadyTickedItemInTheMapGetsNoStockAndKeepsItsStamp() {
        val s = done(tick(base(), BOB, rice, inventoryOn = true, bought = 2))
        val r = done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 5L, bread to 1L)))
        assertEquals(Stock(2, 2), stock(r, rice))
        assertEquals(s.items.getValue(rice), r.items.getValue(rice))
        assertEquals(Stock(1, 1), stock(r, bread))
    }

    @Test
    fun nothingToChangeReturnsTheSameStateAndUsesNoCounter() {
        val s = done(tick(base(), BOB, rice, inventoryOn = true, bought = 1))
        assertSame(s, done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 9L))))
        assertSame(s, done(tickAll(s, ALICE, inventoryOn = true, bought = emptyMap())))
        assertSame(s, done(untickAll(s, ALICE, listOf(milk))))
    }

    @Test
    fun goneItemIsSkippedAndAnItemNotInTheMapStaysToBuy() {
        val s = base()
            .let { done(deleteItem(it, BOB, bread)) }
            .let { done(addItem(it, BOB, "APP00004", cat, "Tea")) }
        val r = done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 1L, bread to 4L)))
        assertNull(r.items[bread])
        assertEquals(Stock(1, 1), stock(r, rice))
        assertEquals(true, r.items.getValue("APP00004").toBuy.value)
        assertEquals(s.items.getValue(milk), r.items.getValue(milk))
    }

    @Test
    fun negativeTrueTotalIsWrittenAsZeroBeforeAddingAsSingleTickDoes() {
        val bobPlus = done(plus(base(), BOB, rice))                       // Rice: BOB added 1
        val aliceCounts = done(typeStock(bobPlus, ALICE, rice, 0))        // count 0, seen BOB (1, 0)
        val bobMinus = done(minus(bobPlus, BOB, rice))                    // BOB used 1
        val merged = merge(aliceCounts, bobMinus)
        assertEquals(Stock(-1, 0), stock(merged, rice))
        val bulk = done(tickAll(merged, ALICE, inventoryOn = true, bought = mapOf(rice to 2L)))
        val single = done(tick(merged, ALICE, rice, inventoryOn = true, bought = 2))
        assertEquals(0L, bulk.items.getValue(rice).count?.value)
        assertEquals(Stock(2, 2), stock(bulk, rice))
        assertEquals(single, bulk)
    }

    @Test
    fun aNumberAboveTheLimitRefusesTheWholeCall() {
        val s = base()
        assertEquals(
            Outcome.Refused(Refusal.NUMBER_LIMIT),
            tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 1L, bread to MAX_COUNTER + 1)),
        )
    }

    @Test
    fun aNegativeNumberIsRequired() {
        assertThrows(IllegalArgumentException::class.java) {
            tickAll(base(), ALICE, inventoryOn = true, bought = mapOf(rice to -1L))
        }
    }

    @Test
    fun oneEditUsesOneCounterForManyItems() {
        val s = base()
        val r = done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 1L, bread to 2L, milk to 3L)))
        assertEquals(s.hi + 1, r.hi)
        assertEquals(Stamp(s.hi + 1, ALICE), r.items.getValue(milk).toBuy.stamp)
    }

    @Test
    fun untickAllKeepsStockSkipsGoneItemsAndKeepsStampsOfItemsToBuy() {
        val ticked = done(tickAll(base(), BOB, inventoryOn = true, bought = mapOf(rice to 2L, bread to 1L)))
        val s = done(deleteItem(ticked, BOB, milk))
        val r = done(untickAll(s, ALICE, listOf(rice, bread, milk, "APP00009")))
        assertEquals(true, r.items.getValue(rice).toBuy.value)
        assertEquals(true, r.items.getValue(bread).toBuy.value)
        assertEquals(Stock(2, 2), stock(r, rice))
        assertEquals(Stock(1, 1), stock(r, bread))
        assertNull(r.items[milk])
        assertEquals(s.hi + 1, r.hi)
    }

    @Test
    fun mergeOfTickAllWithAnotherPhoneGivesTheSameStateInBothOrders() {
        val s = base()
        val a = done(tickAll(s, ALICE, inventoryOn = true, bought = mapOf(rice to 2L, bread to 1L)))
        val renamed = done(renameList(s, BOB, "Shop B"))
        val b = done(tick(renamed, BOB, rice, inventoryOn = true, bought = 4))
            .let { done(tick(it, BOB, milk, inventoryOn = false, bought = 0)) }
        val ab = merge(a, b)
        assertEquals(ab, merge(b, a))
        assertEquals("Shop B", ab.name.value)
        assertEquals(Stock(6, 6), stock(ab, rice))           // ALICE 2 + BOB 4
        assertEquals(Stock(1, 1), stock(ab, bread))
        assertEquals(false, ab.items.getValue(milk).toBuy.value)
        // BOB's tick is his second edit (counter hi + 2): his stamp is the larger one and wins on rice
        assertEquals(Stamp(s.hi + 2, BOB), ab.items.getValue(rice).toBuy.stamp)
        assertEquals(Stamp(s.hi + 1, ALICE), ab.items.getValue(bread).toBuy.stamp)
    }

    /** Rice and bread, each at a true total of -1: BOB added 1, ALICE wrote count 0 seeing it, BOB then used 1. */
    private fun negativeBase(): ListState {
        val seen = done(plus(done(plus(base(), BOB, rice)), BOB, bread))
        val counted = listOf(rice, bread).fold(seen) { x, id -> done(typeStock(x, ALICE, id, 0)) }
        val used = listOf(rice, bread).fold(seen) { x, id -> done(minus(x, BOB, id)) }
        return merge(counted, used)
    }

    @Test
    fun negativeTrueTotalsOfSeveralItemsEachEndAtExactlyTheNumberBought() {
        val merged = negativeBase()
        assertEquals(Stock(-1, 0), stock(merged, rice))
        assertEquals(Stock(-1, 0), stock(merged, bread))
        val r = done(tickAll(merged, ALICE, inventoryOn = true, bought = mapOf(rice to 2L, bread to 3L)))
        assertEquals(Stock(2, 2), stock(r, rice))
        assertEquals(Stock(3, 3), stock(r, bread))
        assertEquals(0L, r.items.getValue(rice).count?.value)
        assertEquals(0L, r.items.getValue(bread).count?.value)
    }

    @Test
    fun aTallyAtTheLimitInsideTheCallRefusesTheWholeCall() {
        val s = base()
        val atLimit = s.copy(
            items = s.items + (rice to s.items.getValue(rice).copy(tallies = mapOf(ALICE to Tally(MAX_COUNTER, 0)))),
        )
        val before = atLimit.copy()
        assertEquals(
            Outcome.Refused(Refusal.NUMBER_LIMIT),
            tickAll(atLimit, ALICE, inventoryOn = true, bought = mapOf(rice to 1L, bread to 1L)),
        )
        assertEquals(before, atLimit)
        assertEquals(Stock(1, 1), stock(done(tickAll(atLimit, ALICE, true, mapOf(bread to 1L))), bread))
    }

    @Test
    fun twoPhonesTickingAllAtOnceWithNegativeTotalsMergeLikeTwoRunsOfSingleTicks() {
        val nb = negativeBase()
        val a = done(tickAll(nb, ALICE, inventoryOn = true, bought = mapOf(rice to 2L, bread to 3L)))
        val b = done(tickAll(nb, BOB, inventoryOn = true, bought = mapOf(rice to 5L, bread to 1L)))
        val singleA = done(tick(done(tick(nb, ALICE, rice, true, 2)), ALICE, bread, true, 3))
        val singleB = done(tick(done(tick(nb, BOB, rice, true, 5)), BOB, bread, true, 1))
        val bulk = merge(a, b)
        val singles = merge(singleA, singleB)
        assertEquals(bulk, merge(b, a))
        assertEquals(singles, merge(singleB, singleA))
        for (id in listOf(rice, bread)) {
            assertEquals(stock(singles, id), stock(bulk, id))
            assertEquals(singles.items.getValue(id).toBuy.value, bulk.items.getValue(id).toBuy.value)
            assertEquals(singles.items.getValue(id).tallies, bulk.items.getValue(id).tallies)
            assertEquals(singles.items.getValue(id).count?.value, bulk.items.getValue(id).count?.value)
        }
        assertEquals(Stock(7, 7), stock(bulk, rice))   // ALICE 2 + BOB 5
        assertEquals(Stock(4, 4), stock(bulk, bread))  // ALICE 3 + BOB 1
    }

    @Test
    fun untickAllOnItemsAnotherMemberTickedMakesThemToBuyAgainAndKeepsStock() {
        val ticked = done(tickAll(base(), BOB, inventoryOn = true, bought = mapOf(rice to 2L, bread to 1L)))
        val r = done(untickAll(ticked, ALICE, listOf(rice, bread)))
        assertEquals(true, r.items.getValue(rice).toBuy.value)
        assertEquals(true, r.items.getValue(bread).toBuy.value)
        assertEquals(Stamp(ticked.hi + 1, ALICE), r.items.getValue(rice).toBuy.stamp)
        assertEquals(Stock(2, 2), stock(r, rice))
        assertEquals(Stock(1, 1), stock(r, bread))
    }

    /** Base of [ids] items: one stamp for every field when [shared], else one edit per field (distinct stamps). */
    private fun sizeBase(me: String, listId: ByteArray, ids: List<String>, shared: Boolean): ListState {
        if (!shared) return ids.fold(empty().copy(id = Derive.listIdToken(listId)).withCategory(me, cat, "Pantry")) {
            s, id -> s.withItem(me, id, cat, "Item $id")
        }
        val st = Stamp(1, me)
        val pos = Positions.spread(ids.size)
        return ListState(
            id = Derive.listIdToken(listId),
            hi = 1,
            name = Field(st, "Weekly shopping list"),
            creatorName = Field(st, "Ana"),
            categories = mapOf(cat to CategoryRecord(Field(st, "Pantry"), Field(st, "a"), Field(st, false))),
            items = ids.mapIndexed { i, id ->
                id to ItemRecord(
                    name = Field(st, "Item $id"),
                    unit = Field<String?>(st, null),
                    toBuy = Field(st, true),
                    buyQty = Field<Long?>(st, null),
                    categoryId = Field(st, cat),
                    position = Field(st, pos[i]),
                    tallies = emptyMap(),
                    count = null,
                )
            }.toMap(),
            deletedItems = emptySet(),
            adds = emptySet(),
            invitations = emptyMap(),
            relays = emptySet(),
        )
    }

    /** Sealed snapshot size of a shared list of [n] items: before, after one tickAll, after n single ticks. */
    private fun sizes(n: Int, inventoryOn: Boolean, shared: Boolean): Triple<Int, Int, Int> {
        val me = Fixture.hex(Fixture.key(1))
        val listId = Fixture.listId(Fixture.key(1))
        val rng = Random(7)
        val known = mutableSetOf<String>()
        val ids = (0 until n).map { Ids.next(known, rng).also(known::add) }
        val s = sizeBase(me, listId, ids, shared)
        fun size(x: ListState) = StateMessage.seal(
            Fixture.key(1), x, listId, 0L, ByteArray(32) { (it + 9).toByte() }, null, Fixture.NOW, Fixture.rnd(),
        ).size
        val before = size(s)
        val bulk = size(done(tickAll(s, me, inventoryOn, ids.associateWith { 1L })))
        val singles = size(ids.fold(s) { acc, id -> done(tick(acc, me, id, inventoryOn, 1)) })
        return Triple(before, bulk, singles)
    }

    @Test
    fun tickAllSealsNoBiggerThanTheSameNumberOfSingleTicks() {
        for (shared in listOf(false, true)) for (inventoryOn in listOf(true, false)) for (n in listOf(50, 200, 400)) {
            val (before, bulk, singles) = sizes(n, inventoryOn, shared)
            println("TICKALL_SIZE items=$n inventory=$inventoryOn sharedStamp=$shared before=$before tickAll=$bulk singleTicks=$singles")
            assertTrue("items=$n inventory=$inventoryOn shared=$shared: tickAll $bulk > singles $singles", bulk <= singles)
        }
    }
}
