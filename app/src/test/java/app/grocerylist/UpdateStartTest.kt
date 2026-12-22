package app.grocerylist

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.update.Release
import java.io.File
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateStartTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>() as GroceryApp
    private val dates get() = app.getSharedPreferences("updates", Context.MODE_PRIVATE).all
    private var calls = 0

    private fun start(until: String, answer: suspend () -> Release? = { null }): ActivityScenario<MainActivity> {
        app.updates.fetch = { calls++; answer() }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(5_000) { rule.onAllNodesWithText(until).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        return scenario
    }

    private fun ActivityScenario<MainActivity>.leaveAndReturn() {
        moveToState(Lifecycle.State.CREATED)
        moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    private fun aDayPasses() = app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
        .putLong("lastCheckEpochMs", System.currentTimeMillis() - 25 * 60 * 60 * 1000).commit()

    @Test
    fun `opening the app again checks once a day, also from the background or a restored activity`() {
        app.settings.firstStartDone = true
        app.settings.autoUpdateOn = true
        val scenario = start("No lists yet. Tap New list, or import a file.")
        rule.waitUntil(5_000) { calls == 1 }
        scenario.leaveAndReturn()
        assertEquals(1, calls)
        aDayPasses()
        scenario.leaveAndReturn()
        rule.waitUntil(5_000) { calls == 2 }
        // Android restores the saved state after it ended the process: this must not count as already checked.
        aDayPasses()
        scenario.recreate()
        // Looking for a node lets the new page compose.
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty() && calls == 3 }
    }

    @Test
    fun `a check that still runs is not started a second time`() {
        app.settings.firstStartDone = true
        app.settings.autoUpdateOn = true
        val scenario = start("No lists yet. Tap New list, or import a file.") { awaitCancellation() }
        rule.waitUntil(5_000) { calls == 1 }
        scenario.leaveAndReturn()
        scenario.recreate()
        rule.waitForIdle()
        assertEquals(1, calls)
    }

    @Test
    fun `a first start, with the welcome, makes no request and stores nothing`() {
        start("Welcome")
        assertEquals(0, calls)
        assertTrue(dates.isEmpty())
    }

    @Test
    fun `a later start with the switch off makes no request`() {
        app.settings.firstStartDone = true
        start("No lists yet. Tap New list, or import a file.")
        assertEquals(0, calls)
        assertEquals(setOf("lastReminderEpochMs"), dates.keys)
    }

    @Test
    fun `a start with the switch on checks once`() {
        app.settings.firstStartDone = true
        app.settings.autoUpdateOn = true
        start("No lists yet. Tap New list, or import a file.")
        rule.waitUntil(5_000) { calls == 1 }
    }

    /** The relay code is in the sources but not in use: no page, start-up or worker may reach it. */
    @Test
    fun `nothing outside relay and sync uses the relay client`() {
        val root = File("src/main/java/app/grocerylist")
        val sources = root.walk().filter { it.extension == "kt" }
            .filter { it.relativeTo(root).invariantSeparatorsPath.substringBefore('/') !in setOf("relay", "sync") }.toList()
        assertTrue(sources.size > 10)
        assertEquals(emptyList<File>(), sources.filter { s -> s.readText().let { "RelayClient" in it || "app.grocerylist.relay" in it } })
    }
}
