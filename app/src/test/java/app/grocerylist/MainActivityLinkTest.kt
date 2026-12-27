package app.grocerylist

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.grocerylist.ui.UI_WAIT_MS
import app.grocerylist.messages.InviteLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The invitation link is taken out of the intent, also after a recreate and in a restored activity. Invented link text. */
@RunWith(RobolectricTestRunner::class)
class MainActivityLinkTest {
    // The gate is a composition. Without the rule it runs on Compose's process-wide main dispatcher, which an earlier test
    // that launched an activity can leave stuck: then the gate never starts and the link waits for ever.
    @get:Rule val rule = createEmptyComposeRule()
    private val text = InviteLink.PREFIX + "invented-link-text"
    private fun view() = Intent(androidx.test.core.app.ApplicationProvider.getApplicationContext<GroceryApp>(), MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(text))

    private fun arrivals() = (androidx.test.core.app.ApplicationProvider.getApplicationContext<GroceryApp>()).joinRuns.arrivals.value

    /** The link waits until the database is open (the gate), which happens off the main thread: wait for it. */
    private fun waitForArrivals(n: Int) = rule.waitUntil(UI_WAIT_MS) { arrivals() == n }

    @Test
    fun theLinkIsTakenOnceAndLeavesTheIntentAlsoAfterARecreate() {
        ActivityScenario.launch<MainActivity>(view()).use { scenario ->
            scenario.onActivity { assertNull(it.intent.data) }
            waitForArrivals(1)
            assertEquals(1, arrivals())
            scenario.recreate()
            scenario.onActivity { assertNull(it.intent.data) }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            assertEquals(1, arrivals())
        }
    }

    @Test
    fun aRebuildBeforeTheDatabaseIsOpenKeepsTheLinkAndArrivesItOnce() {
        ActivityScenario.launch<MainActivity>(view()).use { scenario ->
            scenario.recreate()
            waitForArrivals(1)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            assertEquals(1, arrivals())
        }
    }

    @Test
    fun aRestoredActivityDoesNotTakeTheLinkAgainAndClearsIt() {
        val activity = Robolectric.buildActivity(MainActivity::class.java, view()).create(Bundle()).get()
        assertNull(activity.intent.data)
        assertEquals(0, arrivals())
    }
}
