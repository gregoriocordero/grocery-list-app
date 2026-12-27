package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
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
import app.grocerylist.shared.deleteItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import app.grocerylist.shared.tick
import app.grocerylist.shared.typeStock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Inventory page: stock, minus, plus, typed stock, the question at 0, read-only, and changes from outside. */
@RunWith(RobolectricTestRunner::class)
class InventoryPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private var backs = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = true
    }

    /** A list with the given categories; [items] maps a category name to item names. [unit] gives one item a unit. */
    private fun seed(categories: List<String>, items: Map<String, List<String>> = emptyMap(), unit: Map<String, String> = emptyMap()) {
        runBlocking {
            listId = (lists.create("Weekend shop", categories) as CreateResult.Created).listId
            for ((category, names) in items) {
                for (name in names) addItemTo(category, name, unit[name])
            }
        }
    }

    private suspend fun addItemTo(category: String, name: String, unit: String? = null) {
        val st = lists.store.read(listId)!!
        val categoryId = visibleCategories(st).first { st.categories.getValue(it).name.value == category }
        val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        lists.edit(listId) { s, key -> addItem(s, key, id, categoryId, name) }
        if (unit != null) lists.edit(listId) { s, key -> app.grocerylist.shared.setUnit(s, key, id, unit) }
    }

    private fun idOf(name: String): String = runBlocking {
        lists.store.read(listId)!!.items.entries.first { it.value.name.value == name }.key
    }

    private fun state(): ListState = runBlocking { lists.store.read(listId)!! }

    /** The id is read before the edit starts: no database read may run inside an edit (it would wait for its own transaction). */
    private fun plusOn(name: String) {
        val id = idOf(name)
        runBlocking { lists.edit(listId) { s, key -> plus(s, key, id) } }
    }

    private fun deleteOn(name: String) {
        val id = idOf(name)
        runBlocking { lists.edit(listId) { s, key -> deleteItem(s, key, id) } }
    }

    private fun stockOf(name: String): Long = stock(state(), idOf(name)).total

    /** [rows]: how many item rows the screen holds when fewer than all items fit (the rest are scrolled to). */
    private fun showPage(fontScale: Float = 1f, rows: Int? = null) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { InventoryPage(listId, lists, onBack = { backs++ }) }
            }
        }
        awaitPage(rows)
    }

    /** The page works on other threads: wait for its rows and for the access check, without which the buttons are off. */
    private fun awaitPage(rows: Int? = null) {
        val items = rows ?: runBlocking { lists.store.read(listId)?.items?.size ?: 0 }
        rule.waitUntil(UI_WAIT_MS) {
            val readOnly = rule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isNotEmpty()
            (readOnly || rule.onAllNodesWithText("Back to the list").fetchSemanticsNodes().isNotEmpty()) &&
                // every item row is on the screen, each with one plus button, on once the list is known to be writable
                rule.onAllNodesWithContentDescription("Add one to", substring = true).fetchSemanticsNodes().let { plus ->
                    plus.size == items && (readOnly || plus.none { SemanticsProperties.Disabled in it.config })
                }
        }
    }

    private fun waitFor(text: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitGone(text: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    }

    private fun minusLabel(name: String) = "Subtract one from $name"
    private fun plusLabel(name: String) = "Add one to $name"

    @Test
    fun `categories in order, items with stock and unit, and an item at 0 stays with Out`() {
        seed(
            listOf("Dairy", "Bakery"),
            mapOf("Dairy" to listOf("Oat drink", "Sponge cake"), "Bakery" to listOf("Rye loaf")),
            unit = mapOf("Oat drink" to "packs"),
        )
        repeat(3) { plusOn("Oat drink") }
        showPage(rows = 2)
        rule.waitDb { stockOf("Oat drink") == 3L }
        rule.onNodeWithText("3").assertIsDisplayed()
        rule.onNodeWithText("packs").assertIsDisplayed()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Rye loaf"))
        rule.onAllNodesWithText("Out").assertCountEquals(2)
        rule.onNodeWithText("Sponge cake").assertIsDisplayed()
        rule.onNodeWithText("Rye loaf").assertIsDisplayed()
        val dairy = rule.onNodeWithText("Dairy").fetchSemanticsNode().boundsInRoot.top
        val bakery = rule.onNodeWithText("Bakery").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Dairy comes before Bakery", dairy < bakery)
    }

    @Test
    fun `a category with no items is not shown`() {
        seed(listOf("Dairy", "Bakery"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Milk").assertIsDisplayed()
        rule.onAllNodesWithText("Bakery").assertCountEquals(0)
    }

    @Test
    fun `an empty state says how to count when nothing has stock yet`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("No stock counted yet. Tick items on the List page, or use plus here.").assertIsDisplayed()
        rule.onNodeWithText("Milk").assertIsDisplayed()
        plusOn("Milk")
        waitGone("No stock counted yet. Tick items on the List page, or use plus here.")
    }

    @Test
    fun `an empty list shows the empty state and the Back button`() {
        seed(listOf("Dairy"))
        showPage()
        waitFor("No stock counted yet. Tick items on the List page, or use plus here.")
        rule.onNodeWithText("No stock counted yet. Tick items on the List page, or use plus here.").assertIsDisplayed()
        rule.onNodeWithText("Back to the list").assertIsDisplayed()
    }

    @Test
    fun `the Back button goes back to the list`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Back to the list").performClick()
        assertEquals(1, backs)
    }

    /** Shows the page until [showing] is set to false: the page leaves the screen the way Back does. */
    private fun showUntilLeft(showing: androidx.compose.runtime.MutableState<Boolean>) {
        rule.setContent {
            if (showing.value) AppTheme { InventoryPage(listId, lists, onBack = { backs++ }) }
        }
        awaitPage()
    }

    @Test
    fun `ten quick taps and leaving the page at once still saves every tap`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val showing = mutableStateOf(true)
        showUntilLeft(showing)
        repeat(10) { rule.onNodeWithContentDescription(plusLabel("Milk")).performClick() }
        showing.value = false
        rule.waitDb { stockOf("Milk") == 10L }
        assertEquals(10L, stockOf("Milk"))
    }

    @Test
    fun `a typed number saved and then leaving the page at once is kept`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val showing = mutableStateOf(true)
        showUntilLeft(showing)
        rule.onNodeWithText("Out").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("6")
        rule.onNodeWithText("Save").performClick()
        showing.value = false
        rule.waitDb { stockOf("Milk") == 6L }
        assertEquals(6L, stockOf("Milk"))
    }

    @Test
    fun `Yes in the question and leaving the page at once puts the item back on the list`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        plusOn("Milk")
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, true, 0) } }
        val showing = mutableStateOf(true)
        showUntilLeft(showing)
        rule.onNodeWithContentDescription(minusLabel("Milk")).performClick()
        waitFor("Put it back on the list?")
        rule.onNodeWithText("Yes").performClick()
        showing.value = false
        rule.waitDb { state().items.getValue(milk).toBuy.value }
        assertTrue(state().items.getValue(milk).toBuy.value)
    }

    @Test
    fun `plus adds one, and minus takes one away only above 0`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithContentDescription(minusLabel("Milk")).assertIsNotEnabled()
        rule.onNodeWithContentDescription(plusLabel("Milk")).performClick()
        waitFor("1")
        assertEquals(1L, stockOf("Milk"))
        rule.onNodeWithContentDescription(minusLabel("Milk")).assertIsEnabled().performClick()
        waitFor("Out")
        assertEquals(0L, stockOf("Milk"))
        rule.onNodeWithContentDescription(minusLabel("Milk")).assertIsNotEnabled()
    }

    @Test
    fun `ten quick taps on plus all count and the number ends at 10`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        repeat(10) { rule.onNodeWithContentDescription(plusLabel("Milk")).performClick() }
        rule.waitDb { stockOf("Milk") == 10L }
        waitFor("10")
        rule.onNodeWithText("10").assertIsDisplayed()
        assertEquals(10L, stockOf("Milk"))
    }

    @Test
    fun `ten quick taps on minus from 10 all count and stop at 0`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        repeat(10) { plusOn("Milk") }
        showPage()
        rule.waitDb { stockOf("Milk") == 10L }
        repeat(10) { rule.onNodeWithContentDescription(minusLabel("Milk")).performClick() }
        rule.waitDb { stockOf("Milk") == 0L }
        waitFor("Out")
        assertEquals(0L, stockOf("Milk"))
    }

    @Test
    fun `tapping the number opens a field and Save writes that stock`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Out").performClick()
        rule.onNodeWithText("Type the stock").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextReplacement("12")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { stockOf("Milk") == 12L }
        assertEquals(12L, stockOf("Milk"))
        assertTrue(state().items.getValue(idOf("Milk")).count != null)
    }

    @Test
    fun `the stock field refuses a text that is not a number and keeps Save off`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Out").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.onNodeWithText("Use a whole number, 0 or more.").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `the typed field keeps its text after a restore`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { InventoryPage(listId, lists, onBack = {}) } }
        awaitPage()
        rule.onNodeWithText("Out").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("42")
        tester.emulateSavedInstanceStateRestore()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("42", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun `minus to 0 asks Put it back on the list, and Yes puts the item on the list`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        plusOn("Milk")
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, true, 0) } }
        assertFalse(state().items.getValue(milk).toBuy.value)
        showPage()
        rule.onNodeWithContentDescription(minusLabel("Milk")).performClick()
        waitFor("Put it back on the list?")
        rule.onNodeWithText("Put it back on the list?").assertIsDisplayed()
        rule.onNodeWithText("Yes").performClick()
        rule.waitDb { state().items.getValue(milk).toBuy.value }
        assertEquals(0L, stockOf("Milk"))
        rule.onAllNodesWithText("Put it back on the list?").assertCountEquals(0)
    }

    @Test
    fun `minus to 0 asks Put it back on the list, and No leaves the item off the list`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> plus(s, key, milk) } }
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, true, 0) } }
        showPage()
        rule.onNodeWithContentDescription(minusLabel("Milk")).performClick()
        waitFor("Put it back on the list?")
        rule.onNodeWithText("Put it back on the list?").assertIsDisplayed()
        rule.onNodeWithText("No").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Put it back on the list?").fetchSemanticsNodes().isEmpty() }
        assertEquals(0L, stockOf("Milk"))
        assertFalse(state().items.getValue(milk).toBuy.value)
    }

    @Test
    fun `an item already on the list gets no question at 0`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> plus(s, key, milk) } }
        assertTrue(state().items.getValue(milk).toBuy.value)
        showPage()
        rule.onNodeWithContentDescription(minusLabel("Milk")).performClick()
        waitFor("Out")
        rule.onAllNodesWithText("Put it back on the list?").assertCountEquals(0)
    }

    @Test
    fun `a read-only list shows why and offers no change`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        file = null
        showPage()
        rule.onNodeWithText("This list is read-only on this phone. Its keys are not on this phone, so it cannot be changed here.")
            .assertIsDisplayed()
        rule.onNodeWithContentDescription(plusLabel("Milk")).assertIsNotEnabled()
        rule.onNodeWithContentDescription(minusLabel("Milk")).assertIsNotEnabled()
    }

    @Test
    fun `an item deleted on another phone while the field is open closes the field`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Cheese")))
        showPage()
        rule.onAllNodesWithText("Out")[0].performClick()
        rule.onNodeWithText("Type the stock").assertIsDisplayed()
        deleteOn("Milk")
        waitGone("Type the stock")
        rule.onNodeWithText("Cheese").assertIsDisplayed()
    }

    @Test
    fun `an item deleted on another phone while the question is open closes the question`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Cheese")))
        val milk = idOf("Milk")
        runBlocking { lists.edit(listId) { s, key -> plus(s, key, milk) } }
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, milk, true, 0) } }
        showPage()
        rule.onNodeWithContentDescription(minusLabel("Milk")).performClick()
        waitFor("Put it back on the list?")
        rule.onNodeWithText("Put it back on the list?").assertIsDisplayed()
        runBlocking { lists.edit(listId) { s, key -> deleteItem(s, key, milk) } }
        waitGone("Put it back on the list?")
        rule.onNodeWithText("Cheese").assertIsDisplayed()
    }

    @Test
    fun `a change from another phone while the field is open keeps the typed value`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithText("Out").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("4")
        plusOn("Milk")
        rule.waitDb { stockOf("Milk") == 1L }
        assertEquals("4", rule.onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { stockOf("Milk") == 4L }
        assertEquals(4L, stockOf("Milk"))
    }

    @Test
    fun `a count made on another phone shows on the page at once`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        val milk = idOf("Milk")
        showPage()
        runBlocking { lists.edit(listId) { s, key -> typeStock(s, key, milk, 3) } }
        waitFor("3")
        rule.onNodeWithText("3").assertIsDisplayed()
    }

    @Test
    fun `every stock control is at least 48 dp`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        val minimum = 48f * rule.density.density
        val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            assertTrue("too small: ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `font scale 2 keeps the Back button and the controls on the screen`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")), unit = mapOf("Milk" to "bottles of two litres each"))
        showPage(fontScale = 2f)
        rule.onNodeWithText("Back to the list").assertIsDisplayed()
        rule.onNodeWithContentDescription(plusLabel("Milk")).assertIsDisplayed()
        rule.onNodeWithContentDescription(minusLabel("Milk")).assertIsDisplayed()
    }

    @Test
    fun `the tour starts and its first stop is the help button`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk")))
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 8").assertIsDisplayed()
        rule.onNodeWithText("Help").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 8").assertIsDisplayed()
    }
}
