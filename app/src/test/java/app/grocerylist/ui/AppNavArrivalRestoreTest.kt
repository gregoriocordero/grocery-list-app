package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.sync.Join
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.RelayPort
import app.grocerylist.sync.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AppNav keeps the number of links it has opened in rememberSaveable (seenArrival), but JoinRuns.arrivals starts at 0
 * in every process. After Android has ended the process and the app comes back from the saved state, the two numbers no longer belong together.
 */
@RunWith(RobolectricTestRunner::class)
class AppNavArrivalRestoreTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    private val now = 1_800_000_000L
    private lateinit var db: AppDatabase
    private lateinit var context: Context
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private lateinit var moves: MoveTools
    private lateinit var scope: CoroutineScope
    private lateinit var sync: Sync
    private lateinit var store: ListStore
    private lateinit var keys: KeyFile
    private val link: String = InviteLink.make(Fixture.listId(Fixture.key(1)), Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    private object Silent : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> = emptyMap()
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = emptyMap()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = ListStore(db)
        keys = KeyFile(read = { file }, write = { file = it })
        sync = Sync(store, keys, Silent, { now })
        lists = Lists(store, keys)
        settings = PhoneSettings(context)
        moves = MoveTools(MoveOut(store, keys, sync, { now }), MoveIn(store, keys, sync, clock = { now }), keys) { block -> runBlocking { block() } }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    /** A new process: its own JoinRuns, whose arrivals count from 0. */
    private fun newProcess() = JoinRuns(Join(store, keys, sync, { now }), scope, { listOf("nos.lol") }, { now }, { 1_000_000L })

    private fun invitationShown() = rule.onAllNodesWithText(context.getString(R.string.join_invitation)).fetchSemanticsNodes().isNotEmpty()

    /** Opens one link in the first process, then leaves the Join page with Cancel. Returns the tester that holds the saved state. */
    private fun firstProcessOpenedOneLink(shown: androidx.compose.runtime.MutableState<JoinRuns>): StateRestorationTester {
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { AppNav(lists, settings, shown.value, moves) } }
        rule.waitForIdle()
        shown.value.arrive(link)
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { invitationShown() }
        rule.onNodeWithText(context.getString(R.string.cancel)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("the Join page is closed again", false, invitationShown())
        return tester
    }

    @Test
    fun `after the process was ended the app does not open an empty Join page on its own`() {
        val shown = mutableStateOf(newProcess())
        val tester = firstProcessOpenedOneLink(shown)
        shown.value = newProcess()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("a page that asks for an invitation opened by itself", 0, rule.onAllNodesWithText(context.getString(R.string.join_none)).fetchSemanticsNodes().size)
    }

    @Test
    fun `after the process was ended a link that arrives still opens the Join page`() {
        val shown = mutableStateOf(newProcess())
        val tester = firstProcessOpenedOneLink(shown)
        val second = newProcess()
        second.arrive(link)
        shown.value = second
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { invitationShown() }
    }
}
