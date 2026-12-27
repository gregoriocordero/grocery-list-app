package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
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
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** List page, inventory on: the buy number of a tick is added once to the stock. */
@RunWith(RobolectricTestRunner::class)
class ListPageBoughtCountTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private lateinit var listId: String

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun read(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun seedMilkWithBuyNumber(buy: Long) = runBlocking {
        listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
        val s = read()
        val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
        lists.edit(listId) { st, key -> addItem(st, key, id, visibleCategories(st).single(), "Milk") }
        lists.edit(listId) { st, key -> setBuyQty(st, key, id, buy) }
    }

    private fun showPage() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Add item")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun `a long press with the buy number 3 saved as is adds 3 to stock, once`() {
        seedMilkWithBuyNumber(3L)
        showPage()
        // The list loads after the page shows its buttons: wait for the row.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription("Bought: Milk")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Bought: Milk").performTouchInput { longClick() }
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        assertEquals("3", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { stock(read(), read().items.keys.single()).total == 3L }
        val id = read().items.keys.single()
        assertEquals(3L, stock(read(), id).total)
    }
}
