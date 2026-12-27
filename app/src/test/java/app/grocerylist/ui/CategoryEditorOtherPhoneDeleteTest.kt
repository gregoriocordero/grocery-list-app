package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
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
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Category editor's Delete when another phone changes the category while the Delete dialog is open. */
@RunWith(RobolectricTestRunner::class)
class CategoryEditorOtherPhoneDeleteTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backs = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun newList(vararg categories: String): String = runBlocking {
        (lists.create("Weekend", categories.toList()) as CreateResult.Created).listId
    }

    private fun read(listId: String): ListState = runBlocking { lists.store.read(listId)!! }

    private fun categoryNamed(s: ListState, name: String): String = s.categories.entries.single { it.value.name.value == name }.key

    private fun addItemNamed(listId: String, categoryId: String, name: String) = runBlocking {
        val s = read(listId)
        val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
        lists.edit(listId) { st, key -> addItem(st, key, id, categoryId, name) }
    }

    private fun show(listId: String, categoryId: String) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { CategoryEditorPage(listId, categoryId, lists, settings, onBack = { backs++ }) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun tapDialog(text: String) {
        rule.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `Delete the items too keeps an item another phone added meanwhile`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        addItemNamed(listId, dairy, "Milk")
        show(listId, dairy)
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete Dairy? It contains 1 item.").assertIsDisplayed()
        // Another phone adds Cheese while the dialog is open.
        addItemNamed(listId, dairy, "Cheese")
        rule.waitForIdle()
        tapDialog("Delete the items too")
        rule.waitUntil(UI_WAIT_MS) { backs == 1 }
        val s = read(listId)
        val names = visibleCategories(s).map { s.categories.getValue(it).name.value }
        assertTrue("Dairy must come back with Cheese", names.contains("Dairy"))
        assertEquals(listOf("Cheese"), itemsOf(s, dairy).map { s.items.getValue(it).name.value })
    }

    @Test
    fun `an empty category that another phone filled meanwhile keeps the new item`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        show(listId, dairy)
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("The category is empty. Nothing else is removed.").assertIsDisplayed()
        addItemNamed(listId, dairy, "Cheese")
        rule.waitForIdle()
        tapDialog("Delete")
        rule.waitUntil(UI_WAIT_MS) { backs == 1 }
        val s = read(listId)
        assertEquals(listOf("Cheese"), itemsOf(s, dairy).map { s.items.getValue(it).name.value })
    }
}
