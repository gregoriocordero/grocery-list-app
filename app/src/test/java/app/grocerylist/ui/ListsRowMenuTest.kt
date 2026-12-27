package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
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
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A long press on a list of the Lists page opens that list's menu. */
@RunWith(RobolectricTestRunner::class)
class ListsRowMenuTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private val opened = mutableListOf<Page>()

    private val entries = listOf("Tick all", "Untick all", "Share", "Export", "Copy list", "Rename", "Delete list")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    /** A list with one item, "Milk", with the buy number 3. */
    private fun seed(name: String = "Weekend"): String = runBlocking {
        val listId = (lists.create(name, listOf("Dairy")) as CreateResult.Created).listId
        val st = state(listId)
        val category = visibleCategories(st).single()
        val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        lists.edit(listId) { s, key -> addItem(s, key, id, category, "Milk") }
        lists.edit(listId) { s, key -> setBuyQty(s, key, id, 3L) }
        listId
    }

    private fun state(id: String): ListState = runBlocking { lists.store.read(id)!! }
    private fun toBuy(id: String) = state(id).items.values.single().toBuy.value
    private fun stockOf(id: String) = state(id).let { stock(it, it.items.keys.single()).total }
    private fun names() = runBlocking { lists.store.readAll().map { it.name.value } }.sorted()

    private fun shown(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().size
    private fun await(text: String) = rule.waitDb { shown(text) > 0 }

    private fun show() = rule.setContent { AppTheme { ListsPage(lists, settings, onNavigate = { opened += it }) } }

    private fun hold(name: String = "Weekend") {
        await(name)
        rule.onNodeWithText(name).performTouchInput { longClick() }
        await("Copy list")
    }

    private fun choose(entry: String) = rule.onNodeWithText(entry).performClick()

    @Test
    fun `a long press opens the menu with every entry but Reorder, a tap opens the list`() {
        val id = seed()
        show()
        hold()
        for (entry in entries - "Untick all") rule.onNodeWithText(entry).assertIsDisplayed()
        assertEquals(0, shown("Untick all"))
        assertEquals(0, shown("Reorder"))
        assertTrue(opened.isEmpty())
        rule.onNodeWithText("Weekend").performClick()
        rule.waitDb { opened.isNotEmpty() }
        assertEquals(listOf<Page>(Page.List(id)), opened)
    }

    @Test
    fun `a tap does not open the menu, and the row names its long press`() {
        seed()
        show()
        await("Weekend")
        val action = rule.onNodeWithText("Weekend").fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals("open its menu", action.label)
        rule.onNodeWithText("Weekend").performClick()
        rule.waitForIdle()
        assertEquals(0, shown("Copy list"))
    }

    @Test
    fun `a read-only list offers only Copy list`() {
        seed()
        file = null
        show()
        hold()
        for (entry in entries - "Copy list") assertEquals(entry, 0, shown(entry))
    }

    @Test
    fun `share goes to the Share page of that list`() {
        val id = seed()
        show()
        hold()
        choose("Share")
        assertEquals(listOf<Page>(Page.Share(id)), opened)
    }

    @Test
    fun `rename changes the pressed list of two with the same name`() {
        seed()
        seed()
        show()
        await("Weekend")
        val (first, second) = runBlocking { lists.observeOverview().first() }.map { it.id }
        rule.onAllNodes(hasText("Weekend"))[1].performSemanticsAction(SemanticsActions.OnLongClick)
        await("Rename")
        choose("Rename")
        rule.onNode(hasSetTextAction()).performTextReplacement("Cabin")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { "Cabin" in names() }
        assertEquals("Cabin", state(second).name.value)
        assertEquals("Weekend", state(first).name.value)
    }

    @Test
    fun `delete asks first, cancel keeps the list, confirm removes it and stays on the page`() {
        seed()
        show()
        hold()
        choose("Delete list")
        await("Delete Weekend?")
        rule.onNodeWithText("Cancel").performClick()
        rule.waitWrites()
        assertEquals(listOf("Weekend"), names())
        hold()
        choose("Delete list")
        await("Delete Weekend?")
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { names().isEmpty() }
        rule.waitDb { shown("Weekend") == 0 && shown("Delete Weekend?") == 0 }
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `copy creates the copy and opens it`() {
        seed()
        show()
        hold()
        choose("Copy list")
        rule.onNodeWithText("Create").performClick()
        rule.waitDb { opened.isNotEmpty() }
        assertEquals(listOf("Weekend", "Weekend copy"), names())
        assertTrue((opened.single() as Page.List).listId.let { state(it).name.value } == "Weekend copy")
    }

    @Test
    fun `tick all with inventory off asks and ticks, then untick all brings back`() {
        val id = seed()
        show()
        hold()
        choose("Tick all")
        await("Tick all items?")
        choose("Tick all")
        rule.waitDb { !toBuy(id) }
        assertEquals(0L, stockOf(id))
        hold()
        rule.waitDb { shown("Untick all") > 0 }
        assertEquals(0, shown("Tick all"))
        choose("Untick all")
        await("Untick all items?")
        choose("Untick all")
        rule.waitDb { toBuy(id) }
    }

    @Test
    fun `tick all with inventory on asks the numbers and adds them`() {
        settings.inventoryOn = true
        val id = seed()
        show()
        hold()
        choose("Tick all")
        await("How many did you buy?")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy(id) }
        assertEquals(3L, stockOf(id))
    }

    @Test
    fun `an open dialog and its typed number survive a restore`() {
        settings.inventoryOn = true
        val id = seed()
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { ListsPage(lists, settings, onNavigate = {}) } }
        hold()
        choose("Tick all")
        await("How many did you buy?")
        rule.onNode(hasSetTextAction()).performTextReplacement("7")
        tester.emulateSavedInstanceStateRestore()
        await("How many did you buy?")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy(id) }
        assertEquals(7L, stockOf(id))
    }

    /** Twenty lists with their own names, in the order of the page: more than a screen holds. */
    private fun seedMany(): List<Pair<String, String>> {
        for (n in 1..20) seed("List $n")
        return runBlocking { lists.observeOverview().first() }.map { it.id to it.name }
    }

    private fun scrollTo(name: String) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))

    @Test
    fun `a menu closes when its row leaves the view, and does not come back with the row`() {
        val (first, last) = seedMany().let { it.first().second to it.last().second }
        show()
        hold(first)
        scrollTo(last)
        rule.waitForIdle()
        assertEquals(0, shown("Copy list"))
        scrollTo(first)
        rule.waitForIdle()
        rule.onNodeWithText(first).assertIsDisplayed()
        assertEquals(0, shown("Copy list"))
    }

    @Test
    fun `a restore closes the menu`() {
        seed()
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { ListsPage(lists, settings, onNavigate = {}) } }
        hold()
        tester.emulateSavedInstanceStateRestore()
        await("Weekend")
        rule.waitForIdle()
        assertEquals(0, shown("Copy list"))
    }

    @Test
    fun `a dialog stays through a restore with its row off screen, and acts on its list`() {
        val rows = seedMany()
        val (id, first) = rows.first()
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { ListsPage(lists, settings, onNavigate = {}) } }
        hold(first)
        choose("Rename")
        await("Rename list")
        rule.onNode(hasSetTextAction()).performTextReplacement("Cabin")
        rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(rows.last().second))
        tester.emulateSavedInstanceStateRestore()
        await("Rename list")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { state(id).name.value == "Cabin" }
    }

    @Test
    fun `rows that move while the menu and the Delete question are open do not change their list`() {
        seed("One")
        seed("Two")
        seed("Three")
        val rows = runBlocking { lists.observeOverview().first() }
        val (above, held, other) = rows.map { it.id to it.name }
        show()
        hold(held.second)
        runBlocking { lists.delete(above.first) }
        rule.waitDb { shown(above.second) == 0 }
        choose("Delete list")
        await("Delete ${held.second}?")
        seed("Four")
        await("Four")
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { held.second !in names() }
        assertEquals(listOf("Four", other.second).sorted(), names())
    }

    @Test
    fun `a second list held after the first gets the menu`() {
        seed("One")
        seed("Two")
        show()
        hold("One")
        rule.onNodeWithText("Two").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        await("Copy list")
        choose("Delete list")
        await("Delete Two?")
    }

    @Test
    fun `the menu and a dialog close when the list goes away`() {
        val id = seed()
        show()
        hold()
        choose("Rename")
        await("Rename list")
        runBlocking { lists.delete(id) }
        rule.waitDb { shown("Rename list") == 0 }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }
}
