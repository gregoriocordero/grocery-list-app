package app.grocerylist.shared

import app.grocerylist.shared.Lists.ALICE
import app.grocerylist.shared.Lists.BOB
import app.grocerylist.shared.Lists.CAROL
import app.grocerylist.shared.Lists.done
import app.grocerylist.shared.Lists.empty
import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import app.grocerylist.shared.Lists.withStock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rule by rule of spec B5 and A4, on small hand-made states. */
class MergeRulesTest {
    private val cat = "CAT00001"
    private val item = "APP00001"
    private val base = empty().withCategory(ALICE, cat, "Pantry").withItem(ALICE, item, cat, "Rice")

    @Test
    fun equalStampsTheLargerSerialisedRecordWins_nineBeatsTen() {
        val a = base.copy(name = Field(Stamp(50, ALICE), "9"))
        val b = base.copy(name = Field(Stamp(50, ALICE), "10"))
        assertEquals("9", merge(a, b).name.value)
        assertEquals("9", merge(b, a).name.value)
    }

    @Test
    fun newerCounterWinsWhateverTheKey() {
        val a = base.copy(name = Field(Stamp(50, CAROL), "old"))
        val b = base.copy(name = Field(Stamp(51, ALICE), "new"))
        assertEquals("new", merge(a, b).name.value)
    }

    @Test
    fun deletionMarkFromTheOtherSideDropsALiveRecord() {
        val marked = base.copy(deletedItems = setOf(item), items = emptyMap())
        val live = base.copy(items = base.items.mapValues { it.value.copy(name = Field(Stamp(99, BOB), "Renamed")) })
        assertTrue(item !in merge(live, marked).items)
        assertTrue(item in merge(marked, live).deletedItems)
    }

    @Test
    fun categoryKeepsItsNameAndDeletedFlagWhenRevived() {
        val deleted = base.copy(categories = base.categories.mapValues {
            it.value.copy(deleted = Field(Stamp(40, BOB), true))
        })
        val merged = merge(deleted, base)
        assertEquals("Pantry", merged.categories.getValue(cat).name.value)
        assertTrue(merged.categories.getValue(cat).deleted.value)
    }

    @Test
    fun invitationsClosedWinsAndTheLargerFormOtherwise() {
        val open = Invitation("INV00001", "Zz9_-aB0cD1eF2gH3iJ4kA", 1798000000, false, false)
        val closed = open.copy(closed = true)
        val other = open.copy(secret = "Zz9_-aB0cD1eF2gH3iJ4kB")
        val a = base.copy(invitations = mapOf("INV00001" to open))
        val b = base.copy(invitations = mapOf("INV00001" to closed))
        assertTrue(merge(a, b).invitations.getValue("INV00001").closed)
        assertTrue(merge(b, a).invitations.getValue("INV00001").closed)
        val c = base.copy(invitations = mapOf("INV00001" to other))
        val one = merge(a, c).invitations.getValue("INV00001")
        assertEquals(one, merge(c, a).invitations.getValue("INV00001"))
        assertEquals(other.secret, one.secret)          // "...kB" is the larger text
        assertTrue(!one.closed)
        val all = merge(merge(a, b), c).invitations.getValue("INV00001")
        assertTrue(all.closed && all.secret == other.secret)
    }

    @Test
    fun tallyAndCountRecordsTakeMaximaPerMember() {
        val a = base.withStock(BOB, item, 3)
        val b = base.withStock(CAROL, item, 2)
        val m = merge(a, b).items.getValue(item)
        assertEquals(Tally(3, 0), m.tallies[BOB])
        assertEquals(Tally(2, 0), m.tallies[CAROL])
    }

    @Test
    fun hiIsTheLargestCounterOfEitherStateEvenOfADeletedRecord() {
        val a = base.copy(hi = 5)
        val b = base.copy(hi = 3, deletedItems = setOf(item), items = emptyMap()).let {
            it.copy(name = Field(Stamp(12, BOB), "x"))
        }
        assertEquals(12L, merge(a, b).hi)
        val deletedItemCounter = base.items.getValue(item).name.stamp.counter
        assertTrue(merge(a, base.copy(deletedItems = setOf(item), items = emptyMap())).hi >= deletedItemCounter)
    }

    @Test
    fun addsRelaysAndDeletionMarksAreUnions() {
        val add1 = AddRecord(Lists.key(0x11), "Ana", ALICE, "0".repeat(128), "INV00001")
        val add2 = AddRecord(Lists.key(0x12), "Bea", ALICE, "1".repeat(128), "INV00001")
        val a = base.copy(adds = setOf(add1), relays = setOf("relay.one.example"), deletedItems = setOf("APP00007"))
        val b = base.copy(adds = setOf(add2), relays = setOf("relay.two.example"), deletedItems = setOf("APP00008"))
        val m = merge(a, b)
        assertEquals(setOf(add1, add2), m.adds)
        assertEquals(setOf("relay.one.example", "relay.two.example"), m.relays)
        assertEquals(setOf("APP00007", "APP00008"), m.deletedItems)
    }

    @Test
    fun mergeNeverChangesAnIdOrDropsALiveItemWithoutAMark() {
        val other = base.withItem(BOB, "APP00002", cat, "Beans")
        assertEquals(setOf(item, "APP00002"), merge(base, other).items.keys)
    }
}
