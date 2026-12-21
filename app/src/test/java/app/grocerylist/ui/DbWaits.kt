package app.grocerylist.ui

import androidx.compose.ui.test.junit4.ComposeContentTestRule

/**
 * Waits for a condition that reads the database. A page's writes run on the main looper, which in a test runs only
 * while the test is idle, so this waits for idle between checks (a plain waitUntil never sees the write).
 */
fun ComposeContentTestRule.waitDb(timeoutMillis: Long = 5_000, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMillis
    while (!cond() && System.currentTimeMillis() < end) {
        waitForIdle()
        Thread.sleep(20)
    }
    org.junit.Assert.assertTrue("database condition not reached", cond())
}
