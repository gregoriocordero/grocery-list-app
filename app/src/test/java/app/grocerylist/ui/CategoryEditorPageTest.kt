package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addItem
import app.grocerylist.shared.deleteCategoryWithItems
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

@RunWith(RobolectricTestRunner::class)
class CategoryEditorPageTest {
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

    /** Adds [count] items to the category [categoryId]. */
    private fun seedItems(listId: String, categoryId: String, count: Int) = runBlocking {
        repeat(count) { n ->
            val s = read(listId)
            val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
            lists.edit(listId) { st, key -> addItem(st, key, id, categoryId, "Item ${n + 1}") }
        }
    }

    private fun show(listId: String, categoryId: String?, fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { CategoryEditorPage(listId, categoryId, lists, settings, onBack = { backs++ }) }
            }
        }
        awaitReady()
    }

    /**
     * The page has read its list and what may be done with it: the Name field is on screen. Both reads happen on a
     * background thread, and until the second one ends the page shows "Name" as a read-only row.
     */
    private fun awaitReady() {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasSetTextAction() and hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun awaitText(text: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
    }

    private fun awaitBacks(n: Int) {
        rule.waitUntil(UI_WAIT_MS) { backs >= n }
        rule.waitForIdle()
    }

    private fun typeName(text: String) {
        rule.onAllNodes(hasSetTextAction())[0].performTextClearance()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput(text)
        rule.waitForIdle()
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    /** Taps a button of the open dialog: dialogs come last, so the page's own button with the same text is not the one. */
    private fun tapDialog(text: String) {
        rule.onAllNodes(hasText(text) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `a new category goes at the end and keeps the name as typed`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeName(" Plimbo ")
        tap("Save")
        awaitBacks(1)
        val s = read(listId)
        assertEquals(" Plimbo ", visibleCategories(s).last().let { s.categories.getValue(it).name.value })
        assertEquals(1, backs)
    }

    @Test
    fun `an empty name is refused`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeName("  ")
        tap("Save")
        rule.onNodeWithText("Enter a name.").assertIsDisplayed()
        assertEquals(1, visibleCategories(read(listId)).size)
    }

    @Test
    fun `leaving without changes goes back at once`() {
        val listId = newList("Dairy")
        val id = categoryNamed(read(listId), "Dairy")
        show(listId, id)
        rule.onNodeWithContentDescription("Back").performClick()
        awaitBacks(1)
    }

    @Test
    fun `leaving with unsaved changes asks, and Discard leaves the page`() {
        val listId = newList("Dairy")
        val id = categoryNamed(read(listId), "Dairy")
        show(listId, id)
        typeName("Plimbo")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        awaitText("Discard changes?")
        assertEquals(0, backs)
        rule.onAllNodes(hasText("Discard")).onLast().performClick()
        awaitBacks(1)
    }

    @Test
    fun `an empty category is deleted after one confirmation only`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        show(listId, dairy)
        tap("Delete")
        rule.onNodeWithText("The category is empty. Nothing else is removed.").assertIsDisplayed()
        tapDialog("Delete")
        awaitBacks(1)
        assertEquals(listOf("Bakery"), visibleCategories(read(listId)).map { read(listId).categories.getValue(it).name.value })
    }

    @Test
    fun `a category with items offers move, delete the items too, and cancel`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        seedItems(listId, dairy, 2)
        show(listId, dairy)
        tap("Delete")
        rule.onNodeWithText("Delete Dairy? It contains 2 items.").assertIsDisplayed()
        rule.onNodeWithText("Move the items").assertIsDisplayed()
        rule.onNodeWithText("Delete the items too").assertIsDisplayed()
        tapDialog("Cancel")
        assertEquals(2, itemsOf(read(listId), dairy).size)
    }

    @Test
    fun `move the items puts them in the chosen category and removes the old one`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        val bakery = categoryNamed(read(listId), "Bakery")
        seedItems(listId, dairy, 2)
        show(listId, dairy)
        tap("Delete")
        tapDialog("Move the items")
        tapDialog("Bakery")
        awaitBacks(1)
        val s = read(listId)
        assertEquals(2, itemsOf(s, bakery).size)
        assertTrue(dairy !in visibleCategories(s))
        awaitBacks(1)
    }

    @Test
    fun `move the items is not offered when this is the only category`() {
        val listId = newList("Dairy")
        val dairy = categoryNamed(read(listId), "Dairy")
        seedItems(listId, dairy, 1)
        show(listId, dairy)
        tap("Delete")
        rule.onAllNodes(hasText("Move the items")).assertCountEquals(0)
        rule.onNodeWithText("Delete the items too").assertIsDisplayed()
    }

    @Test
    fun `delete the items too removes the items and the category`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        seedItems(listId, dairy, 2)
        show(listId, dairy)
        tap("Delete")
        tapDialog("Delete the items too")
        awaitBacks(1)
        val s = read(listId)
        assertTrue(s.items.isEmpty())
        assertTrue(dairy !in visibleCategories(s))
    }

    @Test
    fun `a target deleted meanwhile is refused on tap with its reason, and the choice comes back`() {
        val listId = newList("Dairy", "Bakery", "Fresh")
        val dairy = categoryNamed(read(listId), "Dairy")
        val bakery = categoryNamed(read(listId), "Bakery")
        seedItems(listId, dairy, 1)
        show(listId, dairy)
        tap("Delete")
        tapDialog("Move the items")
        // Another phone deletes Bakery while the picker is open.
        runBlocking { lists.edit(listId) { s, key -> deleteCategoryWithItems(s, key, bakery, itemsOf(s, bakery)) } }
        rule.waitForIdle()
        tapDialog("Bakery")
        awaitText("This category is no longer on this list.")
        tapDialog("OK")
        rule.onNodeWithText("Move the items to").assertIsDisplayed()
        rule.onAllNodes(hasText("Bakery")).assertCountEquals(0)
        assertEquals(0, backs)
    }

    @Test
    fun `a category deleted meanwhile while the page is open says so and goes back`() {
        val listId = newList("Dairy", "Bakery")
        val dairy = categoryNamed(read(listId), "Dairy")
        show(listId, dairy)
        runBlocking { lists.edit(listId) { s, key -> deleteCategoryWithItems(s, key, dairy, itemsOf(s, dairy)) } }
        rule.waitForIdle()
        awaitText("This category is no longer on this list.")
        tapDialog("OK")
        awaitBacks(1)
    }

    @Test
    fun `a rename of a category deleted meanwhile is refused and nothing is written`() {
        val listId = newList("Dairy")
        val dairy = categoryNamed(read(listId), "Dairy")
        runBlocking { lists.edit(listId) { s, key -> deleteCategoryWithItems(s, key, dairy, itemsOf(s, dairy)) } }
        val me = runBlocking { lists.store.local(listId)!!.ownMemberPub }
        assertEquals(Outcome.Refused(Refusal.CATEGORY_GONE), categorySave(read(listId), me, dairy, "Plimbo"))
        assertTrue(dairy !in visibleCategories(read(listId)))
    }

    @Test
    fun `font scale 2 keeps Save and Delete on the screen`() {
        val listId = newList("Dairy")
        val dairy = categoryNamed(read(listId), "Dairy")
        show(listId, dairy, fontScale = 2f)
        rule.onNodeWithText("Save").assertIsDisplayed()
        rule.onNodeWithText("Delete").assertIsDisplayed()
    }

    @Test
    fun `every tappable part of the category editor is at least 48 dp`() {
        val listId = newList("Dairy")
        val dairy = categoryNamed(read(listId), "Dairy")
        show(listId, dairy)
        val minimum = 48f * rule.density.density
        rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { node ->
            val box = node.boundsInRoot
            if (box.width == 0f || box.height == 0f) return@forEach
            val what = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            assertTrue("too small: $what ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `the tour of a new category has no Delete stop`() {
        val listId = newList("Dairy")
        show(listId, null)
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Step 1 of 3").assertIsDisplayed()
    }
}
