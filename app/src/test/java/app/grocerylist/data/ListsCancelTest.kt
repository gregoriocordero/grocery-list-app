package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The caller is cancelled (rotation, leaving the page) during or right after the transaction. Keys and rows must
 * both be there or both missing. Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
class ListsCancelTest {
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private var file: ByteArray? = null

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val weekend = ListData("Weekend", listOf(CategoryData("Dairy", listOf(ItemData("Oat milk", "1 l", true, 2, 0)))))

    /** The keys on disk and the lists with rows must be the same set, and this test expects one list. */
    private suspend fun assertBothOrNeither(expectedLists: Int) {
        val rows = lists.store.readAll().map { it.id }.toSet()
        assertEquals(expectedLists, rows.size)
        assertEquals(rows, lists.readableTokens())
    }

    /** Cancels the caller at [stage]: the hook runs on the IO thread, after the rows are written. */
    private fun cancelAt(stage: (ListStore, () -> Unit) -> Unit, work: suspend () -> Unit) = runBlocking<Unit> {
        lateinit var job: Deferred<Unit>
        stage(lists.store) { job.cancel() }
        job = async(Dispatchers.IO, CoroutineStart.LAZY) { work() }
        job.start()
        runCatching { job.await() }
        assertBothOrNeither(1)
    }

    @Test
    fun createCancelledInTheTransactionKeepsKeyAndRowOrDropsBoth() = cancelAt(
        { store, hook -> store.onWritten = hook },
    ) { lists.create("Trip", listOf("Shelf")) }

    @Test
    fun createCancelledRightAfterTheTransactionKeepsKeyAndRowOrDropsBoth() = cancelAt(
        { store, hook -> store.onCommitted = hook },
    ) { lists.create("Trip", listOf("Shelf")) }

    @Test
    fun createAllCancelledInTheTransactionKeepsKeysAndRowsOrDropsBoth() = cancelAt(
        { store, hook -> store.onWritten = hook },
    ) { lists.createAll(listOf(weekend)) }

    @Test
    fun createAllCancelledRightAfterTheTransactionKeepsKeysAndRowsOrDropsBoth() = cancelAt(
        { store, hook -> store.onCommitted = hook },
    ) { lists.createAll(listOf(weekend)) }
}
