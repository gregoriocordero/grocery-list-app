package app.grocerylist.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.GroceryApp
import app.grocerylist.data.PhoneSettings
import app.grocerylist.update.Release
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class UpdateUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>() as GroceryApp
    private val settings = PhoneSettings(app)
    private val link = "https://github.com/gregoriocordero/grocery-list-app/releases/download/v9.0.0/a.apk"
    private var calls = 0

    private fun show(answer: suspend () -> Release?) {
        app.updates.fetch = { calls++; answer() }
        rule.setContent {
            AppTheme {
                SettingsPage(settings, app.lists, onBack = {}, onNavigate = {}, onShowTour = {})
                UpdateDialogs(app.updates)
            }
        }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    private fun waitForToast(text: String) = rule.waitUntil(UI_WAIT_MS) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        ShadowToast.getTextOfLatestToast() == text
    }

    private fun waitForText(text: String) = rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `the switch is off by default, keeps the setting and makes no request`() {
        show { null }
        val row = rule.onNodeWithText("Check for updates automatically")
        row.performScrollTo().assertIsOff()
        row.performClick().assertIsOn()
        rule.waitUntil(UI_WAIT_MS) { settings.autoUpdateOn }
        assertEquals(0, calls)
    }

    @Test
    fun `a check says it runs, a second tap does nothing, and the latest version is reported`() {
        val answer = CompletableDeferred<Release?>()
        show { answer.await() }
        tap("Check for updates")
        rule.onNodeWithText("Checking…").assertIsDisplayed()
        tap("Check for updates")
        assertEquals(1, calls)
        answer.complete(null)
        waitForToast("You have the latest version")
        rule.onNodeWithText("Checking…").assertDoesNotExist()
    }

    @Test
    fun `a failed check says so`() {
        show { throw IOException("offline") }
        tap("Check for updates")
        waitForToast("Could not check for updates. Check your connection.")
    }

    @Test
    fun `a newer version is offered and Download opens the browser`() {
        show { Release("v9.0.0", "Invented notes", link) }
        tap("Check for updates")
        waitForText("Update available")
        rule.onNodeWithText("Version 9.0.0 is available. You have 0.3.5.").assertIsDisplayed()
        rule.onNodeWithText("Your data stays on the phone. The update keeps it.").assertIsDisplayed()
        rule.onNodeWithText("Invented notes").assertIsDisplayed()
        rule.onNodeWithText("Download").performClick()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(link, intent.dataString)
    }

    @Test
    fun `Later closes the offer and hides that version`() {
        show { Release("v9.0.0", "", link) }
        tap("Check for updates")
        waitForText("Update available")
        rule.onNodeWithText("Later").performClick()
        rule.onNodeWithText("Update available").assertDoesNotExist()
        assertEquals("v9.0.0", app.getSharedPreferences("updates", Context.MODE_PRIVATE).getString("skippedVersion", null))
    }

    @Test
    fun `without a browser the releases row says so and nothing crashes`() {
        shadowOf(app).checkActivities(true)
        show { null }
        tap("Releases")
        waitForToast("No browser on this phone can open the page.")
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(0, calls)
    }
}
