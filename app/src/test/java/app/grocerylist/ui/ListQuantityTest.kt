package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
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
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.tour.TourPart
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** List page, inventory on: every row shows "buy/stock" and the two numbers are said in words. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class ListQuantityTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val opened = mutableListOf<Page>()

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    private fun read(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun idOf(name: String): String = read().items.entries.first { it.value.name.value == name }.key

    /** An item in Dairy, to buy, with [buy] as its buy number (null for none) and [stockValue] in stock. */
    private fun seedItem(name: String, buy: Long?, stockValue: Long) = runBlocking {
        val st = read()
        val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        lists.edit(listId) { s, key -> addItem(s, key, id, visibleCategories(s).single(), name) }
        if (buy != null) lists.edit(listId) { s, key -> setBuyQty(s, key, id, buy) }
        lists.edit(listId) { s, key -> typeStock(s, key, id, stockValue) }
    }

    private fun showPage() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    /** The spoken label of a row. The raw "3/1" text is replaced for the screen reader, so the label is found unmerged. */
    private fun spoken(label: String) = rule.onNode(hasContentDescription(label), useUnmergedTree = true)

    private fun awaitSpoken(label: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription(label), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `each row says buy over stock, and a row without a buy number says no buy number`() {
        seedItem("Milk", buy = 3, stockValue = 1)
        seedItem("Cheese", buy = null, stockValue = 1)
        seedItem("Bread", buy = 3, stockValue = 0)
        showPage()
        awaitSpoken("3 to buy, 1 in stock")
        spoken("No buy number, 1 in stock").assertIsDisplayed()
        spoken("3 to buy, 0 in stock").assertIsDisplayed()
        rule.onAllNodes(hasText("3/1"), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a tap on the number opens the item editor, as a tap on the row does`() {
        seedItem("Milk", buy = 3, stockValue = 1)
        showPage()
        awaitSpoken("3 to buy, 1 in stock")
        spoken("3 to buy, 1 in stock").performClick()
        rule.waitUntil(UI_WAIT_MS) { opened.isNotEmpty() }
        assertEquals(listOf(Page.ItemEditor(listId, idOf("Milk"))), opened)
    }

    @Test
    fun `after a tick the row shows the new stock on the same page`() {
        seedItem("Milk", buy = 3, stockValue = 0)
        showPage()
        awaitSpoken("3 to buy, 0 in stock")
        rule.onNodeWithContentDescription("Bought: Milk").performTouchInput { longClick() }
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { stock(read(), idOf("Milk")).total == 3L }
        awaitSpoken("3 to buy, 3 in stock")
        assertEquals(3L, stock(read(), idOf("Milk")).total)
    }

    @Test
    fun `the tour shows the buy and stock stop and not the buy number stop`() {
        seedItem("Milk", buy = 3, stockValue = 1)
        showPage()
        awaitSpoken("3 to buy, 1 in stock")
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() }
        var steps = 0
        while (rule.onAllNodesWithText("Buy and stock").fetchSemanticsNodes().isEmpty()) {
            check(steps++ < 20) { "no quantity stop" }
            rule.onNodeWithText("Next").performClick()
            rule.waitForIdle()
        }
        rule.onNodeWithText("The first number is how many to buy, the second how many you have in stock. A dash means no buy number is set.").assertIsDisplayed()
        rule.onAllNodesWithText("Buy number").assertCountEquals(0)
    }

    @Test
    fun `the buy and stock tour stop marks the first row, even when the first item has no buy number`() {
        seedItem("Cheese", buy = null, stockValue = 1)
        seedItem("Milk", buy = 3, stockValue = 1)
        showPage()
        awaitSpoken("No buy number, 1 in stock")
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() }
        var steps = 0
        while (rule.onAllNodesWithText("Buy and stock").fetchSemanticsNodes().isEmpty()) {
            check(steps++ < 20) { "no quantity stop" }
            rule.onNodeWithText("Next").performClick()
            rule.waitForIdle()
        }
        val cheese = spoken("No buy number, 1 in stock").fetchSemanticsNode().boundsInWindow
        val milk = spoken("3 to buy, 1 in stock").fetchSemanticsNode().boundsInWindow
        assertTrue(milk.top > cheese.top + 1f)
        assertEquals(cheese.top, rule.onNodeWithTag("tour-spotlight").fetchSemanticsNode().config[TourPart].top, 1f)
    }
}
