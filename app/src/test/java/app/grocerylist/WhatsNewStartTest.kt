package app.grocerylist

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.InviteLink
import app.grocerylist.ui.UI_WAIT_MS
import app.grocerylist.update.Release
import app.grocerylist.update.UpdateChecker
import app.grocerylist.update.WhatsNew
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WhatsNewStartTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Context>() as GroceryApp
    private val prefs get() = app.getSharedPreferences("whats_new", Context.MODE_PRIVATE)
    private val title get() = app.getString(R.string.whats_new_title, UpdateChecker.currentVersion(app))

    private fun installed(updated: Boolean) = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).run {
        firstInstallTime = 1
        lastUpdateTime = if (updated) 2 else 1
    }

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size
    private fun await(text: String) = rule.waitUntil(UI_WAIT_MS) { count(text) > 0 }

    private fun launch(updated: Boolean = true, seen: Long? = 100, welcomed: Boolean = true, intent: Intent? = null): ActivityScenario<MainActivity> {
        installed(updated)
        seen?.let { prefs.edit().putLong("versionCode", it).commit() }
        PhoneSettings(app).apply { firstStartDone = welcomed; autoUpdateOn = false }
        return if (intent == null) ActivityScenario.launch(MainActivity::class.java) else ActivityScenario.launch(intent)
    }

    private fun code() = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode

    @Test
    fun `after an update the notes show once, also over a rotation`() {
        launch().use { scenario ->
            await(title)
            scenario.recreate()
            await(title)
            await("Share a list with up to 8 members")
            rule.onNode(hasText(app.getString(R.string.whats_new_ok))).performClick()
            rule.waitForIdle()
            assertEquals(0, count(title))
            assertEquals(code(), prefs.getLong("versionCode", 0))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await(app.getString(R.string.lists_settings))
            assertEquals(0, count(title))
        }
    }

    @Test
    fun `an update from 0_1_0 or 0_2_0, with nothing stored, shows them`() {
        launch(seen = null).use { await(title) }
    }

    @Test
    fun `a new installation shows nothing and stores the version`() {
        launch(updated = false, seen = null, welcomed = false).use {
            await(app.getString(R.string.welcome_title))
            assertEquals(0, count(title))
            assertEquals(code(), prefs.getLong("versionCode", 0))
        }
    }

    @Test
    fun `a link that arrives is not covered`() {
        val link = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(InviteLink.PREFIX + "invented-link-text"))
        launch(intent = link).use { scenario ->
            await(app.getString(R.string.join_title))
            rule.waitForIdle()
            assertEquals(0, count(title))
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            await(title)
        }
    }

    @Test
    fun `an update offer waits until the notes are closed`() {
        app.updates.offered = Release("v9.0.0", "https://example.org/r", "")
        launch().use {
            await(title)
            assertEquals(0, count(app.getString(R.string.update_title)))
            rule.onNode(hasText(app.getString(R.string.whats_new_ok))).performClick()
            await(app.getString(R.string.update_title))
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "it")
    fun `Italian phones get the Italian text`() {
        installed(true)
        prefs.edit().putLong("versionCode", 100).commit()
        assertEquals(true, WhatsNew.atStart(app, welcomed = true).last().text.startsWith("Condividi"))
    }
}
