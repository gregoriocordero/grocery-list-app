package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The List page: ticks made just before Back are saved (the writes run in the app's scope, not the page's). */
@RunWith(RobolectricTestRunner::class)
class ListPageLeaveTest {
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
            for (name in listOf("Milk", "Tea", "Cheese")) {
                val st = lists.store.read(listId)!!
                val category = visibleCategories(st).single()
                val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
                lists.edit(listId) { s, key -> addItem(s, key, id, category, name) }
            }
        }
    }

    @Test
    fun `ticks made just before Back are all saved`() {
        val showing = mutableStateOf(true)
        rule.setContent {
            if (showing.value) AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Bought: Milk").performClick()
        rule.onNodeWithContentDescription("Bought: Tea").performClick()
        rule.onNodeWithContentDescription("Bought: Cheese").performClick()
        showing.value = false
        rule.waitDb {
            val s = runBlocking { lists.store.read(listId)!! }
            s.items.values.none { it.toBuy.value }
        }
    }
}
