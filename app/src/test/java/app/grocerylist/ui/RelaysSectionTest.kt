package app.grocerylist.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.DefaultRelays
import app.grocerylist.shared.addRelay
import app.grocerylist.ui.tour.rememberTour
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings relays: status from the shared lists, add with the question, remove, reset, the warnings. Invented names and hosts only. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w320dp-h2400dp")
class RelaysSectionTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var store: ListStore
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = ListStore(db)
        lists = Lists(store, KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        kotlinx.coroutines.runBlocking { settings.resetRelays() }
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.runBlocking { settings.resetRelays() }
    }

    /** A list that uses one relay of its own: it counts as shared. */
    private fun sharedList(name: String, host: String = "relay.example.org"): String = runBlocking {
        val id = (lists.create(name, listOf("Dairy")) as CreateResult.Created).listId
        lists.edit(id) { s, k -> addRelay(s, k, host) }
        id
    }

    private fun showSection() {
        rule.setContent {
            val tour = rememberTour()
            Section(tour)
        }
    }

    @Composable
    private fun Section(tour: app.grocerylist.ui.tour.TourState) {
        AppTheme { Column { RelaysSection(lists, settings, tour) } }
    }

    @Test
    fun `an own relay shows the last upload of the shared list that uses it`() {
        val id = sharedList("Weekend shop")
        runBlocking { store.changeLocal(id) { it.copy(relayReport = """{"wss://relay.example.org/":"REFUSED too large"}""") } }
        kotlinx.coroutines.runBlocking { settings.addRelay("relay.example.org") }
        showSection()
        rule.onNodeWithText("relay.example.org").assertIsDisplayed()
        // The shared lists are read off the main thread.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Refused the last upload: too large").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Refused the last upload: too large").assertIsDisplayed()
    }

    @Test
    fun `a relay that no shared list uses says so`() {
        showSection()
        rule.onAllNodesWithText("Not used by a shared list yet.")[0].assertIsDisplayed()
    }

    @Test
    fun `an address that is not a relay is refused and nothing changes`() {
        showSection()
        val before = settings.relays()
        rule.onNode(hasSetTextAction()).performTextInput("http://relay.example.org:8080/")
        rule.onNodeWithText("Add relay").performClick()
        rule.onNodeWithText("Type only the address, such as relay.example.org. No https://, no port, no path.").assertIsDisplayed()
        assertEquals(before, settings.relays())
    }

    @Test
    fun `adding a relay asks about the shared lists, and yes adds it to each of them`() {
        val id = sharedList("Weekend shop")
        showSection()
        rule.onNode(hasSetTextAction()).performTextInput("relay.example.net")
        rule.onNodeWithText("Add relay").performClick()
        rule.waitDb { rule.onAllNodesWithText("Also use it for your shared lists?").fetchSemanticsNodes().isNotEmpty() } // the add is saved off the main thread
        rule.onNodeWithText("Also use it for your shared lists?").assertIsDisplayed()
        rule.onNodeWithText("Yes").performClick()
        rule.waitDb { runBlocking { store.read(id)?.relays?.contains("relay.example.net") == true } }
        assertTrue(settings.relays().contains("relay.example.net"))
    }

    @Test
    fun `no means the relay is only added to this phone`() {
        val id = sharedList("Weekend shop")
        showSection()
        rule.onNode(hasSetTextAction()).performTextInput("relay.example.net")
        rule.onNodeWithText("Add relay").performClick()
        rule.waitDb { rule.onAllNodesWithText("Also use it for your shared lists?").fetchSemanticsNodes().isNotEmpty() } // the add is saved off the main thread
        rule.onNodeWithText("No").performClick()
        rule.waitForIdle()
        assertTrue(settings.relays().contains("relay.example.net"))
        assertFalse(runBlocking { store.read(id)!!.relays.contains("relay.example.net") })
    }

    @Test
    fun `the ninth relay is refused with the limit of eight`() {
        listOf("r5.example.org", "r6.example.org", "r7.example.org", "r8.example.org").forEach { kotlinx.coroutines.runBlocking { settings.addRelay(it) } }
        showSection()
        rule.onNode(hasSetTextAction()).performTextInput("r9.example.org")
        rule.onNodeWithText("Add relay").performClick()
        rule.onNodeWithText("Your phone already uses 8 relays. Remove one first.").assertIsDisplayed()
        assertEquals(8, settings.relays().size)
    }

    @Test
    fun `removing an own relay keeps it in the shared lists and the text says so`() {
        val id = sharedList("Weekend shop", host = DefaultRelays.hosts().first())
        showSection()
        rule.onNodeWithText("Removing a relay changes only this phone's list. Shared lists keep using it until you stop using it on their Share page.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove ${DefaultRelays.hosts().first()}").performClick()
        rule.waitDb { !settings.relays().contains(DefaultRelays.hosts().first()) } // the removal is saved off the main thread
        rule.waitForIdle() // the change returns to the main thread after the save; tearDown must not block before that
        assertFalse(settings.relays().contains(DefaultRelays.hosts().first()))
        assertTrue(runBlocking { store.read(id)!!.relays.contains(DefaultRelays.hosts().first()) })
    }

    @Test
    fun `no relay left shows the warning that sharing does not work`() {
        settings.relays().forEach { kotlinx.coroutines.runBlocking { settings.removeRelay(it) } }
        showSection()
        rule.onNodeWithText("No relay is left. Sharing does not work on this phone until you add one or reset to the suggested relays.").assertIsDisplayed()
    }

    @Test
    fun `the block names the shared lists`() {
        sharedList("Weekend shop")
        showSection()
        rule.onNodeWithText("Relays used by your shared lists").assertIsDisplayed()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Weekend shop", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Weekend shop", substring = true).assertIsDisplayed()
    }

    @Test
    fun `reset brings back the suggested relays`() {
        kotlinx.coroutines.runBlocking { settings.removeRelay(DefaultRelays.hosts().first()) }
        showSection()
        rule.onNodeWithText("Reset to suggested").performClick()
        rule.waitDb { settings.relays() == DefaultRelays.hosts() } // the reset is saved off the main thread
        rule.waitForIdle()
        assertEquals(DefaultRelays.hosts(), settings.relays())
    }
}
