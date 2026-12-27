package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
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
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Long numbers (1,000,000,000,000) at 360 dp and font scale 1: the item name must stay on one line. The label alone is
 * also measured with the maximum, 2^53. Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h640dp")
class ListQuantityLongNumberTest {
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
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
        runBlocking {
            val st = lists.store.read(listId)!!
            val id = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, id, visibleCategories(s).single(), "Milk") }
            lists.edit(listId) { s, key -> setBuyQty(s, key, id, 1_000_000_000_000L) }
            lists.edit(listId) { s, key -> typeStock(s, key, id, 1_000_000_000_000L) }
        }
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    private fun show(inventoryOn: Boolean) {
        settings.inventoryOn = inventoryOn
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    /** The number of lines the text of [node] is laid out in. */
    private fun lines(node: SemanticsNodeInteraction): Int {
        val found = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        return found.single().lineCount
    }

    @Test
    fun `with inventory on and 1000000000000 over 1000000000000, the item name stays on one line`() {
        show(inventoryOn = true)
        assertEquals(1, lines(rule.onNode(hasText("Milk"), useUnmergedTree = true)))
    }

    @Test
    fun `with inventory off and Buy 1000000000000, the item name stays on one line`() {
        show(inventoryOn = false)
        assertEquals(1, lines(rule.onNode(hasText("Milk"), useUnmergedTree = true)))
    }

    /** The text layout of the label alone (the row's own semantics are cleared, so it is measured here). */
    private fun labelLayout(text: String, scale: Float): TextLayoutResult {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                AppTheme { QuantityLabel(text, Modifier.testTag("quantity")) }
            }
        }
        rule.waitForIdle()
        val found = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("quantity").fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found)
        return found.single()
    }

    /** Every character of [text] is in the lines, each line lies inside the label and ends at its right edge, and the label is at most 112 dp wide. */
    private fun assertWhole(text: String, layout: TextLayoutResult) {
        // The drawn text has a zero-width space after the slash: it is left out of the comparison.
        val drawn = layout.layoutInput.text.text
        val shown = (0 until layout.lineCount).joinToString("") { drawn.substring(layout.getLineStart(it), layout.getLineEnd(it)) }
        assertEquals(text, shown.replace("\u200B", ""))
        for (i in 0 until layout.lineCount) {
            assertTrue("line $i starts outside", layout.getLineLeft(i) >= 0f)
            assertTrue("line $i ends outside: ${layout.getLineRight(i)}", layout.getLineRight(i) <= layout.size.width.toFloat() + 0.5f)
            assertTrue("line $i is not at the right: ${layout.getLineRight(i)}", layout.getLineRight(i) >= layout.size.width - 1f)
        }
        assertFalse(layout.didOverflowHeight)
        assertTrue("label too wide: ${layout.size.width}", layout.size.width <= (112 * rule.density.density).toInt())
    }

    @Test
    fun `the stock 2 pow 53 over 2 pow 53 keeps every digit at font scale 1`() {
        val text = "9007199254740992/9007199254740992"
        val layout = labelLayout(text, 1f)
        assertTrue("expected to wrap", layout.lineCount > 1)
        assertWhole(text, layout)
    }

    @Test
    fun `the stock 2 pow 53 over 2 pow 53 keeps every digit at font scale 2`() {
        val text = "9007199254740992/9007199254740992"
        assertWhole(text, labelLayout(text, 2f))
    }

    @Test
    fun `in Reorder mode with inventory on, the name stays on one line with 1000000000000 over 1000000000000`() {
        show(inventoryOn = true)
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Reorder").performClick()
        rule.waitForIdle()
        assertEquals(1, lines(rule.onNode(hasText("Milk"), useUnmergedTree = true)))
    }
}
