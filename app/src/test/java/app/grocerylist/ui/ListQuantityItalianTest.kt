package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The spoken label of a List page row in Italian, inventory on. Invented names only. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it")
class ListQuantityItalianTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
        runBlocking {
            val st = lists.store.read(listId)!!
            val milk = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, milk, visibleCategories(s).single(), "Milk") }
            lists.edit(listId) { s, key -> setBuyQty(s, key, milk, 3L) }
            lists.edit(listId) { s, key -> typeStock(s, key, milk, 1L) }
            val cheese = Ids.next(st.categories.keys + st.items.keys + st.deletedItems + milk)
            lists.edit(listId) { s, key -> addItem(s, key, cheese, visibleCategories(s).single(), "Cheese") }
            lists.edit(listId) { s, key -> typeStock(s, key, cheese, 1L) }
        }
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    @Test
    fun `the row is read in Italian with the buy number and the stock`() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Aggiungi elemento").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription("3 da comprare, 1 in scorta"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasContentDescription("Nessun numero da comprare, 1 in scorta"), useUnmergedTree = true).assertIsDisplayed()
    }
}
