package app.grocerylist.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/**
 * JoinRuns.start looks at START_KEY on the caller's thread but sets it later, inside the launched work. Two taps
 * before the work has begun start two joins. The dispatcher here holds the work back, as a busy phone would for a moment.
 */
@RunWith(RobolectricTestRunner::class)
class JoinRunsDoubleStartTest {
    private class Held : CoroutineDispatcher() {
        val queue = LinkedBlockingQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
    }

    private val publishes = AtomicInteger()
    private val relays = object : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> {
            publishes.incrementAndGet()
            return urls.associateWith { PublishResult(PublishStatus.ACCEPTED) }
        }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            urls.associateWith { QueryResult(QueryStatus.COMPLETE, emptyList()) }
    }
    private lateinit var db: AppDatabase

    @After
    fun tearDown() = db.close()

    @Test
    fun `two taps on Request to join before the work has begun send one request`() {
        val now = 1_800_000_000L
        var file: ByteArray? = null
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        val held = Held()
        val job = SupervisorJob()
        val runs = JoinRuns(Join(store, keys, Sync(store, keys, relays, { now }), { now }), CoroutineScope(job + held), { listOf("nos.lol") }, { now }, { 1L })
        val link: String = InviteLink.make(Fixture.listId(Fixture.key(1)), Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))
        runs.start(link, "Ana")
        runs.start(link, "Ana")
        var ran = 0
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < end && (ran < 2 || job.children.any { it.isActive } || held.queue.isNotEmpty())) {
            held.queue.poll(10, TimeUnit.MILLISECONDS)?.let { it.run(); ran++ }
        }
        assertEquals("requests published", 1, publishes.get())
    }

    @Test
    fun `a request whose scope is cancelled before the work starts frees the key`() {
        val now = 1_800_000_000L
        var file: ByteArray? = null
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).allowMainThreadQueries().build()
        val store = ListStore(db)
        val keys = KeyFile(read = { file }, write = { file = it })
        val held = Held()
        val job = SupervisorJob()
        val runs = JoinRuns(Join(store, keys, Sync(store, keys, relays, { now }), { now }), CoroutineScope(job + held), { listOf("nos.lol") }, { now }, { 1L })
        val link: String = InviteLink.make(Fixture.listId(Fixture.key(1)), Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))
        runs.start(link, "Ana")
        job.cancel()
        while (held.queue.isNotEmpty()) held.queue.poll()?.run()
        assertEquals("the key is still held", false, JoinRuns.START_KEY in runs.running.value)
    }
}
