package app.grocerylist.ui

import app.grocerylist.shared.Field
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Tally
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.stock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListLinesTest {
    private val stamp = Stamp(1, "a".repeat(64))

    private fun item(name: String, category: String, toBuy: Boolean) = ItemRecord(
        name = Field(stamp, name), unit = Field(stamp, null), toBuy = Field(stamp, toBuy), buyQty = Field(stamp, null),
        categoryId = Field(stamp, category), position = Field(stamp, "V"), tallies = emptyMap(), count = null,
    )

    private fun category(name: String, position: String) =
        CategoryRecord(Field(stamp, name), Field(stamp, position), Field(stamp, false))

    /** Dairy (milk to buy), Bakery (bread ticked), Empty (no items), plus an item whose category is unknown. */
    private fun state() = ListState(
        id = "L", hi = 9, name = Field(stamp, "Weekend"), creatorName = Field(stamp, null),
        categories = mapOf(
            "c1" to category("Dairy", "A"),
            "c2" to category("Bakery", "B"),
            "c3" to category("Empty", "C"),
        ),
        items = mapOf(
            "i1" to item("Milk", "c1", toBuy = true),
            "i2" to item("Bread", "c2", toBuy = false),
            "i3" to item("Mystery", "gone", toBuy = true),
        ),
        deletedItems = emptySet(), adds = emptySet(), invitations = emptyMap(), relays = emptySet(),
    )

    private fun headings(lines: List<ListLine>) = lines.filterIsInstance<HeadingLine>().map { it.name }

    @Test
    fun `to buy hides a category without a visible item and keeps the unknown group`() {
        val lines = buildLines(state(), toBuyOnly = true, kept = emptySet(), preview = null)
        assertEquals(listOf("Dairy", null), headings(lines))
        assertEquals(listOf("Milk", "Mystery"), lines.filterIsInstance<ItemLine>().map { it.name })
    }

    @Test
    fun `all shows every category, even an empty one`() {
        val lines = buildLines(state(), toBuyOnly = false, kept = emptySet(), preview = null)
        assertEquals(listOf("Dairy", "Bakery", "Empty", null), headings(lines))
    }

    @Test
    fun `a ticked item stays in place under to buy while it is kept`() {
        val lines = buildLines(state(), toBuyOnly = true, kept = setOf("i2"), preview = null)
        val bread = lines.filterIsInstance<ItemLine>().single { it.name == "Bread" }
        assertEquals(true, bread.ticked)
        assertEquals(listOf("Dairy", "Bakery", null), headings(lines))
    }

    @Test
    fun `an unknown category has no name, so no editor opens for it`() {
        val lines = buildLines(state(), toBuyOnly = true, kept = emptySet(), preview = null)
        assertNull(lines.filterIsInstance<HeadingLine>().last().name)
    }

    @Test
    fun `a category preview moves only the known blocks and keeps the unknown group last`() {
        val lines = buildLines(state(), toBuyOnly = false, kept = emptySet(), preview = DragPreview(true, "c1", null, 2))
        assertEquals(listOf("Bakery", "Empty", "Dairy", null), headings(lines))
    }

    @Test
    fun `an item preview places the dragged item among the other shown items`() {
        val s = state()
        val extra = s.copy(items = s.items + ("i4" to item("Cheese", "c1", toBuy = true)))
        val lines = buildLines(extra, toBuyOnly = true, kept = emptySet(), preview = DragPreview(false, "i4", "c1", 0))
        assertEquals(listOf("Cheese", "Milk"), lines.filterIsInstance<ItemLine>().filter { it.categoryId == "c1" }.map { it.name })
    }

    @Test
    fun `insertion point counts the rows above the block centre`() {
        val layout = mapOf("i:a" to (0f to 10f), "i:b" to (10f to 10f), "i:c" to (20f to 10f))
        assertEquals(0, insertionPoint(listOf("i:a", "i:b", "i:c"), layout, centre = 5f, mid = 15f))
        assertEquals(2, insertionPoint(listOf("i:a", "i:b", "i:c"), layout, centre = 16f, mid = 15f))
        assertEquals(3, insertionPoint(listOf("i:a", "i:b", "i:c"), layout, centre = 40f, mid = 15f))
    }

    @Test
    fun `place index maps a place among the shown rows to a place among all rows`() {
        val all = listOf("a", "b", "c")
        val shown = listOf("a", "c")
        assertEquals(2, placeIndex(all, shown, 1))
        assertEquals(3, placeIndex(all, shown, 2))
        assertEquals(0, placeIndex(all, shown, 0))
        assertEquals(3, placeIndex(all, emptyList(), 0))
    }

    @Test
    fun `a line carries the shown stock from tallies and count, and never below 0`() {
        val st = state()
        val s = st.copy(items = st.items + mapOf(
            "i1" to item("Milk", "c1", toBuy = true).copy(tallies = mapOf("k" to Tally(3, 1)), count = CountRecord(stamp, 5, emptyMap())),
            "i2" to item("Bread", "c2", toBuy = false).copy(tallies = mapOf("k" to Tally(0, 4))),
        ))
        val lines = buildLines(s, toBuyOnly = false, kept = emptySet(), preview = null).filterIsInstance<ItemLine>()
        assertEquals(7L, lines.single { it.id == "i1" }.stock)
        assertEquals(0L, lines.single { it.id == "i2" }.stock)
        assertEquals(stock(s, "i2").shown, lines.single { it.id == "i2" }.stock)
    }

    @Test
    fun `the quantity text is the buy number over the stock, a dash when there is no buy number`() {
        assertEquals("3/1", quantityText(3L, 1L))
        assertEquals("\u2013/1", quantityText(null, 1L))
        assertEquals("3/0", quantityText(3L, 0L))
        assertEquals("\u2013/0", quantityText(null, 0L))
    }
}
