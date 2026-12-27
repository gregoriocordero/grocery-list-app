package app.grocerylist.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The buttons at the bottom of the Lists and List pages never break inside a word, at any width and font size. */
abstract class ButtonRowChecks(
    private val first: Pair<String, String>,
    private val second: Pair<String, String>,
    /** False where the first pair is too long for one line: then each button has a row. */
    private val firstSideBySide: Boolean = true,
) {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var width by mutableStateOf(411)
    private var scale by mutableStateOf(1f)

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun show(page: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                Box(Modifier.requiredWidth(width.dp).fillMaxHeight()) { AppTheme { page() } }
            }
        }
    }

    private fun bounds(text: String): Rect = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun brokenWords(text: String): Boolean {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val layout = results.single()
        return (0 until layout.lineCount - 1).any {
            val end = layout.getLineEnd(it)
            text[end - 1] != ' ' && text[end] != ' '
        }
    }

    private fun check(buttons: Pair<String, String>) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(buttons.first)).fetchSemanticsNodes().isNotEmpty() }
        if (buttons != first || firstSideBySide) assertTrue("not side by side at 411 dp, 1.0", bounds(buttons.first).right <= bounds(buttons.second).left)
        val failures = mutableListOf<String>()
        for (w in listOf(320, 360, 411)) for (s in listOf(1f, 1.15f, 1.3f, 2f)) {
            width = w
            scale = s
            rule.waitForIdle()
            listOf(buttons.first, buttons.second).filter { brokenWords(it) }.forEach { failures += "$it at $w dp, $s" }
            // TalkBack reads by position: the first stays left of or above the second.
            val a = bounds(buttons.first)
            val b = bounds(buttons.second)
            assertTrue("order at $w dp, $s", a.right <= b.left || a.bottom <= b.top)
        }
        assertTrue("word broken: $failures", failures.isEmpty())
    }

    @Test
    fun `the Lists buttons keep their words whole`() {
        runBlocking { lists.create("Garden", emptyList()) }
        show { ListsPage(lists, settings, onNavigate = {}) }
        check(first)
    }

    @Test
    fun `the List buttons keep their words whole and the last row stays reachable`() {
        val id = runBlocking {
            val id = (lists.create("Garden", listOf("Fruit")) as CreateResult.Created).listId
            val category = lists.store.read(id)!!.categories.keys.single()
            for (n in 1..30) {
                lists.edit(id) { x, key -> addItem(x, key, Ids.next(x.categories.keys + x.items.keys + x.deletedItems), category, "Item $n") }
            }
            id
        }
        show { ListPage(id, lists, settings, onBack = {}, onNavigate = {}) }
        check(second)
        width = 320
        scale = 2f
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Item 30"))
        rule.onNodeWithText("Item 30").assertIsDisplayed()
        assertTrue(bounds("Item 30").bottom <= bounds(second.first).top)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ButtonRowTest : ButtonRowChecks("Join a list" to "Import file", "Add category" to "Add item")

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w411dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ButtonRowItalianTest : ButtonRowChecks("Partecipa a una lista" to "Importa file", "Aggiungi categoria" to "Aggiungi elemento", firstSideBySide = false)
