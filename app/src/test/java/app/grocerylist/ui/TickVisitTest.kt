package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.grocerylist.data.CreateResult
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.Ids
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import app.grocerylist.sync.freshPhone
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.Join
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Another page ends the visit: what was ticked before it keeps its stock when unticked. */
@RunWith(RobolectricTestRunner::class)
class TickVisitTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var lists: Lists
    private var listId = ""
    private var milk = ""

    @Before
    fun setUp() {
        val world = ShareWorld(tmp.root)
        val p = world.c.freshPhone(tmp.newFolder("phone"), world.relays, 70)
        lists = Lists(p.store, p.keys)
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            val st = lists.store.read(listId)!!
            val category = visibleCategories(st).single()
            milk = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, milk, category, "Milk") }
        }
        val settings = PhoneSettings(rule.activity).apply { firstStartDone = true; autoUpdateOn = false; inventoryOn = true }
        val joins = JoinRuns(Join(p.store, p.keys, p.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { 0L })
        val moves = MoveTools(MoveOut(p.store, p.keys, p.sync, { world.clock[0] }), MoveIn(p.store, p.keys, p.sync, clock = { world.clock[0] }), p.keys) { block -> runBlocking { block() } }
        rule.setContent { AppTheme { AppNav(lists, settings, joins, moves, world.tools(p)) } }
    }

    private fun read() = runBlocking { lists.store.read(listId)!! }
    private fun stock() = stock(read(), milk).total
    private fun toBuy() = read().items.getValue(milk).toBuy.value

    private fun await(text: String) = rule.waitDb { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun awaitCircle() = rule.waitDb { rule.onAllNodes(hasContentDescription("Bought: Milk")).fetchSemanticsNodes().size == 1 }

    private fun tap() {
        val before = toBuy()
        awaitCircle()
        rule.onNodeWithContentDescription("Bought: Milk").performClick()
        rule.waitDb { toBuy() != before }
        rule.waitForIdle()
    }

    private fun openList() {
        await("Weekend shop")
        rule.onNodeWithText("Weekend shop").performClick()
        await("Add item")
    }

    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `a plus on the Inventory page between tick and untick is not taken back`() {
        openList()
        tap()
        rule.onNodeWithContentDescription("Inventory").performClick()
        rule.waitForIdle()
        runBlocking { lists.edit(listId) { s, key -> plus(s, key, milk) } }
        back()
        await("Add item")
        rule.onNodeWithText("All").performClick()
        tap()
        assertEquals(2L, stock())
    }

    // Each of the two clears in AppNav is the only one for one of the two tests below.
    @Test
    fun `back from a list ends the visit, the still open search of the Lists page takes nothing back`() {
        await("Weekend shop")
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("milk")
        awaitCircle()
        rule.onNodeWithText("Milk").performClick()
        await("Add item")
        tap()
        back()
        awaitCircle()
        tap()
        assertEquals(1L, stock())
    }

    @Test
    fun `leaving the list page and coming back keeps the stock`() {
        openList()
        tap()
        back()
        openList()
        rule.onNodeWithText("All").performClick()
        tap()
        assertEquals(1L, stock())
    }

    @Test
    fun `the item editor and back ends the visit`() {
        openList()
        tap()
        rule.onNodeWithText("Milk").performClick()
        rule.waitForIdle()
        back()
        await("Add item")
        tap()
        assertEquals(1L, stock())
    }

    @Test
    fun `a search result opened from the Lists page ends the search's visit, the list page takes nothing back`() {
        await("Weekend shop")
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("milk")
        tap()
        rule.onNodeWithText("Milk").performClick()
        await("Add item")
        rule.onNodeWithText("All").performClick()
        tap()
        assertEquals(1L, stock())
    }
}
