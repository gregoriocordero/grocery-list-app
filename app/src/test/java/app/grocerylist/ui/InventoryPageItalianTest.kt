package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Inventory page in Italian: the same texts, in the Italian strings file. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it")
class InventoryPageItalianTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var lists: Lists
    private var file: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        PhoneSettings(context).inventoryOn = true
        runBlocking {
            listId = (lists.create("Lista di prova", listOf("Latticini")) as CreateResult.Created).listId
            val st = lists.store.read(listId)!!
            val category = visibleCategories(st).single()
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, category, "Bevanda d'avena") }
        }
    }

    /** The bottom button is there before the items are read, so wait for the item's own button. */
    private fun waitForItem() = rule.waitUntil(UI_WAIT_MS) {
        rule.onAllNodesWithContentDescription("Togli uno da Bevanda d'avena").fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `the page shows its Italian texts, and an item at 0 says Esaurito`() {
        rule.setContent { AppTheme { InventoryPage(listId, lists, onBack = {}) } }
        waitForItem()
        rule.onNodeWithText("Inventario").assertIsDisplayed()
        rule.onNodeWithText("Esaurito").assertIsDisplayed()
        rule.onNodeWithText("Torna alla lista").assertIsDisplayed()
        rule.onNodeWithContentDescription("Togli uno da Bevanda d'avena").assertIsDisplayed()
        rule.onNodeWithContentDescription("Aggiungi uno a Bevanda d'avena").assertIsDisplayed()
    }

    @Test
    fun `the question at 0 is in Italian`() {
        runBlocking {
            val st = lists.store.read(listId)!!
            val id = st.items.keys.single()
            lists.edit(listId) { s, key -> plus(s, key, id) }
            lists.edit(listId) { s, key -> app.grocerylist.shared.tick(s, key, id, true, 0) }
        }
        rule.setContent { AppTheme { InventoryPage(listId, lists, onBack = {}) } }
        waitForItem()
        rule.onNodeWithContentDescription("Togli uno da Bevanda d'avena").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Rimettilo nella lista?").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Rimettilo nella lista?").assertIsDisplayed()
        rule.onNodeWithText("Sì").assertIsDisplayed()
        rule.onNodeWithText("No").assertIsDisplayed()
    }
}
