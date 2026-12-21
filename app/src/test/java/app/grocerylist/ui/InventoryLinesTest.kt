package app.grocerylist.ui

import app.grocerylist.shared.Field
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.Tally
import app.grocerylist.shared.CountRecord
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rows of the Inventory page: order, empty categories left out, stock shown as the shown value (never below 0). */
class InventoryLinesTest {
    private val me = "a".repeat(64)
    private fun stamp() = Stamp(1, me)

    private fun state(): ListState = ListState(
        id = "list", hi = 1,
        name = Field(stamp(), "Shop"), creatorName = Field(stamp(), null),
        categories = mapOf(
            "c1" to CategoryRecord(Field(stamp(), "Dairy"), Field(stamp(), "a"), Field(stamp(), false)),
            "c2" to CategoryRecord(Field(stamp(), "Bakery"), Field(stamp(), "b"), Field(stamp(), false)),
        ),
        items = mapOf(
            "i1" to item("Milk", "c1", "m", tallies = mapOf(me to Tally(0, 3))),
            "i2" to item("Cheese", "c1", "n", tallies = emptyMap()),
        ),
        deletedItems = emptySet(), adds = emptySet(), invitations = emptyMap(), relays = emptySet(),
    )

    private fun item(name: String, category: String, position: String, tallies: Map<String, Tally>) = ItemRecord(
        name = Field(stamp(), name), unit = Field(stamp(), null), toBuy = Field(stamp(), true), buyQty = Field(stamp(), null),
        categoryId = Field(stamp(), category), position = Field(stamp(), position), tallies = tallies, count = null,
    )

    @Test
    fun `rows are the headings with items, and a category without items is left out`() {
        val lines = stockLines(state()).map { if (it is StockHeading) "H:${it.name}" else (it as StockItem).name }
        assertEquals(listOf("H:Dairy", "Milk", "Cheese"), lines)
    }

    @Test
    fun `a stock below 0 shows as 0`() {
        val s = state().copy(items = state().items + ("i2" to item("Cheese", "c1", "n", tallies = mapOf(me to Tally(0, 2)))))
        val cheese = stockLines(s).filterIsInstance<StockItem>().single { it.name == "Cheese" }
        assertEquals(0L, cheese.shown)
        val milk = stockLines(s).filterIsInstance<StockItem>().single { it.name == "Milk" }
        assertEquals(0L, milk.shown)
    }

    @Test
    fun `the count record is the value the page shows`() {
        val counted = item("Milk", "c1", "m", tallies = emptyMap()).copy(count = CountRecord(stamp(), 7, emptyMap()))
        val s = state().copy(items = state().items + ("i1" to counted))
        assertEquals(7L, stockLines(s).filterIsInstance<StockItem>().single { it.name == "Milk" }.shown)
    }
}
