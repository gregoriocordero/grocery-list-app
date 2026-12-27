package app.grocerylist

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import app.grocerylist.ui.UI_WAIT_MS
import androidx.compose.ui.test.SemanticsMatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the new phone's Move page holds in memory survives a rebuilt activity, and ends when the move or the page does. */
@RunWith(RobolectricTestRunner::class)
class MainActivityMoveTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<GroceryApp>()
    private fun s(id: Int) = app.getString(id)
    private fun await(m: SemanticsMatcher): SemanticsNodeInteraction {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        return rule.onNode(m)
    }
    private fun tap(id: Int, scroll: Boolean = id != R.string.move_in_show) {
        val node = await(hasText(s(id)))
        if (scroll) node.performScrollTo()
        node.performClick()
        rule.waitForIdle()
    }
    private fun openSettings() {
        await(hasContentDescription(s(R.string.lists_settings))).performClick()
        rule.waitForIdle()
    }
    private fun field(): SemanticsNodeInteraction = await(hasSetTextAction())
    private fun qr() = await(hasContentDescription(s(R.string.move_in_qr_desc)))

    @Test
    fun `rotation keeps the QR code and the typed code, a stop leaves nothing behind`() {
        PhoneSettings(app).apply { firstStartDone = true; autoUpdateOn = false }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openSettings()
            tap(R.string.settings_move_in)
            tap(R.string.move_in_show)
            qr()
            scenario.recreate()
            qr()
            field().performScrollTo().performTextInput("ABCD2345")
            val before = field().fetchSemanticsNode().config
            scenario.recreate()
            assertEquals(before[androidx.compose.ui.semantics.SemanticsProperties.EditableText], field().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText])
            tap(R.string.move_in_stop)
            rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(s(R.string.move_in_stopped_receiving))).fetchSemanticsNodes().isNotEmpty() }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
            tap(R.string.settings_move_in)
            await(hasText(s(R.string.move_in_show)))
            assertEquals(0, rule.onAllNodes(hasText(s(R.string.move_in_stopped_receiving))).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `a half typed code is gone after the page was left`() {
        PhoneSettings(app).apply { firstStartDone = true; autoUpdateOn = false }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openSettings()
            tap(R.string.settings_move_in)
            tap(R.string.move_in_show)
            field().performScrollTo().performTextInput("ABCD2345")
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
            tap(R.string.settings_move_in)
            qr()
            assertEquals("", field().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
        }
    }
}
