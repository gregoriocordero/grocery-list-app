package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.sync.Approve
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Join
import app.grocerylist.sync.Leave
import app.grocerylist.sync.ListRelays
import app.grocerylist.sync.Remove
import app.grocerylist.sync.Requests
import app.grocerylist.sync.Share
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
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every page of the app, merged, has its ? button (the Share page in both states). No relay is contacted: the port answers with nothing. */
@RunWith(RobolectricTestRunner::class)
class EveryPageHelpTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private var file: ByteArray? = null
    private val now = 1_800_000_000L

    private object Silent : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent) = urls.associateWith { PublishResult(PublishStatus.ACCEPTED) }
        override suspend fun query(urls: List<String>, filter: Filter) = urls.associateWith { QueryResult(QueryStatus.COMPLETE, emptyList()) }
    }

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    @Test
    fun `every page has its help button`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        val lists = Lists(store, keys)
        val settings = PhoneSettings(context).also { it.firstStartDone = true; it.inventoryOn = true }
        val sync = Sync(store, keys, Silent, { now })
        val joins = JoinRuns(Join(store, keys, sync, { now }), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf("nos.lol") }, { now })
        val moves = MoveTools(MoveOut(store, keys, sync, { now }), MoveIn(store, keys, sync, clock = { now }), keys) { block -> runBlocking { block() } }
        val id = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
        val sharedId = runBlocking {
            (lists.create("Shared shop", listOf("Dairy")) as CreateResult.Created).listId
                .also { lists.edit(it) { st, key -> app.grocerylist.shared.addRelay(st, key, "relay.example") } }
        }
        val shares = ShareTools(
            Share(store, keys, sync), Invitations(store, keys, sync, { now }), Requests(store, keys, sync, { now }),
            Approve(store, keys, sync, { now }), Remove(store, keys, sync, { now }), Leave(store, keys), ListRelays(store),
            store, lists, { listOf("nos.lol") }, { block -> runBlocking { block() } }, {}, { now },
        )

        val pages = listOf<Pair<String, @androidx.compose.runtime.Composable () -> Unit>>(
            "Lists" to { ListsPage(lists, settings, onNavigate = {}, joins = joins) },
            "List" to { ListPage(id, lists, settings, onBack = {}, onNavigate = {}) },
            "ItemEditor" to { ItemEditorPage(id, null, lists, settings, onBack = {}) },
            "CategoryEditor" to { CategoryEditorPage(id, null, lists, settings, onBack = {}) },
            "Template" to { TemplatePage(settings, onBack = {}) },
            "Settings" to { SettingsPage(settings, lists, onBack = {}, onNavigate = {}, onShowTour = {}) },
            "Inventory" to { InventoryPage(id, lists, onBack = {}) },
            "Import" to { ImportPage(lists, settings, onBack = {}) },
            "Join" to { JoinPage(null, joins, onBack = {}, onOpenList = {}) },
            "MoveOld" to { MoveOutPage(lists, settings, moves, onBack = {}) },
            "MoveNew" to { MoveInPage(settings, moves, onBack = {}) },
            // The Share page in both of its states.
            "Share, first share" to { SharePage(id, shares, onBack = {}) },
            "Share, shared" to { SharePage(sharedId, shares, onBack = {}) },
        )
        var current by mutableStateOf(0)
        rule.setContent { AppTheme { androidx.compose.runtime.key(current) { pages[current].second() } } }
        for (i in pages.indices) {
            current = i
            rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithContentDescription("Show help").fetchSemanticsNodes().isNotEmpty() }
            // The Share page loads its list first: wait for the part that belongs to its state before the tour starts.
            when (pages[i].first) {
                "Share, first share" -> rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(context.getString(app.grocerylist.R.string.share_creator_name)).fetchSemanticsNodes().isNotEmpty() }
                "Share, shared" -> rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(context.getString(app.grocerylist.R.string.share_invitation_title)).fetchSemanticsNodes().isNotEmpty() }
            }
            assertEquals("${pages[i].first}: one help button", 1, rule.onAllNodesWithContentDescription("Show help").fetchSemanticsNodes().size)
            // Each stop is shown only when its part is on the page (TourOverlay skips the rest), so walking the whole tour
            // shows a card for every stop that has a part, and it closes at the end.
            rule.onNodeWithContentDescription("Show help").performClick()
            rule.waitForIdle()
            var steps = 0
            while (rule.onAllNodesWithTag("tour-card").fetchSemanticsNodes().isNotEmpty()) {
                steps++
                assertTrue("${pages[i].first}: tour does not end", steps < 60)
                rule.onNodeWithTag("tour-card").assertIsDisplayed()
                val last = rule.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty()
                rule.onNodeWithText(if (last) "Done" else "Next").performClick()
                rule.waitForIdle()
            }
            assertTrue("${pages[i].first}: tour has no stop", steps >= 1)
            if (pages[i].first.startsWith("Share")) assertTrue("${pages[i].first}: the tour shows ${steps} stops", steps >= 4)
        }
    }
}
