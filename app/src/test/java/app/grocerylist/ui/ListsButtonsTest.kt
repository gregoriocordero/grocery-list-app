package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.sync.Join
import app.grocerylist.sync.Sync
import app.grocerylist.sync.NetRelays
import app.grocerylist.relay.RelayClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The four buttons of the Lists page are all shown, and no label is cut, at 320 dp and font scale 2.0. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-w320dp-h640dp")
// Real text measuring: the Lists page decides from the width of each label.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListsButtonsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun showPage(context: Context) {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val lists = Lists(ListStore(db), KeyFile(read = { null }, write = {}))
        val settings = PhoneSettings(context).also { it.firstStartDone = true }
        val now = 1_800_000_000L
        val sync = Sync(ListStore(db), KeyFile(read = { null }, write = {}), NetRelays(RelayClient()), { now })
        val joins = JoinRuns(Join(ListStore(db), KeyFile(read = { null }, write = {}), sync, { now }), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf("nos.lol") }, { now })
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                AppTheme { ListsPage(lists, settings, onNavigate = {}, joins = joins) }
            }
        }
    }

    @Test
    fun `the four buttons are shown full width and no word breaks at font scale 2 in Italian`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        showPage(context)
        rule.waitForIdle()
        for (id in listOf(R.string.lists_new, R.string.lists_join, R.string.lists_import, R.string.lists_settings)) {
            val label = context.getString(id)
            rule.onNodeWithText(label).assertIsDisplayed()
            // Full width: the labels have the whole row, not a sixth of a 320 dp screen.
            assertTrue("$label: button too narrow", rule.onNode(androidx.compose.ui.test.hasText(label) and hasClickAction()).fetchSemanticsNode().size.width >= 250)
            val button = rule.onNode(androidx.compose.ui.test.hasText(label) and hasClickAction()).fetchSemanticsNode().boundsInRoot
            val text = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$label is cut: text $text in button $button", button.left <= text.left && text.right <= button.right && button.top <= text.top && text.bottom <= button.bottom)
            // No word is broken across lines: every line starts and ends at a word boundary of the label.
            val found = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(found)
            val layout = found.first()
            for (line in 0 until layout.lineCount) {
                val start = layout.getLineStart(line)
                val end = layout.getLineEnd(line)
                assertTrue("$label: line ${line + 1} starts inside a word", start == 0 || label[start - 1] == ' ')
                assertTrue("$label: line ${line + 1} ends inside a word", end == label.length || label[end - 1] == ' ' || label[end] == ' ')
            }
        }
    }
}
