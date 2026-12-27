package app.grocerylist

import app.grocerylist.ui.UI_WAIT_MS
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.InviteLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The first open fails (the Start page), "Try again" works: the waiting link reaches the join objects once, whichever attempt opened the gate. Invented link text. */
@RunWith(RobolectricTestRunner::class)
class LinkAfterRetryTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<GroceryApp>()
    private val dbPath get() = app.getDatabasePath("lists.db")

    @After
    fun tearDown() {
        dbPath.deleteRecursively()
    }

    private fun idle(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!what() && System.currentTimeMillis() < end) { idle(50); Thread.sleep(20) }
    }

    @Test
    fun `a link that waited through a failed open arrives once after Try again`() {
        dbPath.parentFile!!.mkdirs()
        dbPath.mkdirs() // a directory where the file goes: the open cannot work
        val view = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(InviteLink.PREFIX + "invented-link-text"))
        ActivityScenario.launch<MainActivity>(view).use {
            val tryAgain = app.getString(R.string.start_try_again)
            waitFor { rule.onAllNodesWithText(tryAgain).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, app.joinRuns.arrivals.value)
            dbPath.deleteRecursively()
            rule.onNodeWithText(tryAgain).performClick()
            rule.waitForIdle()
            rule.waitUntil(UI_WAIT_MS) { app.joinRuns.arrivals.value >= 1 }
            idle(1_000)
            assertEquals(1, app.joinRuns.arrivals.value)
        }
    }
}
