package app.grocerylist.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Base64Text
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.RelayPort
import app.grocerylist.sync.Sync
import app.grocerylist.crypto.NostrEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A relay that holds nothing: no join is pending in these tests, so no request is sent. */
private object NoRelays : RelayPort {
    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> = emptyMap()
    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = emptyMap()
}

@RunWith(RobolectricTestRunner::class)
class JoinRunsTest {
    private var file: ByteArray? = null
    private var now = 1_800_000_000L
    private var ms = 1_000_000L
    private lateinit var db: AppDatabase
    private lateinit var runs: JoinRuns
    private val listId16 = Fixture.listId(Fixture.key(1))
    private val link = InviteLink.make(listId16, Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        val join = Join(store, keys, Sync(store, keys, NoRelays, { now }), { now })
        runs = JoinRuns(join, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { listOf("nos.lol") }, { now }, { ms })
    }

    /** The work of a check runs in its scope and may suspend; wait until it has ended. */
    private fun settle() = runBlocking { while (runs.running.value.isNotEmpty()) delay(1) }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `only links of the app's own prefix come in from an intent`() {
        assertEquals(link, JoinRuns.invitationFrom(link))
        assertNull(JoinRuns.invitationFrom("https://example.org/join#" + link.substringAfter('#')))
        assertNull(JoinRuns.invitationFrom(null))
    }

    @Test
    fun `the list id of a valid link is its base64url form, a cut link has none`() {
        assertEquals(Base64Text.encodeUrl(listId16), runs.listIdOf(link))
        assertNull(runs.listIdOf(link.dropLast(5)))
        assertNull(runs.listIdOf(null))
    }

    @Test
    fun `a link from outside counts as an arrival, typing does not`() {
        runs.draft(link)
        assertEquals(0, runs.arrivals.value)
        runs.arrive(link)
        assertEquals(1, runs.arrivals.value)
        assertEquals(link, runs.incoming.value)
    }

    @Test
    fun `a second check within ten seconds is skipped, a later one runs`() {
        val id = Base64Text.encodeUrl(listId16)
        assertTrue(runs.check(id))
        settle()
        ms += 9_999
        assertFalse(runs.check(id))
        ms += 1
        assertTrue(runs.check(id))
        settle()
    }

    @Test
    fun `a cut link gets a result under no list id, not a request`() = runBlocking {
        runs.start(link.dropLast(5), "Ana")
        settle()
        assertEquals(JoinState.BrokenLink, runs.results.value[JoinRuns.RESULT_NO_LIST])
        assertEquals(JoinState.NoRequest, runs.stateOf(Base64Text.encodeUrl(listId16)))
    }
}
