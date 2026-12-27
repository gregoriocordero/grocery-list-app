package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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

/** The text of a list without items depends on whether it has categories. */
@RunWith(RobolectricTestRunner::class)
class ListPageEmptyTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var keys: ByteArray? = null

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        settings = PhoneSettings(context)
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun show(categories: List<String>) {
        val id = runBlocking { (lists.create("Zorblax", categories) as CreateResult.Created).listId }
        rule.setContent { AppTheme { ListPage(id, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithText("Add category").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun `a new list with categories and no items says no items yet`() {
        show(listOf("Wibble", "Frob"))
        rule.onNodeWithText("No items yet. Tap Add item.").assertIsDisplayed()
    }

    @Test
    fun `a list without categories keeps its own text`() {
        show(emptyList())
        rule.onNodeWithText("This list is empty. Tap Add category, then Add item.").assertIsDisplayed()
    }

    @Test
    fun `switching To buy and All keeps the empty list at its top`() {
        show((1..30).map { "Zone %02d".format(it) })
        rule.onNodeWithText("All").performClick()
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Zone 30"))
        rule.waitForIdle()
        rule.onNodeWithText("To buy").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("No items yet. Tap Add item.").assertIsDisplayed()
        rule.onNodeWithText("All").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Zone 01").assertIsDisplayed()
    }
}
