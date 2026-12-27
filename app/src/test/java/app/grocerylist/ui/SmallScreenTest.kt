package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.grocerylist.R
import app.grocerylist.data.PhoneSettings
import app.grocerylist.sync.Join
import app.grocerylist.sync.freshPhone
import app.grocerylist.ui.components.CodeField
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.TopBarBack
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sharing pages at 320 dp with font scale 2, in Italian (the longest texts). Invented names only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w320dp-h640dp")
class SmallScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun s(id: Int) = rule.activity.getString(id)

    private fun large(page: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) { AppTheme { page() } }
        }
        rule.waitForIdle()
    }

    private fun gestureBar() {
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAV_PX)).build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
        }
        rule.waitForIdle()
    }

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single()
    }

    private fun assertWhole(text: String) {
        val l = layout(text)
        assertFalse("cut: $text", (0 until l.lineCount).any { l.isLineEllipsized(it) } || l.didOverflowHeight)
        for (i in 0 until l.lineCount - 1) {
            val end = l.getLineEnd(i)
            assertTrue("word broken: $text", text[end - 1] == ' ' || text[end] == ' ')
        }
    }

    private fun assertLastAboveTheGestureBar(last: Int) {
        gestureBar()
        rule.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        val bottom = rule.onNodeWithTextId(last).fetchSemanticsNode().boundsInRoot.bottom
        val limit = rule.onRoot().fetchSemanticsNode().boundsInRoot.bottom - NAV_PX
        assertTrue("under the gesture bar: $bottom > $limit", bottom <= limit)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithTextId(id: Int) = onNode(hasText(s(id)))

    @Test
    fun `the titles of the sharing pages are shown whole`() {
        val titles = listOf(R.string.join_title, R.string.move_in_title, R.string.move_out_title, R.string.share_title)
        val title = androidx.compose.runtime.mutableStateOf(titles[0])
        large { TopBarBack(s(title.value), {}, trailing = { HelpButton({}) }) }
        for (id in titles) {
            title.value = id
            rule.waitForIdle()
            assertWhole(s(id))
        }
    }

    @Test
    fun `the labels of the code fields do not break inside a word`() {
        val labels = listOf(R.string.move_in_type_label, R.string.share_code_label)
        val label = androidx.compose.runtime.mutableStateOf(labels[0])
        // The pages give the field 24 dp on each side.
        large { Box(Modifier.padding(horizontal = 24.dp)) { CodeField("", {}, s(label.value)) } }
        for (id in labels) {
            label.value = id
            rule.waitForIdle()
            assertWhole(s(id))
        }
    }

    @Test
    fun `a notice of the Share page is shown whole, in view and announced`() {
        val world = ShareWorld(tmp.root)
        val tools = world.tools(world.c.creatorPhone)
        large { SharePage(world.c.listId, tools, onBack = {}) }
        rule.awaitShareLoaded(s(R.string.share_loading))
        val name = "Ottavia Bellacanzone della Valle Serena!"
        tools.work(world.c.listId).notice.value = Notice.named(R.string.share_approved_waiting, name)
        rule.waitForIdle()
        val text = rule.activity.getString(R.string.share_approved_waiting, name)
        rule.awaitNode(hasText(text)).assertIsDisplayed()
        assertWhole(text)
        rule.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertExists()
    }

    @Test
    fun `the Share page keeps its last button above the gesture bar`() {
        val world = ShareWorld(tmp.root)
        val tools = world.tools(world.c.phones[1])
        large { SharePage(world.c.listId, tools, onBack = {}) }
        rule.awaitShareLoaded(s(R.string.share_loading))
        assertLastAboveTheGestureBar(R.string.share_relays_open)
    }

    @Test
    fun `a request keeps the words of its buttons whole`() {
        val world = ShareWorld(tmp.root)
        world.joiner(world.invite().link, "Dana")
        val tools = world.tools(world.c.creatorPhone)
        large { SharePage(world.c.listId, tools, onBack = {}) }
        rule.awaitShareLoaded(s(R.string.share_loading))
        rule.waitDb { rule.count("Dana") > 0 }
        rule.onNodeWithTextId(R.string.share_approve).performScrollTo()
        assertWhole(s(R.string.share_approve))
        assertWhole(s(R.string.share_hide))
        assertWhole("Dana")
    }

    @Test
    fun `the Join page keeps its last button above the gesture bar`() {
        val world = ShareWorld(tmp.root)
        val p = world.c.freshPhone(tmp.newFolder("joiner"), world.relays, 70)
        val runs = JoinRuns(Join(p.store, p.keys, p.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { 0L })
        runs.arrive(world.invite().link)
        large { JoinPage(null, runs, onBack = {}, onOpenList = {}) }
        rule.awaitNode(hasText(s(R.string.join_request)))
        assertLastAboveTheGestureBar(R.string.cancel)
    }

    @Test
    fun `the Settings page with the relays keeps its last row above the gesture bar`() {
        val settings = PhoneSettings(rule.activity)
        large { SettingsPage(settings, emptyLists(rule.activity), onBack = {}, onNavigate = {}, onShowTour = {}) }
        assertLastAboveTheGestureBar(R.string.settings_licences)
    }

    private companion object {
        const val NAV_PX = 150
    }
}
