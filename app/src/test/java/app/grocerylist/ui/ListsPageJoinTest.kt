package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.sync.Join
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

/** The Lists page with joins: the Join button and the waiting rows. */
@RunWith(RobolectricTestRunner::class)
class ListsPageJoinTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    private val now = 1_800_000_000L
    private lateinit var db: AppDatabase
    private lateinit var context: Context
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private lateinit var joins: JoinRuns
    private val listId16 = Fixture.listId(Fixture.key(1))
    private val link = InviteLink.make(listId16, Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    private object Accepting : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            urls.associateWith { PublishResult(PublishStatus.ACCEPTED) }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            urls.associateWith { QueryResult(QueryStatus.COMPLETE, emptyList()) }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        lists = Lists(store, keys)
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        joins = JoinRuns(
            Join(store, keys, Sync(store, keys, Accepting, { now }), { now }),
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            { listOf("nos.lol") },
            { now },
        )
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun showPage(navigated: MutableList<Page>) {
        rule.setContent {
            AppTheme { ListsPage(lists, settings, onNavigate = { navigated += it }, joins = joins) }
        }
    }

    @Test
    fun `the Join button opens the Join page without a list`() {
        val navigated = mutableListOf<Page>()
        showPage(navigated)
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.lists_join)).performClick()
        assertEquals(listOf<Page>(Page.Join(null)), navigated)
    }

    @Test
    fun `a waiting join has a row that says so and opens its waiting card`() = runBlocking {
        joins.arrive(link)
        joins.start(link, "Ana")
        // The request runs in the test's scope; it is done when the result is there.
        while (joins.results.value.isEmpty()) kotlinx.coroutines.delay(1)
        val navigated = mutableListOf<Page>()
        showPage(navigated)
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.lists_waiting)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.join_invitation)).performClick()
        assertEquals(1, navigated.size)
        assertEquals(Page.Join(app.grocerylist.crypto.Base64Text.encodeUrl(listId16)), navigated[0])
    }
}
