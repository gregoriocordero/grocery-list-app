package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

/** One phone's edits, what the pages show of a list, and the rules for names, limits and stock counts. */
@RunWith(RobolectricTestRunner::class)  // decodes snapshots: the codec reads org.json
class EditsTest {
    private val cat = "CAT00001"
    private val item = "APP00001"

    private fun base() = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, item, cat, "Rice")

    @Test
    fun aNewItemStartsAsToBuyWithNoUnitNoNumberAndNoStock() {
        val s = base()
        val rice = s.items.getValue(item)
        assertTrue(rice.toBuy.value)
        assertEquals(null, rice.unit.value)
        assertEquals(null, rice.buyQty.value)
        assertEquals(Stock(0, 0), stock(s, item))
    }

    @Test
    fun everyChangeUsesExactlyOneCounterAndANoChangeUsesNone() {
        val s = base()
        val renamed = done(renameItem(s, BOB, item, "Rice basmati"))
        assertEquals(s.hi + 1, renamed.hi)
        assertEquals(renamed.items.getValue(item).name.stamp, Stamp(s.hi + 1, BOB))
        val same = done(renameItem(renamed, BOB, item, "Rice basmati"))
        assertSame(renamed, same)                // a value that does not change writes no stamp
        assertEquals(renamed.hi, same.hi)
    }

    @Test
    fun tickWithInventoryOffChangesOnlyToBuy() {
        val s = base().withStock(BOB, item, 2)
        val ticked = done(tick(s, ALICE, item, inventoryOn = false, bought = 5))
        assertEquals(false, ticked.items.getValue(item).toBuy.value)
        assertEquals(s.items.getValue(item).tallies, ticked.items.getValue(item).tallies)
        assertEquals(s.items.getValue(item).count, ticked.items.getValue(item).count)
        assertEquals(2L, stock(ticked, item).shown)
    }

    @Test
    fun tickWithInventoryOnAddsTheAnswerAndUntickKeepsStock() {
        val s = base()
        val ticked = done(tick(s, ALICE, item, inventoryOn = true, bought = 3))
        assertEquals(3L, stock(ticked, item).shown)
        assertEquals(false, ticked.items.getValue(item).toBuy.value)
        val unticked = done(untick(ticked, ALICE, item))
        assertEquals(true, unticked.items.getValue(item).toBuy.value)
        assertEquals(3L, stock(unticked, item).shown)
    }

    @Test
    fun minusStopsAtZeroAndTheTrueTotalIsKept() {
        val s = base().withStock(BOB, item, 1)
        val one = done(minus(s, ALICE, item))
        assertEquals(Stock(0, 0), stock(one, item))
        assertSame(one, done(minus(one, ALICE, item)))  // shown 0: nothing changes
        // a merge that brings a later purchase: the true total can be below 0 until it is seen
        val seenNothing = done(tick(s, BOB, item, true, 0))
        assertEquals(1L, stock(seenNothing, item).shown)
    }

    @Test
    fun typingANumberWritesACountRecordAndSameTotalWritesNothing() {
        val s = base().withStock(BOB, item, 4)
        val typed = done(typeStock(s, ALICE, item, 7))
        assertEquals(Stock(7, 7), stock(typed, item))
        assertSame(s.items.getValue(item).count, s.items.getValue(item).count)
        assertSame(s, done(typeStock(s, ALICE, item, 4)))
    }

    @Test
    fun plusAddsOneAndTheShownStockNeverGoesBelowZero() {
        val s = base().withStock(BOB, item, 1)
        val more = done(plus(s, ALICE, item))
        assertEquals(2L, stock(more, item).shown)
    }

    @Test
    fun deleteCategoryWithItemsMarksTheShownItemsAndKeepsTheName() {
        val s = base().withItem(ALICE, "APP00002", cat, "Beans")
        val gone = done(deleteCategoryWithItems(s, BOB, cat, itemsOf(s, cat)))
        assertTrue(gone.deletedItems == setOf(item, "APP00002"))
        assertEquals("Pantry", gone.categories.getValue(cat).name.value)
        assertTrue(gone.categories.getValue(cat).deleted.value)
        assertEquals(emptyList<Group>(), groups(gone))
    }

    @Test
    fun deleteCategoryWithItemsDeletesOnlyTheShownItems() {
        val s = base().withItem(ALICE, "APP00002", cat, "Beans")
        val gone = done(deleteCategoryWithItems(s, BOB, cat, listOf(item)))
        assertEquals(setOf(item), gone.deletedItems)
        assertEquals(listOf("APP00002"), itemsOf(gone, cat))
        assertTrue(gone.categories.getValue(cat).deleted.value)
    }

    @Test
    fun deleteCategoryMovingItemsPutsThemAtTheEndOfTheTargetInOrder() {
        val other = "CAT00002"
        val s = base().withCategory(ALICE, other, "Fresh").withItem(ALICE, "APP00002", other, "Lettuce")
            .withItem(ALICE, "APP00003", cat, "Beans")
        val moved = done(deleteCategoryMovingItems(s, BOB, cat, other, itemsOf(s, cat)))
        assertEquals(listOf("APP00002", item, "APP00003"), groups(moved).first { it.categoryId == other }.items)
        assertEquals(setOf(other), setOf(groups(moved).first { it.categoryId == other }.categoryId))
        assertEquals(listOf(Group(other, "Fresh", listOf("APP00002", item, "APP00003"))), groups(moved))
    }

    @Test
    fun aDeletedCategoryIsHiddenUnlessALiveItemPointsToIt() {
        val s = base().withCategory(ALICE, "CAT00002", "Empty")
        val deletedEmpty = done(deleteCategoryWithItems(s, BOB, "CAT00002", itemsOf(s, "CAT00002")))
        assertEquals(listOf(cat), visibleCategories(deletedEmpty))
        val deletedWithItem = done(deleteCategoryWithItems(s, BOB, cat, itemsOf(s, cat)))
        assertEquals(listOf("CAT00002"), visibleCategories(deletedWithItem))
        // Alice adds an item to the deleted category meanwhile: it comes back with that item only
        val back = done(addItem(deletedWithItem, ALICE, "APP00009", "CAT00002", "New"))
        assertEquals(listOf("CAT00002"), visibleCategories(back))
        val revived = merge(deletedWithItem, back)
        assertEquals(listOf("CAT00002"), visibleCategories(revived))
    }

    @Test
    fun categoriesInOrderOfPositionThenId() {
        val s = empty().withCategory(ALICE, "CAT00002", "Second").withCategory(ALICE, "CAT00001", "First")
        assertEquals(listOf("CAT00002", "CAT00001"), visibleCategories(s))
        val moved = done(moveCategory(s, BOB, "CAT00001", 0))
        assertEquals(listOf("CAT00001", "CAT00002"), visibleCategories(moved))
    }

    @Test
    fun anItemWhoseCategoryIdIsUnknownIsShownUnderANamelessHeadingAtTheEnd() {
        val orphan = base().items.getValue(item).copy(categoryId = Field(Stamp(9, ALICE), "CAT99999"))
        val s = base().let { it.copy(items = it.items + ("APP00009" to orphan)) }
        val all = groups(s)
        assertEquals(Group(cat, "Pantry", listOf(item)), all[0])
        assertEquals(Group("CAT99999", null, listOf("APP00009")), all[1])
    }

    @Test
    fun moveItemPlacesItAmongItsCategoryAndChangeCategoryGoesToTheEnd() {
        val s = base().withItem(ALICE, "APP00002", cat, "Beans").withItem(ALICE, "APP00003", cat, "Oats")
        val top = done(moveItem(s, BOB, "APP00003", 0))
        assertEquals(listOf("APP00003", item, "APP00002"), itemsOf(top, cat))
        val other = done(addCategory(top, BOB, "CAT00002", "Fresh"))
        val moved = done(changeCategory(other, BOB, item, "CAT00002"))
        assertEquals(listOf(item), itemsOf(moved, "CAT00002"))
        assertEquals(listOf("APP00003", "APP00002"), itemsOf(moved, cat))
    }

    @Test
    fun relaysAreCappedAtEight() {
        var s = empty()
        for (i in 1..8) s = done(addRelay(s, ALICE, "relay$i.example"))
        assertEquals(Outcome.Refused(Refusal.RELAY_LIMIT), addRelay(s, ALICE, "relay9.example"))
        assertSame(s, done(addRelay(s, ALICE, "relay3.example")))   // already there: nothing to add
    }

    @Test
    fun addAddIsAPlainUnionWithNoLimitAndNoDuplicateRule() {
        var m = empty()
        for (i in 1..9) m = done(addAdd(m, ALICE, AddRecord(Lists.key(0x100 + i), "M$i", ALICE, "0".repeat(128), "NVT00001")))
        assertEquals(9, m.adds.size)
        val again = done(addAdd(m, ALICE, AddRecord(Lists.key(0x101), "other name", ALICE, "1".repeat(128), "NVT00001")))
        assertEquals(10, again.adds.size)
    }

    @Test
    fun editsOnTargetsAnotherPhoneDeletedAreRefusedNotThrown() {
        val s = base().withCategory(ALICE, "CAT00002", "Fresh")
        val gone = done(deleteItem(s, BOB, item))                       // Bob deleted the item meanwhile
        assertEquals(Outcome.Refused(Refusal.ITEM_GONE), renameItem(gone, ALICE, item, "x"))
        assertEquals(Outcome.Refused(Refusal.ITEM_GONE), tick(gone, ALICE, item, true, 1))
        assertEquals(Outcome.Refused(Refusal.ITEM_GONE), moveItem(gone, ALICE, item, 0))
        assertEquals(Outcome.Refused(Refusal.ITEM_GONE), changeCategory(gone, ALICE, item, "CAT00002"))
        assertEquals(Stock(0, 0), stock(gone, item))                    // no exception
        assertEquals(emptyList<String>(), itemsOf(gone, cat))
        // Bob deleted the category meanwhile: this phone's page still names it
        val noCat = done(deleteCategoryWithItems(s, BOB, "CAT00002", itemsOf(s, "CAT00002")))
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), addItem(noCat.copy(categories = noCat.categories - "CAT00002"), ALICE, "APP00009", "CAT00002", "x"))
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), renameCategory(s.copy(categories = s.categories - cat), ALICE, cat, "x"))
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), changeCategory(s, ALICE, item, "CAT99999"))
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), deleteCategoryMovingItems(s, ALICE, cat, "CAT99999", itemsOf(s, cat)))
        // the target was deleted by another phone and holds no live item: refused, nothing written
        val targetDeleted = done(deleteCategoryWithItems(s, BOB, "CAT00002", itemsOf(s, "CAT00002")))
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), deleteCategoryMovingItems(targetDeleted, ALICE, cat, "CAT00002", itemsOf(targetDeleted, cat)))
        assertEquals(emptyList<String>(), itemsOf(targetDeleted, "CAT00002"))
    }

    @Test
    fun itemsOfAnUnknownCategoryIsEmptyAndGroupsStillWork() {
        assertEquals(emptyList<String>(), itemsOf(base(), "CAT99999"))
        assertEquals(1, groups(base()).size)
    }

    @Test
    fun invitationsCloseOnce() {
        val s = done(addInvitation(empty(), ALICE, Invitation("NVT00001", "Zz9_-aB0cD1eF2gH3iJ4kA", 1798000000, false, false)))
        val closed = done(closeInvitation(s, ALICE, "NVT00001"))
        assertTrue(closed.invitations.getValue("NVT00001").closed)
        assertSame(closed, done(closeInvitation(closed, BOB, "NVT00001")))
    }

    @Test
    fun aNewMemberKeyIsSomeLengthOfHexOnly() {
        val bad = runCatching { renameList(empty(), "NOT-HEX", "x") }
        assertTrue(bad.isFailure)
    }

    @Test
    fun aNewIdAlreadyInUseIsAProgrammingErrorNotAMerge() {
        val s = base()
        assertTrue(runCatching { addItem(s, ALICE, item, cat, "again") }.isFailure)
        assertNotSame(s, done(renameItem(s, ALICE, item, "again")))
    }

    /** Every Done state of random edits decodes again to the same state: no edit writes what the codec refuses. */
    @Test
    fun everyDoneStateDecodesToTheSameState() {
        for (seed in 1L..30L) {
            val rng = Random(seed)
            val phone = RandomEdits.Phone(RandomEdits.key(rng), tallies = true, inventoryOn = true)
            var s = empty()
            repeat(150) {
                val out = RandomEdits.step(rng, s, phone)
                if (out is Outcome.Done) {
                    s = out.state
                    assertEquals("seed $seed", Decoded.Ok(s), ListCodec.decode(ListCodec.encode(s)))
                }
            }
        }
    }

    /** Values the codec refuses are a programming error of the caller: the edit refuses them with require. */
    @Test
    fun valuesTheCodecRefusesAreRefusedByTheEdit() {
        val s = empty()
        val secret = "Zz9_-aB0cD1eF2gH3iJ4kA"
        assertTrue(runCatching { addRelay(s, ALICE, "Relay.example") }.isFailure)
        assertTrue(runCatching { addInvitation(s, ALICE, Invitation("NVT00001", "Zz9_-aB0cD1eF2gH3iJ4kB", 1, false, false)) }.isFailure)
        assertTrue(runCatching { addInvitation(s, ALICE, Invitation("NVT00001", secret, -1, false, false)) }.isFailure)
        assertTrue(runCatching { addInvitation(s, ALICE, Invitation("nvt00001", secret, 1, false, false)) }.isFailure)
        assertTrue(runCatching { addAdd(s, ALICE, AddRecord(Lists.BOB, "Name", Lists.ALICE, "ab", "NVT00001")) }.isFailure)
        assertTrue(runCatching { addAdd(s, ALICE, AddRecord(Lists.BOB, "Name", Lists.ALICE, "a".repeat(128), "nvt00001")) }.isFailure)
        assertEquals(setOf("relay.example"), done(addRelay(s, ALICE, "relay.example")).relays)
    }

    /** A name with a lone surrogate is refused, not replaced: the approver has signed the name. */
    @Test
    fun addNameWithLoneSurrogateIsRefused() {
        assertTrue(runCatching { addAdd(empty(), ALICE, AddRecord(Lists.BOB, "Pe\uD83Ca", Lists.ALICE, "a".repeat(128), "NVT00001")) }.isFailure)
        val s = done(addAdd(empty(), ALICE, AddRecord(Lists.BOB, "Pe\uD83D\uDE00a", Lists.ALICE, "a".repeat(128), "NVT00001")))
        assertEquals("Pe\uD83D\uDE00a", s.adds.single().name)
    }
}
