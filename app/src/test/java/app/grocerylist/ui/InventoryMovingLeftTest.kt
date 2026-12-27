package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.LocalState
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

/** The Inventory page of main on a list that is moving or was left is read-only and says why. */
@RunWith(RobolectricTestRunner::class)
class InventoryMovingLeftTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var lists: Lists
    private var file: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            val st = lists.store.read(listId)!!
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, visibleCategories(st).first(), "Oat drink") }
        }
    }

    private fun check(state: LocalState, text: String) {
        runBlocking { lists.store.changeLocal(listId) { it.copy(state = state) } }
        rule.setContent { AppTheme { InventoryPage(listId, lists, onBack = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
        rule.onNodeWithContentDescription("Add one to Oat drink").assertIsNotEnabled()
    }

    @Test
    fun `a list that is moving is read-only on the Inventory page`() =
        check(LocalState.MOVING, "This list is moving to a new phone, so it cannot be changed here.")

    @Test
    fun `a list that was left is read-only on the Inventory page`() =
        check(LocalState.LEFT, "You left this list. This is a read-only copy.")
}
