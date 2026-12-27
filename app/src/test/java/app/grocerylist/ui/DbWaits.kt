package app.grocerylist.ui

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.room.RoomDatabase
import androidx.test.ext.junit.rules.ActivityScenarioRule
import app.grocerylist.GroceryApp
import kotlinx.coroutines.job

/** The one limit for a wait on a screen or the database: a loaded computer needs far longer than an idle one, and a pass returns at once. */
const val UI_WAIT_MS = 30_000L

/**
 * Waits for a condition that reads the database. A page's writes run on the main looper, which in a test runs only
 * while the test is idle, so this waits for idle between checks (a plain waitUntil never sees the write).
 */
fun ComposeContentTestRule.waitDb(timeoutMillis: Long = UI_WAIT_MS, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMillis
    while (!cond() && System.currentTimeMillis() < end) {
        waitForIdle()
        Thread.sleep(20)
    }
    org.junit.Assert.assertTrue("database condition not reached", cond())
}

/**
 * Waits until no save in `GroceryApp.writes` is still running. Pages that use their own rememberCoroutineScope are
 * not covered. A check that a tap changed nothing, or wrote only once, needs this: idle alone does not cover the
 * database thread.
 */
fun ComposeContentTestRule.waitWrites() {
    waitForIdle()
    val app = ApplicationProvider.getApplicationContext<GroceryApp>()
    waitDb { app.writes.coroutineContext.job.children.none() }
}

/**
 * For the end of a page test: ends the activity, so the page stops reading, and only then closes [db]. Room throws
 * when a database is closed under a read. A read that has started cannot be cancelled: the empty transaction waits
 * for it.
 */
fun ComposeContentTestRule.closeAfterPage(db: RoomDatabase) {
    ((this as AndroidComposeTestRule<*, *>).activityRule as ActivityScenarioRule<*>).scenario.moveToState(Lifecycle.State.DESTROYED)
    waitForIdle()
    db.runInTransaction {}
    db.close()
}
