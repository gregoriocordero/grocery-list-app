package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The ways to the Inventory page exist only with inventory on (spec 4); with it off, the page shows the list. */
@RunWith(RobolectricTestRunner::class)
class InventoryRouteTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val opened = mutableListOf<Page>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = true
        runBlocking { listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() {
        settings.inventoryOn = true
    }

    private fun awaitShown(text: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `the List page has an Inventory button when inventory is on, and it opens the page`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        awaitShown("Add item")
        rule.onNodeWithContentDescription("Inventory").performClick()
        assertEquals(listOf<Page>(Page.Inventory(listId)), opened)
    }

    @Test
    fun `the List page has no Inventory button when inventory is off`() {
        settings.inventoryOn = false
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        awaitShown("Add item")
        rule.onAllNodesWithContentDescription("Inventory").assertCountEquals(0)
    }

    @Test
    fun `the route shows the Inventory page with inventory on`() {
        rule.setContent { AppTheme { InventoryRoute(listId, lists, settings, inventoryOn = true, onBack = {}, onNavigate = {}) } }
        awaitShown("Back to the list")
        rule.onNodeWithText("Back to the list").assertIsDisplayed()
    }

    @Test
    fun `the route shows the List page with inventory off`() {
        settings.inventoryOn = false
        rule.setContent { AppTheme { InventoryRoute(listId, lists, settings, inventoryOn = false, onBack = {}, onNavigate = {}) } }
        awaitShown("Add item")
        rule.onAllNodesWithText("Back to the list").assertCountEquals(0)
    }

    @Test
    fun `turning inventory off while the page is open shows the list`() {
        val tick = mutableStateOf(0)
        rule.setContent {
            tick.value
            AppTheme { InventoryRoute(listId, lists, settings, inventoryOn = settings.inventoryOn, onBack = {}, onNavigate = {}) }
        }
        awaitShown("Back to the list")
        settings.inventoryOn = false
        tick.value++
        awaitShown("Add item")
        rule.onAllNodesWithText("Back to the list").assertCountEquals(0)
    }
}
