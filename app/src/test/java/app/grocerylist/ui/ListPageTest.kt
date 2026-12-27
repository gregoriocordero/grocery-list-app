package app.grocerylist.ui

import org.robolectric.annotation.Config
import org.junit.Assert.assertFalse
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.deleteItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import app.grocerylist.shared.tick
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ListPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val opened = mutableListOf<Page>()
    private var backs = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
    }

    /** A list with the given categories; [items] maps a category name to item names. */
    private fun seed(categories: List<String>, items: Map<String, List<String>> = emptyMap(), buy: Map<String, Long> = emptyMap()) {
        runBlocking {
            listId = (lists.create("Weekend shop", categories) as app.grocerylist.data.CreateResult.Created).listId
            for ((category, names) in items) {
                for (name in names) addItemTo(category, name, buy[name])
            }
        }
    }

    private suspend fun addItemTo(category: String, name: String, buyQty: Long? = null) {
        val st = lists.store.read(listId)!!
        val categoryId = visibleCategories(st).first { st.categories.getValue(it).name.value == category }
        val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        lists.edit(listId) { s, key -> addItem(s, key, id, categoryId, name) }
        if (buyQty != null) lists.edit(listId) { s, key -> setBuyQty(s, key, id, buyQty) }
    }

    private fun idOf(name: String): String = runBlocking {
        lists.store.read(listId)!!.items.entries.first { it.value.name.value == name }.key
    }

    /** The text in the one text field on screen (EditableText, not the label). */
    private fun fieldText(): String = rule.onNode(hasSetTextAction()).fetchSemanticsNode()
        .config[SemanticsProperties.EditableText].text

    /** Page work runs on other threads: wait until the access check has finished (the Add item button shows). */
    private fun awaitPage() {
        rule.waitUntil(UI_WAIT_MS) {
            rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun state(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun showPage(fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme {
                    ListPage(listId, lists, settings, onBack = { backs++ }, onNavigate = { opened += it })
                }
            }
        }
        awaitPage()
    }

    @Test
    fun `every tappable part of the List page is at least 48 dp`() {
        seed(listOf("Dairy", "Bakery"), mapOf("Dairy" to listOf("Milk", "Cheese")))
        showPage()
        rule.waitForIdle()
        val minimum = 48f * rule.density.density
        val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            val label = runCatching { node.config[SemanticsProperties.ContentDescription].first() }.getOrNull()
                ?: runCatching { node.config[SemanticsProperties.Text].first().text }.getOrNull()
            assertTrue("too small: $label ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `font scale 2 keeps the Add buttons on the screen`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage(fontScale = 2f)
        rule.onNodeWithText("Add item").assertIsDisplayed()
        rule.onNodeWithText("Add category").assertIsDisplayed()
    }

    /** 360 dp wide, font 1.3: the search icon is in the filter row, so the name keeps the room it had in 0.2.0. */
    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `search is at the end of the filter row and leaves the name and the filters whole`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage(fontScale = 1.3f)
        val search = rule.onNodeWithContentDescription("Search").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        val filter = rule.onNodeWithText("All").fetchSemanticsNode().boundsInRoot
        val help = rule.onNodeWithContentDescription("Show help").fetchSemanticsNode().boundsInRoot
        assertTrue("search is in the top bar", search.top >= help.bottom)
        assertTrue("search is not after the filters", search.left >= filter.right && search.top < filter.bottom && search.bottom > filter.top)
        for (label in listOf("To buy", "All")) {
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertFalse("$label is cut", layouts.single().isLineEllipsized(0))
        }
    }

    @Test
    fun `an empty list says what to do first`() {
        seed(emptyList())
        showPage()
        rule.onNodeWithText("This list is empty. Tap Add category, then Add item.").assertIsDisplayed()
    }

    @Test
    fun `to buy with nothing left says so in one line`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, false, 0) } }
        showPage()
        rule.onNodeWithText("Nothing left to buy.").assertIsDisplayed()
        rule.onNodeWithText("Milk").assertIsNotDisplayed()
    }

    @Test
    fun `a ticked item stays in place under to buy until the filter is tapped`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithContentDescription("Bought: Milk").performClick()
        rule.waitForIdle()
        rule.waitDb { (state().items.getValue(idOf("Milk")).toBuy.value) == (false) }
        assertEquals(false, state().items.getValue(idOf("Milk")).toBuy.value)
        rule.onNodeWithText("Milk").assertIsDisplayed()
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithText("To buy").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Milk").assertIsNotDisplayed()
    }

    @Test
    fun `untick puts the item back to buy without a question`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, false, 0) } }
        showPage()
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithContentDescription("Bought: Milk").performClick()
        rule.waitDb { state().items.getValue(milk).toBuy.value }
        rule.onAllNodes(hasText("How many did you buy?")).assertCountEquals(0)
    }

    @Test
    fun `with inventory on a long press on the circle asks how many, starting at the buy number, and 0 is allowed`() {
        settings.inventoryOn = true
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")), buy = mapOf("Milk" to 3L))
        showPage()
        rule.onNodeWithContentDescription("Bought: Milk").performTouchInput { longClick() }
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        assertEquals("3", fieldText())
        rule.onNode(hasSetTextAction()).performTextReplacement("0")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !state().items.getValue(idOf("Milk")).toBuy.value }
        val id = idOf("Milk")
        assertEquals(0L, stock(state(), id).total)
        assertEquals(false, state().items.getValue(id).toBuy.value)
    }

    @Test
    fun `the buy dialog refuses a text that is not a number`() {
        settings.inventoryOn = true
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithContentDescription("Bought: Milk").performTouchInput { longClick() }
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.onNodeWithText("Use a whole number, 0 or more.").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `the buy dialog and its typed number survive a restore`() {
        settings.inventoryOn = true
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
        }
        awaitPage()
        rule.onNodeWithContentDescription("Bought: Milk").performTouchInput { longClick() }
        rule.onNode(hasSetTextAction()).performTextReplacement("7")
        tester.emulateSavedInstanceStateRestore()
        // The list loads again from the database after the restore: wait for the dialog.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("How many did you buy?").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        assertEquals("7", fieldText())
    }

    @Test
    fun `add item without a category says so instead of failing`() {
        seed(emptyList())
        showPage()
        rule.onNodeWithText("Add item").performClick()
        rule.onNodeWithText("Add a category first.").assertIsDisplayed()
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `a row opens the item editor and a heading opens the category editor`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Milk").performClick()
        rule.waitUntil(UI_WAIT_MS) { (opened) == (listOf(Page.ItemEditor(listId, idOf("Milk")))) }
        assertEquals(listOf(Page.ItemEditor(listId, idOf("Milk"))), opened)
    }

    @Test
    fun `a heading opens the category editor`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Dairy").performClick()
        rule.waitUntil(UI_WAIT_MS) { (opened) == (listOf(Page.CategoryEditor(listId, visibleCategories(state()).single()))) }
        assertEquals(listOf(Page.CategoryEditor(listId, visibleCategories(state()).single())), opened)
    }

    @Test
    fun `rename refuses an empty name and then renames the list`() {
        seed(listOf("Dairy"))
        showPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Rename").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Enter a name.").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextReplacement("Party")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { state().name.value == "Party" }
    }

    @Test
    fun `delete never removes a shared list on a page without the shared way`() {
        seed(listOf("Dairy"))
        runBlocking { lists.edit(listId) { s, key -> addRelay(s, key, "relay.example") } }
        showPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Delete list").performClick()
        rule.waitForIdle()
        // No question, no "cannot be deleted here" text: the shared way (Leave.deleteShared) is on the page with ShareTools only.
        assertEquals(0, rule.onAllNodesWithText("Delete").fetchSemanticsNodes().size)
        assertEquals(0, backs)
        assertEquals(true, runBlocking { lists.store.read(listId) } != null)
    }

    @Test
    fun `delete removes a plain list and goes back`() {
        seed(listOf("Dairy"))
        showPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Delete list").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { backs == 1 }
    }

    @Test
    fun `a read-only list shows why and offers no change`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        file = null
        showPage()
        rule.onNodeWithText("This list is read-only on this phone. Its keys are not on this phone, so it cannot be changed here.")
            .assertIsDisplayed()
        rule.onAllNodes(hasText("Add item")).assertCountEquals(0)
    }

    @Test
    fun `an item deleted while the page is open leaves the page without a crash`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Cheese")))
        showPage()
        rule.onNodeWithText("Milk").assertIsDisplayed()
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> deleteItem(s, key, milk) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Milk").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Milk").assertIsNotDisplayed()
        rule.onNodeWithText("Cheese").assertIsDisplayed()
    }

    @Test
    fun `the list deleted from outside while open keeps its last state`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Milk").assertIsDisplayed()
        runBlocking { lists.delete(listId) }
        rule.waitForIdle()
        rule.onNodeWithText("Weekend shop").assertIsDisplayed()
    }

    @Test
    fun `reorder mode moves an item up with the TalkBack action and Done leaves the mode`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Tea")))
        showPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Reorder").performClick()
        rule.onNodeWithText("Done").assertIsDisplayed()
        val row = rule.onNode(hasAnyDescendant(hasText("Tea")) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        val action = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Move up" }
        rule.runOnIdle { action.action() }
        rule.waitDb { visibleOrder() == listOf("Tea", "Milk") }
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Tea").performClick()
        rule.waitUntil(UI_WAIT_MS) { (opened.last()) == (Page.ItemEditor(listId, idOf("Tea"))) }
        assertEquals(Page.ItemEditor(listId, idOf("Tea")), opened.last())
    }

    @Test
    fun `the tour shows the stops whose parts are on screen`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 10").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 10").assertIsDisplayed()
    }

    @Test
    fun `the new text of the rename dialog survives a restore`() {
        seed(listOf("Dairy"))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
        }
        awaitPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Rename").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Party")
        tester.emulateSavedInstanceStateRestore()
        // The list loads again from the database after the restore: wait for the dialog's text.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Party", fieldText())
    }

    private fun visibleOrder(): List<String> = state().let { s ->
        app.grocerylist.shared.itemsOf(s, visibleCategories(s).single()).map { s.items.getValue(it).name.value }
    }

}
