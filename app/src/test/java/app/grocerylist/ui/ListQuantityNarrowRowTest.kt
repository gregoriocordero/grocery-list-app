package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * At 320 dp: "100/100" is on one line at font scale 2, "1000/1000" at font scale 1. The name keeps at least 80 dp and the chevron (or the grip in Reorder mode) keeps its size,
 * also with the longest numbers. Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp")
class ListQuantityNarrowRowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    /** Adds "Milk" with the buy number [buy] and [stock] in stock, then shows the List page at font scale 2. */
    private fun showMilk(buy: Long, stock: Long, reorder: Boolean = false) {
        runBlocking {
            val st = lists.store.read(listId)!!
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, visibleCategories(s).single(), "Milk") }
            lists.edit(listId) { s, key -> setBuyQty(s, key, id, buy) }
            lists.edit(listId) { s, key -> typeStock(s, key, id, stock) }
        }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Milk"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        if (reorder) enterReorder()
    }

    private fun enterReorder() {
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Reorder").performClick()
        rule.waitForIdle()
    }

    private fun linesOf(node: SemanticsNodeInteraction): Int {
        val found = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        return found.single().lineCount
    }

    /**
     * The one line is as wide as the label, so end alignment does not move it. Only the line's width is checked: the
     * semantics layout of a one-line text is built at the full 112 dp. Compose's didOverflowWidth is true for that reason.
     */
    private fun assertFillsLabel(layout: TextLayoutResult) {
        assertEquals(layout.size.width.toFloat(), layout.getLineRight(0) - layout.getLineLeft(0), 1f)
        assertFalse(layout.didOverflowHeight)
    }

    private fun labelLayout(text: String, scale: Float, modifier: Modifier = Modifier): TextLayoutResult {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                AppTheme { QuantityLabel(text, modifier.testTag("quantity")) }
            }
        }
        rule.waitForIdle()
        val found = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("quantity").fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        return found.single()
    }

    /** With the 8 dp start padding of the row: [buy] and the slash on the first line, all of [stock] on the second. */
    private fun assertBreaksAfterSlash(buy: String, stock: String, scale: Float) {
        val layout = labelLayout("$buy/$stock", scale, Modifier.padding(start = 8.dp))
        val drawn = layout.layoutInput.text.text
        val lines = (0 until layout.lineCount).map { drawn.substring(layout.getLineStart(it), layout.getLineEnd(it)).replace("\u200B", "") }
        assertEquals(listOf("$buy/", stock), lines)
    }

    @Test
    fun `1000000 over 1000000 at font scale 1 breaks after the slash`() = assertBreaksAfterSlash("1000000", "1000000", 1f)

    @Test
    fun `500 over 1000 at 320 dp and font scale 2 breaks after the slash`() = assertBreaksAfterSlash("500", "1000", 2f)

    private fun dp(value: Float): Float = value * rule.density.density

    @Test
    fun `100 over 100 is on one line at 320 dp and font scale 2`() {
        val layout = labelLayout("100/100", 2f)
        assertEquals(1, layout.lineCount)
        assertFillsLabel(layout)
    }

    @Test
    fun `1000 over 1000 is on one line at font scale 1`() {
        val layout = labelLayout("1000/1000", 1f)
        assertEquals(1, layout.lineCount)
        assertFillsLabel(layout)
    }

    @Test
    fun `at 320 dp and font scale 2 with 1000000000000 over 1000000000000 the name keeps 80 dp and the chevron its place`() {
        showMilk(1_000_000_000_000L, 1_000_000_000_000L)
        assertEquals(1, linesOf(rule.onNode(hasText("Milk"), useUnmergedTree = true)))
        assertNameAndChevron(1_000_000_000_000L, 1_000_000_000_000L)
    }

    @Test
    fun `at 320 dp and font scale 2 with 2 pow 53 over 2 pow 53 the name keeps 80 dp and the chevron its place`() {
        showMilk(9_007_199_254_740_992L, 9_007_199_254_740_992L)
        assertEquals(1, linesOf(rule.onNode(hasText("Milk"), useUnmergedTree = true)))
        assertNameAndChevron(9_007_199_254_740_992L, 9_007_199_254_740_992L)
    }

    /** The heights of "Milk" (one line) and of the quantity label on the real row. */
    private fun heights(buy: Long, stock: Long): Pair<Float, Float> {
        val name = rule.onNode(hasText("Milk"), useUnmergedTree = true)
        assertEquals(1, linesOf(name))
        val label = rule.onNode(hasContentDescription("$buy to buy, $stock in stock"), useUnmergedTree = true)
        return name.fetchSemanticsNode().boundsInRoot.height to label.fetchSemanticsNode().boundsInRoot.height
    }

    @Test
    fun `on the row at 320 dp and font scale 2, 100 over 100 is on one line and stays next to the chevron`() {
        showMilk(100L, 100L)
        val (name, label) = heights(100L, 100L)
        assertTrue("label wrapped: $label px, name line $name px", label < name * 1.5f)
        val row = rule.onNodeWithText("Milk").fetchSemanticsNode().boundsInRoot
        val bounds = rule.onNode(hasContentDescription("100 to buy, 100 in stock"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        // 4 dp padding and the 20 dp chevron.
        assertEquals(dp(24f), row.right - bounds.right, 1f)
    }

    @Test
    fun `on the row at 320 dp and font scale 2, 2 pow 53 in stock wraps instead of being cut off`() {
        showMilk(9_007_199_254_740_992L, 9_007_199_254_740_992L)
        val (name, label) = heights(9_007_199_254_740_992L, 9_007_199_254_740_992L)
        assertTrue("label on one line: $label px, name line $name px", label > name * 1.5f)
    }

    /** Normal mode: the name is at least 80 dp, the label at most 112 dp, and at least 24 dp (chevron and its padding) lie after the label. */
    private fun assertNameAndChevron(buy: Long, stock: Long) {
        val name = rule.onNode(hasText("Milk"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("name ${name.width} dp", name.width >= dp(80f))
        val label = rule.onNode(hasContentDescription("$buy to buy, $stock in stock"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("label ${label.width} dp", label.width <= dp(112f) + 0.5f)
        val row = rule.onNodeWithText("Milk").fetchSemanticsNode().boundsInRoot
        assertTrue("chevron has no room: ${row.right - label.right} dp", row.right - label.right >= dp(24f) - 0.5f)
    }

    @Test
    fun `in Reorder mode at 320 dp and font scale 2 the name keeps 80 dp and the grip its size`() {
        showMilk(9_007_199_254_740_992L, 9_007_199_254_740_992L, reorder = true)
        val name = rule.onNode(hasText("Milk"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("name ${name.width} dp", name.width >= dp(80f))
        val label = rule.onNode(hasContentDescription("9007199254740992 to buy, 9007199254740992 in stock"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val grip = rule.onAllNodesWithContentDescription("Drag to move", useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .single { it.top <= name.center.y && it.bottom >= name.center.y }
        assertTrue("grip ${grip.width} dp", grip.width >= dp(48f))
        assertTrue("grip overlaps the label", grip.left >= label.right - 0.5f)
    }
}
