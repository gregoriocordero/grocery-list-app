package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.RelayPort
import app.grocerylist.sync.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The waiting card of a request that no relay answered shows "No relay could be reached" twice. */
@RunWith(RobolectricTestRunner::class)
class JoinPageNoRelayTextTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    private val now = 1_800_000_000L
    private lateinit var db: AppDatabase
    private lateinit var joins: JoinRuns
    private lateinit var context: Context
    private val listId16: ByteArray = Fixture.listId(Fixture.key(1))
    private val listId: String = Base64Text.encodeUrl(listId16)
    private val link: String = InviteLink.make(listId16, Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    private object Offline : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            urls.associateWith { PublishResult(PublishStatus.UNREACHABLE) }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            urls.associateWith { QueryResult(QueryStatus.UNREACHABLE, emptyList()) }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        joins = JoinRuns(Join(store, keys, Sync(store, keys, Offline, { now }), { now }), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf("nos.lol") }, { now }, { 1_000_000L })
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    @Test
    fun `a request that no relay answered says so once`() {
        joins.arrive(link)
        rule.setContent { AppTheme { JoinPage(null, joins, onBack = {}, onOpenList = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.join_name)).performTextInput("Ana")
        rule.onNodeWithText(context.getString(R.string.join_request)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[listId] == JoinState.NoRelay }
        rule.waitForIdle()
        val text = context.getString(R.string.join_no_relay)
        assertEquals(1, rule.onAllNodesWithText(text).fetchSemanticsNodes().size)
    }
}
