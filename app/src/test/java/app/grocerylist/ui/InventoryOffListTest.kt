package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** With inventory off: a tick only changes "to buy", the buy number still shows, and the stock is kept. */
@RunWith(RobolectricTestRunner::class)
class InventoryOffListTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            val st = lists.store.read(listId)!!
            val category = visibleCategories(st).single()
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, category, "Oat drink") }
            lists.edit(listId) { s, key -> setBuyQty(s, key, id, 2L) }
            lists.edit(listId) { s, key -> plus(s, key, id) }
        }
    }

    private fun milk(): String = runBlocking { lists.store.read(listId)!!.items.keys.single() }

    @Test
    fun `with inventory off a tick asks no quantity, only moves the item off the list, and keeps the stock`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Bought: Oat drink").performClick()
        rule.onAllNodesWithText("How many did you buy?").assertCountEquals(0)
        rule.waitDb { !runBlocking { lists.store.read(listId)!! }.items.getValue(milk()).toBuy.value }
        val s = runBlocking { lists.store.read(listId)!! }
        assertFalse(s.items.getValue(milk()).toBuy.value)
        assertEquals(1L, stock(s, milk()).total)
    }

    @Test
    fun `with inventory off the buy number still shows on the List page`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Buy 2").assertIsDisplayed()
    }

    @Test
    fun `with inventory off the List page shows no stock`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("/", substring = true), useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodes(hasContentDescription("in stock", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `with inventory off the tour has the buy number stop and no quantity stop`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() }
        var steps = 0
        while (rule.onAllNodesWithText("Buy number").fetchSemanticsNodes().isEmpty()) {
            check(steps++ < 20) { "no buy number stop" }
            rule.onNodeWithText("Next").performClick()
            rule.waitForIdle()
        }
        rule.onNodeWithText("The number after an item is how many to buy.").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Buy and stock").assertCountEquals(0)
    }
}
