package app.grocerylist

import app.grocerylist.ui.UI_WAIT_MS
import android.content.Context
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.update.Release
import app.grocerylist.relay.Filter
import app.grocerylist.relay.QueryLimits
import app.grocerylist.relay.RelayClient
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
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
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(until).fetchSemanticsNodes().isNotEmpty() }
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
        rule.waitUntil(UI_WAIT_MS) { calls == 1 }
        scenario.leaveAndReturn()
        assertEquals(1, calls)
        aDayPasses()
        scenario.leaveAndReturn()
        rule.waitUntil(UI_WAIT_MS) { calls == 2 }
        // Android restores the saved state after it ended the process: this must not count as already checked.
        aDayPasses()
        scenario.recreate()
        // Looking for a node lets the new page compose.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() && calls == 3 }
    }

    @Test
    fun `a check that still runs is not started a second time`() {
        app.settings.firstStartDone = true
        app.settings.autoUpdateOn = true
        val scenario = start("No lists yet. Tap New list, or import a file.") { awaitCancellation() }
        rule.waitUntil(UI_WAIT_MS) { calls == 1 }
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
        rule.waitUntil(UI_WAIT_MS) { calls == 1 }
    }

    /** OkHttp asks the default proxy selector before every connection, to relays too. */
    @Test
    fun `a start with nothing shared and the switch off opens no connection`() {
        val asked = CopyOnWriteArrayList<URI>()
        val before = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                asked += uri
                return listOf(Proxy.NO_PROXY)
            }

            override fun connectFailed(uri: URI, sa: SocketAddress, e: IOException) = Unit
        })
        try {
            app.settings.firstStartDone = true
            start("No lists yet. Tap New list, or import a file.")
            runBlocking { app.syncShared() }
            // The start-up steps run off the main thread and report no end.
            Thread.sleep(1_000)
            assertEquals(emptyList<URI>(), asked)
            // The control: a relay query does pass through the selector.
            runBlocking { RelayClient().query("wss://relay.invalid/", Filter(kinds = listOf(1)), QueryLimits(timeoutMs = 2_000)) }
            assertTrue(asked.isNotEmpty())
        } finally {
            ProxySelector.setDefault(before)
        }
    }
}
