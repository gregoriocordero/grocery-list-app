package app.grocerylist.data

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Four hundred items, and a backup of twenty lists of four hundred items: the times of writing, reading and creating
 * are printed; none of the work runs on the main thread. Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
class ListsSizeTest {
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private var file: ByteArray? = null
    private val threads = mutableListOf<Thread>()
    private val main: Thread = Looper.getMainLooper().thread

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(
            ListStore(db),
            KeyFile(read = { file }, write = { threads += Thread.currentThread(); file = it }),
        )
        lists.store.onWritten = { threads += Thread.currentThread() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun list(name: String, items: Int) = ListData(
        name,
        listOf(CategoryData("Shelf", (1..items).map { ItemData("Item $it", "pcs", it % 2 == 0, it.toLong(), it.toLong() - 200) })),
    )

    private suspend fun <T> timed(label: String, block: suspend () -> T): T {
        val start = System.nanoTime()
        val result = block()
        println("SIZE $label: ${(System.nanoTime() - start) / 1_000_000} ms")
        return result
    }

    private suspend fun offMain(block: () -> ByteArray): ByteArray = withContext(Dispatchers.IO) {
        assertNotSame(main, Thread.currentThread())
        block()
    }

    private fun roundTrip(label: String, file: ListFile) = runBlocking<Unit> {
        val bytes = timed("$label write") { offMain { ListFile.encode(file).toByteArray(Charsets.UTF_8) } }
        val read = timed("$label read") { withContext(Dispatchers.IO) { ListFile.read(bytes) } }
        assertEquals(ReadResult.Ok(file), read)
        threads.clear()
        val created = timed("$label create") { lists.createAll(file.lists()) }
        assertTrue(created is CreateAllResult.Created)
        assertTrue("work on the main thread", threads.none { it == main })
    }

    private fun ListFile.lists(): List<ListData> = when (this) {
        is ListFile.One -> listOf(list)
        is ListFile.Backup -> lists
        is ListFile.Template -> emptyList()
    }

    @Test
    fun fourHundredItemsWriteReadAndCreate() = roundTrip("400 items", ListFile.One(list("Big", 400)))

    @Test
    fun aBackupOfTwentyListsOfFourHundredItemsWritesReadsAndCreates() = roundTrip(
        "backup 20x400",
        ListFile.Backup(listOf("Dairy"), (1..20).map { list("List $it", 400) }),
    )
}
