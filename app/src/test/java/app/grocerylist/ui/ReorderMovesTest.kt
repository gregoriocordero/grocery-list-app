package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import app.grocerylist.shared.addItem
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.renameItem
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Moving rows, by finger and by TalkBack, on the List page and the Template page. A drag is a real touch: long press
 * on the grip, then move. Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
class ReorderMovesTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var keys: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
    }

    @After
    fun tearDown() {
        settings.resetTemplate()
        rule.closeAfterPage(db)
    }

    private fun seed(categories: List<String>, items: Map<String, List<String>>) = runBlocking {
        listId = (lists.create("Zorblax run", categories) as CreateResult.Created).listId
        for ((category, names) in items) for (name in names) {
            val st = lists.store.read(listId)!!
            val categoryId = visibleCategories(st).first { st.categories.getValue(it).name.value == category }
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, categoryId, name) }
        }
    }

    private fun itemOrder(category: String): List<String> = runBlocking {
        val st = lists.store.read(listId)!!
        val id = st.categories.entries.first { it.value.name.value == category }.key
        itemsOf(st, id).map { st.items.getValue(it).name.value }
    }

    private fun categoryOrder(): List<String> = runBlocking {
        val st = lists.store.read(listId)!!
        visibleCategories(st).map { st.categories.getValue(it).name.value }
    }

    private fun showList() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Reorder").performClick()
    }

    private fun rowWith(name: String) =
        rule.onNode(hasAnyDescendant(hasText(name)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    /**
     * The page draws these rows in this order, top to bottom. A TalkBack action works on the rows the page shows, and
     * the page reads a saved move on a background thread, after the database has it.
     */
    private fun waitShown(vararg names: String) = rule.waitUntil(UI_WAIT_MS) {
        val tops = names.map { rule.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        tops == tops.sorted()
    }

    private fun talkBack(name: String, label: String) {
        val action = rowWith(name).fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnIdle { action.action() }
    }

    /** Long press on the grip number [index] (top to bottom), then drag by [dy] pixels in small steps, then lift. */
    private fun dragGrip(index: Int, dy: Float) {
        rule.onAllNodesWithContentDescription("Drag to move")[index].performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            val steps = 12
            repeat(steps) { moveBy(Offset(0f, dy / steps), delayMillis = 16) }
            up()
        }
    }

    /** The distance between two item grips, in pixels. */
    private fun rowStep(): Float {
        val g = rule.onAllNodesWithContentDescription("Drag to move").fetchSemanticsNodes()
        return g[2].boundsInRoot.top - g[1].boundsInRoot.top
    }

    // ---- List page ----

    @Test
    fun `list page TalkBack moves an item down and up`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Tea", "Eggs")))
        showList()
        talkBack("Milk", "Move down")
        rule.waitDb { itemOrder("Dairy") == listOf("Tea", "Milk", "Eggs") }
        waitShown("Tea", "Milk", "Eggs")
        talkBack("Eggs", "Move up")
        rule.waitDb { itemOrder("Dairy") == listOf("Tea", "Eggs", "Milk") }
        waitShown("Tea", "Eggs", "Milk")
        talkBack("Milk", "Move up")
        rule.waitDb { itemOrder("Dairy") == listOf("Tea", "Milk", "Eggs") }
    }

    // A tall screen: all rows stay on screen, so the order that the page shows can be read after each move.
    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h700dp")
    fun `list page TalkBack moves a category down, up and to the top`() {
        seed(listOf("Dairy", "Bakery", "Drinks"), mapOf("Dairy" to listOf("Milk"), "Bakery" to listOf("Rye"), "Drinks" to listOf("Tea")))
        showList()
        talkBack("Dairy", "Move down")
        rule.waitDb { categoryOrder() == listOf("Bakery", "Dairy", "Drinks") }
        waitShown("Bakery", "Dairy", "Drinks")
        talkBack("Drinks", "Move to top")
        rule.waitDb { categoryOrder() == listOf("Drinks", "Bakery", "Dairy") }
        waitShown("Drinks", "Bakery", "Dairy")
        talkBack("Dairy", "Move up")
        rule.waitDb { categoryOrder() == listOf("Drinks", "Dairy", "Bakery") }
    }

    @Test
    fun `list page grip drags an item below the next one`() {
        seed(listOf("Dairy"), mapOf("Dairy" to listOf("Milk", "Tea", "Eggs")))
        showList()
        dragGrip(index = 1, dy = 1.3f * rowStep()) // the grips are: Dairy (category), Milk, Tea, Eggs
        rule.waitDb { itemOrder("Dairy") == listOf("Tea", "Milk", "Eggs") }
    }

    @Test
    fun `list page grip drags a category above the one before it`() {
        seed(listOf("Dairy", "Bakery"), mapOf("Dairy" to listOf("Milk"), "Bakery" to listOf("Rye")))
        showList()
        // The grips, top to bottom: Dairy, Milk, Bakery, Rye.
        dragGrip(index = 2, dy = -2 * rowStep())
        rule.waitDb { categoryOrder() == listOf("Bakery", "Dairy") }
    }

    // ---- Template page ----

    private fun showTemplate() {
        rule.setContent { AppTheme { TemplatePage(settings, onBack = {}) } }
        rule.onNodeWithText("Reorder").performClick()
    }

    @Test
    fun `template grip drags a category up`() {
        showTemplate()
        dragGrip(index = 1, dy = -150f) // second row ("Frozen food") above the first
        rule.waitDb { settings.template().take(2) == listOf("Frozen food", "Toiletries") }
    }

    /** A tall screen and 30 names: the page scrolls, and the third visible row is clear of the edge where a drag scrolls. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h700dp")
    fun `template drag of a row above the first visible one keeps the scroll position`() {
        val names = (1..30).map { "Zone %02d".format(it) }
        settings.saveTemplate(names)
        showTemplate()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Zone 30"))
        rule.waitForIdle()
        val rows = names.mapNotNull { n ->
            rule.onAllNodesWithText(n).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.let { n to it.top }
        }.sortedBy { it.second }
        assertTrue("the page must be scrolled", rows.first().first != names.first())
        // Numbers, not nodes: a node reads its place live, and the place changes during the drag.
        val grips = rule.onAllNodesWithContentDescription("Drag to move").fetchSemanticsNodes().mapIndexed { i, n -> i to n.boundsInRoot.top }
            .sortedBy { it.second }
        val onScreen = rows.map { it.first }
        val moverGrip = grips[3]
        val mover = rows.minBy { kotlin.math.abs(it.second - moverGrip.second) }.first
        val top = rows.first { it.second >= 0f }.first
        val step = grips[4].second - grips[3].second
        dragGrip(index = moverGrip.first, dy = -3.4f * step)
        try { rule.waitDb { settings.template().indexOf(mover) < settings.template().indexOf(top) } } catch (e: AssertionError) {
            throw AssertionError("on=${onScreen.size} top=$top mover=$mover step=$step tops=$grips tmpl=${settings.template().take(8)}")
        }
        rule.waitForIdle()
        // The view stays at its place: the moved row is now on screen, above the row that was at the top.
        val moverTop = rule.onNodeWithText(mover).fetchSemanticsNode().boundsInRoot.top
        val topTop = rule.onNodeWithText(top).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the moved row must stay on screen above the old top row", moverTop >= 0f && moverTop < topTop)
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h700dp")
    fun `list page drag of an item above the first visible one keeps the scroll position`() {
        val names = (1..30).map { "Thing %02d".format(it) }
        seed(listOf("Dairy"), mapOf("Dairy" to names))
        showList()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Thing 30"))
        rule.waitForIdle()
        val rows = names.mapNotNull { n ->
            rule.onAllNodesWithText(n).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.let { n to it.top }
        }.sortedBy { it.second }
        assertTrue("the page must be scrolled", rows.first().first != names.first())
        val grips = rule.onAllNodesWithContentDescription("Drag to move").fetchSemanticsNodes().mapIndexed { i, n -> i to n.boundsInRoot.top }
            .sortedBy { it.second }
        val top = rows[0].first
        val mover = rows[4].first
        val moverGrip = grips.minBy { kotlin.math.abs(it.second - rows[4].second) }
        dragGrip(index = moverGrip.first, dy = -(rows[4].second - rows[0].second) - 20f)
        try { rule.waitDb { itemOrder("Dairy").indexOf(mover) < itemOrder("Dairy").indexOf(top) } } catch (e: AssertionError) {
            throw AssertionError("top=$top mover=$mover grips=$grips rows=${rows.take(6)} order=${itemOrder("Dairy").take(30)}")
        }
        // Right after the drop the page may still show the old order: it reads the saved one on a background thread. A
        // second change, to the old top row's name, shows when the page has read the database after the move.
        val marker = "Marker"
        runBlocking {
            val id = lists.store.read(listId)!!.items.entries.first { it.value.name.value == top }.key
            lists.edit(listId) { s, key -> renameItem(s, key, id, marker) }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(marker).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val moverTop = rule.onNodeWithText(mover).fetchSemanticsNode().boundsInRoot.top
        val topTop = rule.onNodeWithText(marker).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the moved row must stay on screen above the old top row", moverTop >= 0f && moverTop < topTop)
    }
}
