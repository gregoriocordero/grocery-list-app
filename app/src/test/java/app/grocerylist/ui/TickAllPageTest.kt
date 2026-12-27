package app.grocerylist.ui

import androidx.compose.ui.test.performTextInput
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.R
import app.grocerylist.data.CreateResult
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.tick
import app.grocerylist.shared.untick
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class TickAllPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val opened = mutableListOf<Page>()

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    /** A list in one category; [items] are the item names in order. [buy] sets buy numbers, [ticked] ticks items off. */
    private fun seed(items: List<String>, buy: Map<String, Long> = emptyMap(), ticked: List<String> = emptyList(), stock: Map<String, Long> = emptyMap()) {
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            for (name in items) {
                val st = state()
                val category = visibleCategories(st).single()
                val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
                lists.edit(listId) { s, key -> addItem(s, key, id, category, name) }
                buy[name]?.let { q -> lists.edit(listId) { s, key -> setBuyQty(s, key, id, q) } }
                stock[name]?.let { n -> lists.edit(listId) { s, key -> tick(s, key, id, true, n) } }
                // Writing the stock ticked the item: it is to buy again unless asked otherwise.
                if (name in ticked) lists.edit(listId) { s, key -> tick(s, key, id, false, 0) }
                else lists.edit(listId) { s, key -> untick(s, key, id) }
            }
        }
    }

    private fun state(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun idOf(name: String): String = state().items.entries.first { it.value.name.value == name }.key

    // The id is read first: a read inside the edit would wait for the edit itself, and the test would never end.
    private fun tickElsewhere(name: String) {
        val id = idOf(name)
        runBlocking { lists.edit(listId) { s, key -> tick(s, key, id, false, 0) } }
    }

    private fun untickElsewhere(name: String) {
        val id = idOf(name)
        runBlocking { lists.edit(listId) { s, key -> untick(s, key, id) } }
    }

    private fun stockOf(name: String): Long = stock(state(), idOf(name)).total

    private fun awaitPage() {
        rule.waitUntil(UI_WAIT_MS) {
            rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithText("read-only", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun showPage() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        awaitPage()
    }

    /** The Untick all text for [n] items, read from the resources: its wording may change. */
    private fun untickText(n: Int): String =
        ApplicationProvider.getApplicationContext<Context>().resources.getQuantityString(R.plurals.list_untick_all_text, n, n)

    private fun openMenu() = rule.onNodeWithContentDescription("Menu").performClick()

    private fun tickedAll(): Boolean = state().items.values.none { it.toBuy.value }

    /** The number field of one item in the Tick all dialog. */
    private fun field(name: String) = rule.onNode(hasContentDescription("Number bought: $name") and hasSetTextAction(), useUnmergedTree = true)

    private fun fieldText(name: String): String = field(name).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun typeNumber(name: String, text: String) = field(name).performTextReplacement(text)

    // ---- Tick all, inventory off

    @Test
    fun `tick all with inventory off asks, ticks every item and keeps the stock`() {
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L), stock = mapOf("Eggs" to 3L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        rule.onNodeWithText("Tick all items?").assertIsDisplayed()
        rule.onNodeWithText("2 items will be marked as bought.").assertIsDisplayed()
        rule.onNodeWithText("Tick all").performClick()
        rule.waitDb { tickedAll() }
        rule.waitDb { rule.onAllNodesWithText("Nothing left to buy.").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(3L, stockOf("Eggs"))
        assertEquals(0L, stockOf("Milk"))
        assertEquals(2L, state().items.getValue(idOf("Milk")).buyQty.value)
    }

    @Test
    fun `cancel in the tick all confirmation changes nothing`() {
        seed(listOf("Milk", "Eggs"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(!tickedAll())
        rule.onAllNodesWithText("Tick all items?").assertCountEquals(0)
    }

    // ---- menu entries

    @Test
    fun `a mix of ticked and to-buy items offers both entries`() {
        seed(listOf("Milk", "Eggs"), ticked = listOf("Eggs"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").assertIsDisplayed()
        rule.onNodeWithText("Untick all").assertIsDisplayed()
        rule.onNodeWithText("Reorder").assertIsDisplayed()
    }

    @Test
    fun `a list with only to-buy items offers tick all and not untick all`() {
        seed(listOf("Milk"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").assertIsDisplayed()
        rule.onAllNodesWithText("Untick all").assertCountEquals(0)
    }

    @Test
    fun `a list with only ticked items offers untick all and not tick all`() {
        seed(listOf("Milk"), ticked = listOf("Milk"))
        showPage()
        openMenu()
        rule.onNodeWithText("Untick all").assertIsDisplayed()
        rule.onAllNodesWithText("Tick all").assertCountEquals(0)
    }

    @Test
    fun `an empty list offers neither entry`() {
        seed(emptyList())
        showPage()
        openMenu()
        rule.onNodeWithText("Reorder").assertIsDisplayed()
        rule.onAllNodesWithText("Tick all").assertCountEquals(0)
        rule.onAllNodesWithText("Untick all").assertCountEquals(0)
    }

    @Test
    fun `a read-only list offers neither entry`() {
        seed(listOf("Milk"), ticked = listOf("Milk"))
        file = null
        showPage()
        openMenu()
        rule.onAllNodesWithText("Tick all").assertCountEquals(0)
        rule.onAllNodesWithText("Untick all").assertCountEquals(0)
    }

    // ---- Untick all

    @Test
    fun `untick all brings every item back and keeps the stock`() {
        seed(listOf("Milk", "Eggs"), ticked = listOf("Milk", "Eggs"), stock = mapOf("Eggs" to 3L))
        showPage()
        openMenu()
        rule.onNodeWithText("Untick all").performClick()
        rule.onNodeWithText(untickText(2)).assertIsDisplayed()
        rule.onNodeWithText("Untick all").performClick()
        rule.waitDb { state().items.values.all { it.toBuy.value } }
        assertEquals(3L, stockOf("Eggs"))
    }

    @Test
    fun `untick all includes ticked items that the To buy view hides`() {
        seed(listOf("Milk", "Eggs"), ticked = listOf("Eggs"))
        showPage()
        rule.onAllNodesWithText("Eggs").assertCountEquals(0)
        openMenu()
        rule.onNodeWithText("Untick all").performClick()
        rule.onNodeWithText(untickText(1)).assertIsDisplayed()
        rule.onNodeWithText("Untick all").performClick()
        rule.waitDb { state().items.values.all { it.toBuy.value } }
    }

    // ---- Tick all, inventory on

    @Test
    fun `inventory on shows a prefilled number per item to buy`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        assertEquals("2", fieldText("Milk"))
        assertEquals("1", fieldText("Eggs"))
    }

    @Test
    fun `save ticks all with the numbers shown and adds each to its stock`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Eggs", "4")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { tickedAll() }
        assertEquals(2L, stockOf("Milk"))
        assertEquals(4L, stockOf("Eggs"))
        rule.onNodeWithText("Nothing left to buy.").assertIsDisplayed()
    }

    @Test
    fun `an empty number shows the message and save writes nothing`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "")
        rule.onNodeWithText("Use a whole number, 0 or more.").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertTrue(!tickedAll())
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
    }

    @Test
    fun `typing in a field that got the focus replaces its number`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L, "Eggs" to 12L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()

        field("Milk").performClick()
        field("Milk").performTextInput("7")
        assertEquals("7", fieldText("Milk"))

        field("Milk").performImeAction()
        rule.waitForIdle()
        field("Eggs").performTextInput("5")
        assertEquals("5", fieldText("Eggs"))

        // Plus while the field has the focus: the new number is selected whole, also when it got longer.
        rule.onNodeWithContentDescription("Add one to Eggs").performClick()
        repeat(4) { rule.onNodeWithContentDescription("Add one to Eggs").performClick() }
        assertEquals("10", fieldText("Eggs"))
        field("Eggs").performTextInput("3")
        assertEquals("3", fieldText("Eggs"))
    }

    @Test
    fun `skip and add to stock adds the saved buy numbers, or 1, not the typed ones`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "9")
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Add to stock").performClick()
        rule.waitDb { tickedAll() }
        assertEquals(2L, stockOf("Milk"))
        assertEquals(1L, stockOf("Eggs"))
    }

    @Test
    fun `skip and add nothing ticks all and leaves the stock and tallies unchanged`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L), stock = mapOf("Eggs" to 3L))
        val before = state()
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Add nothing").performClick()
        rule.waitDb { tickedAll() }
        val after = state()
        assertEquals(before.items.mapValues { stock(before, it.key) }, after.items.mapValues { stock(after, it.key) })
        assertEquals(before.items.mapValues { it.value.tallies }, after.items.mapValues { it.value.tallies })
    }

    @Test
    fun `skip then cancel returns to the numbers with the typed number kept`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "4")
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Add nothing").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        assertEquals("4", fieldText("Milk"))
        assertTrue(!tickedAll())
    }

    @Test
    fun `the typed numbers survive a restore`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
        }
        awaitPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Eggs", "5")
        tester.emulateSavedInstanceStateRestore()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("How many did you buy?").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("5", fieldText("Eggs"))
        assertEquals("2", fieldText("Milk"))
    }

    @Test
    fun `an item ticked elsewhere while the dialog is open disappears and gets no stock`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        tickElsewhere("Eggs")
        rule.waitDb { rule.onAllNodesWithText("Number bought: Eggs").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { tickedAll() }
        assertEquals(2L, stockOf("Milk"))
        assertEquals(0L, stockOf("Eggs"))
    }

    @Test
    fun `the dialog closes when nothing is left to buy`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        tickElsewhere("Milk")
        rule.waitDb { rule.onAllNodesWithText("How many did you buy?").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `reopening after cancel shows the saved numbers, not the typed ones`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "9")
        rule.onNodeWithText("Cancel").performClick()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        assertEquals("2", fieldText("Milk"))
    }

    @Test
    fun `reopening after the dialog closed by itself shows the saved numbers`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "9")
        tickElsewhere("Milk")
        rule.waitDb { rule.onAllNodesWithText("How many did you buy?").fetchSemanticsNodes().isEmpty() }
        untickElsewhere("Milk")
        rule.waitDb { rule.onAllNodesWithText("Milk").fetchSemanticsNodes().isNotEmpty() }
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        assertEquals("2", fieldText("Milk"))
    }

    @Test
    fun `the untick all confirmation closes when nothing is ticked any more`() {
        seed(listOf("Milk"), ticked = listOf("Milk"))
        showPage()
        openMenu()
        rule.onNodeWithText("Untick all").performClick()
        rule.onNodeWithText(untickText(1)).assertIsDisplayed()
        untickElsewhere("Milk")
        rule.waitDb { rule.onAllNodesWithText(untickText(1)).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `an invalid number is an error on its field and is announced`() {
        settings.inventoryOn = true
        seed(listOf("Milk"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "")
        val message = "Use a whole number, 0 or more."
        assertEquals(message, field("Milk").fetchSemanticsNode().config[SemanticsProperties.Error])
        val shown = rule.onNodeWithText(message).fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, shown[SemanticsProperties.LiveRegion])
        assertTrue(rule.onNodeWithText("How many did you buy?").fetchSemanticsNode().config.contains(SemanticsProperties.Heading))
    }

    @Test
    fun `the keyboard goes to the next number and ends on the last`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        field("Milk").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("Eggs").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
    }

    @Test
    fun `a double tap on save adds once`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        val save = rule.onNodeWithText("Save").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread { save(); save() }
        rule.waitDb { tickedAll() }
        rule.waitForIdle()
        assertEquals(2L, stockOf("Milk"))
    }

    @Test
    fun `a number scrolled away and back keeps its text`() {
        settings.inventoryOn = true
        seed((1..40).map { "Item $it" })
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Item 1", "7")
        // A focused field stays composed: the focus goes to another one, so that the first is really dropped.
        typeNumber("Item 2", "8")
        val numbers = rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
        numbers.performScrollToNode(hasContentDescription("Number bought: Item 40"))
        rule.onAllNodesWithContentDescription("Number bought: Item 1", useUnmergedTree = true).assertCountEquals(0)
        numbers.performScrollToNode(hasContentDescription("Number bought: Item 1"))
        assertEquals("7", fieldText("Item 1"))
        rule.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test
    fun `next on the keyboard reaches rows that were not on screen`() {
        settings.inventoryOn = true
        seed((1..20).map { "Item $it" })
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        rule.onAllNodesWithContentDescription("Number bought: Item 12", useUnmergedTree = true).assertCountEquals(0)
        typeNumber("Item 1", "1")
        for (n in 1..11) {
            field("Item $n").performImeAction()
            rule.waitForIdle()
            field("Item ${n + 1}").assertIsFocused()
        }
    }

    @Test
    fun `save with an empty number far down writes nothing and goes to that field`() {
        settings.inventoryOn = true
        seed((1..40).map { "Item $it" })
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        val numbers = rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
        numbers.performScrollToNode(hasContentDescription("Number bought: Item 40"))
        typeNumber("Item 40", "")
        // The focus goes elsewhere, so that the row is really dropped from the screen.
        numbers.performScrollToNode(hasContentDescription("Number bought: Item 1"))
        typeNumber("Item 1", "1")
        rule.onAllNodesWithContentDescription("Number bought: Item 40", useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        field("Item 40").assertIsDisplayed().assertIsFocused()
        rule.onNodeWithText("Use a whole number, 0 or more.").assertIsDisplayed()
        assertTrue(state().items.values.all { it.toBuy.value })
        assertEquals(0L, stockOf("Item 1"))
        typeNumber("Item 40", "2")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { tickedAll() }
        assertEquals(2L, stockOf("Item 40"))
        assertEquals(1L, stockOf("Item 1"))
    }

    @Test
    fun `next leaves a number that is not valid, and save comes back to it`() {
        settings.inventoryOn = true
        seed(listOf("Milk", "Eggs"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        typeNumber("Milk", "")
        field("Milk").performImeAction()
        rule.waitForIdle()
        field("Eggs").assertIsFocused()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        field("Milk").assertIsFocused()
        assertTrue(state().items.values.all { it.toBuy.value })
    }

    @Test
    fun `the invalid message changes the text of a live region that is already there`() {
        settings.inventoryOn = true
        seed(listOf("Milk"))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        val region = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true)
        val before = region.fetchSemanticsNode()
        assertEquals("", before.config[SemanticsProperties.Text].single().text)
        typeNumber("Milk", "")
        val after = region.fetchSemanticsNode()
        assertEquals(before.id, after.id)
        assertEquals("Use a whole number, 0 or more.", after.config[SemanticsProperties.Text].single().text)
    }

    @Test
    fun `reorder mode offers neither entry`() {
        seed(listOf("Milk", "Eggs"), ticked = listOf("Eggs"))
        showPage()
        openMenu()
        rule.onNodeWithText("Reorder").performClick()
        // The menu button gives way to Done: there is nothing left to open.
        rule.onAllNodesWithContentDescription("Menu").assertCountEquals(0)
        rule.onAllNodesWithText("Tick all").assertCountEquals(0)
        rule.onAllNodesWithText("Untick all").assertCountEquals(0)
    }

    @Test
    fun `cancel in the untick all confirmation changes nothing`() {
        seed(listOf("Milk"), ticked = listOf("Milk"))
        showPage()
        val before = state()
        openMenu()
        rule.onNodeWithText("Untick all").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(untickText(1)).assertCountEquals(0)
        assertEquals(before, state())
    }

    // ---- sizes

    @Test
    fun `the buttons of the new dialogs are at least 48 dp`() {
        settings.inventoryOn = true
        seed(listOf("Milk"), buy = mapOf("Milk" to 2L))
        showPage()
        openMenu()
        rule.onNodeWithText("Tick all").performClick()
        val minimum = 48f * rule.density.density
        for (label in listOf("Cancel", "Skip", "Save")) {
            val node = rule.onNodeWithText(label).fetchSemanticsNode()
            assertTrue("$label is ${node.size.height} px high", node.size.height >= minimum)
        }
    }
}

/** The new dialogs at 320 dp with font scale 2: the buttons show, inside the window, at least 48 dp high. */
abstract class TickAllLargeFontBase {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    protected lateinit var lists: Lists
    protected lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    protected var listId = ""
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = true
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            for (name in listOf("Milk", "Eggs", "Bread", "Cheese", "Apples", "Rice", "Beans", "Tea")) {
                val st = lists.store.read(listId)!!
                val category = visibleCategories(st).single()
                val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
                lists.edit(listId) { s, key -> addItem(s, key, id, category, name) }
            }
        }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    protected fun checkDialog() {
        // The phone's setting, not a LocalDensity override: a dialog is its own window and would not see that.
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(context.getString(R.string.list_menu)).performClick()
        rule.onNodeWithText(context.getString(R.string.list_tick_all)).performClick()
        rule.waitForIdle()
        checkButtons(R.string.cancel, R.string.list_bought_skip, R.string.save)
        // The buttons must leave the numbers room too.
        val list = rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog())).fetchSemanticsNode()
        assertTrue("list ${list.size.height} px high", list.size.height >= 56 * rule.density.density)
        rule.onNodeWithText(context.getString(R.string.list_bought_skip)).performClick()
        rule.waitForIdle()
        checkButtons(R.string.cancel, R.string.list_bought_skip_none, R.string.list_bought_skip_add)
    }

    /** With hardly any height (a small phone with the keyboard open): a number can be typed and Save tapped. */
    protected fun checkUsableWhenShort() {
        RuntimeEnvironment.setFontScale(2f)
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(context.getString(R.string.list_menu)).performClick()
        rule.onNodeWithText(context.getString(R.string.list_tick_all)).performClick()
        rule.waitForIdle()
        val list = rule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
        val label = context.getString(R.string.list_bought_number_of, "Eggs")
        list.performScrollToNode(hasContentDescription(label))
        val field = rule.onNode(hasContentDescription(label) and hasSetTextAction(), useUnmergedTree = true)
        val shown = field.fetchSemanticsNode().boundsInRoot.height
        assertTrue("$shown px of the field shown", shown >= 48 * rule.density.density)
        field.performTextReplacement("4")
        list.performScrollToNode(hasText(context.getString(R.string.save)))
        val save = rule.onNodeWithText(context.getString(R.string.save)).assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Save ${save.boundsInRoot.height} px shown", save.boundsInRoot.height >= 48 * rule.density.density)
        rule.onNodeWithText(context.getString(R.string.save)).performTouchInput { click() }
        rule.waitDb { runBlocking { lists.store.read(listId)!! }.let { s -> s.items.values.none { it.toBuy.value } } }
        val s = runBlocking { lists.store.read(listId)!! }
        assertEquals(4L, stock(s, s.items.entries.single { it.value.name.value == "Eggs" }.key).total)
    }

    /** Each button, unclipped, inside the dialog, all in the dialog's own coordinates; the dialog no taller than the screen. */
    private fun checkButtons(vararg ids: Int) {
        val dialog = rule.onNode(isDialog()).fetchSemanticsNode()
        val density = rule.density.density
        val screen = context.resources.configuration.screenHeightDp * density
        assertTrue("dialog ${dialog.size.height} px on a $screen px screen", dialog.size.height <= screen)
        for (id in ids) {
            val text = context.getString(id)
            val node = rule.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode()
            val top = node.positionInRoot.y - dialog.positionInRoot.y
            val left = node.positionInRoot.x - dialog.positionInRoot.x
            assertTrue("$text from $top, ${node.size.height} px high, in ${dialog.size.height} px", top >= 0 && top + node.size.height <= dialog.size.height)
            assertTrue("$text inside the width", left >= 0 && left + node.size.width <= dialog.size.width)
            assertTrue("$text is ${node.size.height} px high", node.size.height >= 48f * density)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w320dp-h640dp")
class TickAllSmallScreenEnglishTest : TickAllLargeFontBase() {
    @Test
    fun `english at 320 by 640 dp with font scale 2 shows every button`() = checkDialog()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w320dp-h640dp")
class TickAllSmallScreenItalianTest : TickAllLargeFontBase() {
    @Test
    fun `italian at 320 by 640 dp with font scale 2 shows every button`() = checkDialog()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w320dp-h330dp")
class TickAllShortScreenEnglishTest : TickAllLargeFontBase() {
    @Test
    fun `english at 320 by 330 dp with font scale 2 shows every button`() = checkDialog()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w320dp-h330dp")
class TickAllShortScreenItalianTest : TickAllLargeFontBase() {
    @Test
    fun `italian at 320 by 330 dp with font scale 2 shows every button`() = checkDialog()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-w320dp-h260dp")
class TickAllTinyScreenEnglishTest : TickAllLargeFontBase() {
    @Test
    fun `english at 320 by 260 dp with font scale 2 takes a number and saves`() = checkUsableWhenShort()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w320dp-h260dp")
class TickAllTinyScreenItalianTest : TickAllLargeFontBase() {
    @Test
    fun `italian at 320 by 260 dp with font scale 2 takes a number and saves`() = checkUsableWhenShort()
}
