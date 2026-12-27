package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import java.util.concurrent.atomic.AtomicInteger

/** The Join page goes on asking the relays while the app is in the background. Only STARTED counts. */
@RunWith(RobolectricTestRunner::class)
class JoinPageRoundsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    private val now = 1_800_000_000L
    private var clockMs = 1_000_000L
    private val queries = AtomicInteger()
    private lateinit var db: AppDatabase
    private lateinit var joins: JoinRuns
    private val listId16: ByteArray = Fixture.listId(Fixture.key(1))
    private val listId: String = Base64Text.encodeUrl(listId16)
    private val link: String = InviteLink.make(listId16, Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    private val relays = object : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            urls.associateWith { PublishResult(PublishStatus.ACCEPTED) }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
            queries.incrementAndGet()
            return urls.associateWith { QueryResult(QueryStatus.COMPLETE, emptyList()) }
        }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        joins = JoinRuns(Join(store, keys, Sync(store, keys, relays, { now }), { now }), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf("nos.lol") }, { now }, { clockMs })
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    @Test
    fun `a waiting request is not asked about while the app is in the background, and a resume asks at once`() {
        rule.mainClock.autoAdvance = false
        joins.start(link, "Ana")
        // The database work runs on other threads: each step waits for its end, the Compose clock stays put.
        fun done() = rule.waitDb { joins.running.value.isEmpty() }
        done()
        rule.setContent { AppTheme { JoinPage(listId, joins, onBack = {}, onOpenList = {}) } }
        // The page asked the relays when it opened.
        rule.waitDb { queries.get() > 0 }
        done()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        val before = queries.get()
        repeat(2) {
            clockMs += CHECK_EVERY_MS
            rule.mainClock.advanceTimeBy(CHECK_EVERY_MS)
            rule.waitForIdle()
        }
        done()
        assertEquals("the relays were asked in the background", before, queries.get())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        // A resume asks at once: the clock does not move here, so the next timed round cannot be what asks.
        rule.waitDb { queries.get() > before }
    }

    private companion object {
        const val CHECK_EVERY_MS = 10_000L
    }
}
