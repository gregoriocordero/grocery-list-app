package app.grocerylist

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import app.grocerylist.ui.UI_WAIT_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SmallFixesTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<GroceryApp>()

    private fun launch(): ActivityScenario<MainActivity> {
        PhoneSettings(app).apply { firstStartDone = true; autoUpdateOn = false }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription(app.getString(R.string.lists_settings))).fetchSemanticsNodes().isNotEmpty() }
        return scenario
    }

    @Test
    fun `an open tour survives rotation`() {
        launch().use { scenario ->
            rule.onNode(hasContentDescription(app.getString(R.string.help_open))).performClick()
            rule.waitForIdle()
            rule.onNode(hasTestTag("tour-card")).assertExists()
            scenario.recreate()
            rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription(app.getString(R.string.lists_settings))).fetchSemanticsNodes().isNotEmpty() }
            rule.waitForIdle()
            rule.onNode(hasTestTag("tour-card")).assertExists()
        }
    }

    @Test
    fun `a start without saved state forgets the typed move code and message`() {
        launch().use {
            app.moveTools.typedCode.value = "ABCD2345"
            app.moveTools.inGate.message.value = R.string.move_in_refused
            app.moveTools.outGate.message.value = R.string.move_in_refused
        }
        launch().use {
            assertEquals("", app.moveTools.typedCode.value)
            assertNull(app.moveTools.inGate.message.value)
            assertNull(app.moveTools.outGate.message.value)
        }
    }
}
