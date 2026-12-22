package app.grocerylist.data

import app.grocerylist.shared.ListState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class SearchTest {
    private fun list(id: String, name: String, vararg items: Pair<String, Boolean>): ListState = importedState(
        id, "a".repeat(64),
        ListData(name, listOf(CategoryData("Dairy", items.map { (n, buy) -> ItemData(n, null, buy, null, 0) }))),
        Random(1),
    )

    @Test
    fun `any part of the name matches, ignoring case and accents, ticked items too`() {
        val s = list("l1", "Home", "Purè di patate" to false, "Milk" to true)
        assertEquals(listOf("Purè di patate"), searchItems(listOf(s), " URE DI ").map { it.name })
        assertEquals(listOf("Milk"), searchItems(listOf(s), "ìl").map { it.name })
    }

    @Test
    fun `a blank query finds nothing and a category name does not match`() {
        val s = list("l1", "Home", "Milk" to true)
        assertEquals(emptyList<SearchHit>(), searchItems(listOf(s), "  "))
        assertEquals(emptyList<SearchHit>(), searchItems(listOf(s), "dairy"))
    }

    @Test
    fun `hits of several lists come in list name order with their list and category`() {
        val hits = searchItems(listOf(list("l2", "work", "Tea" to true), list("l1", "Home", "Tea" to false)), "tea")
        assertEquals(listOf("Home", "work"), hits.map { it.listName })
        assertEquals(listOf("Dairy", "Dairy"), hits.map { it.category })
        assertEquals(listOf(false, true), hits.map { it.toBuy })
    }
}
