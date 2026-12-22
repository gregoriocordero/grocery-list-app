package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addRelay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The file pages of main on a phone that holds shared lists, lists that are moving and read-only copies.
 * Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
class ListsSharedStatesTest {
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

    private suspend fun made(name: String) = (lists.create(name, emptyList()) as CreateResult.Created).listId

    private suspend fun shared(name: String): String = made(name).also { id ->
        lists.edit(id) { s, key -> addRelay(s, key, "relay-a.example") as Outcome }
    }

    @Test
    fun `delete refuses a shared list and keeps its rows and keys`() = runBlocking<Unit> {
        val id = shared("Shared trip")
        assertEquals(DeleteResult.Shared, lists.delete(id))
        assertTrue(lists.store.read(id) != null)
        assertTrue(id in lists.readableTokens()!!)
    }

    @Test
    fun `an import only adds, so shared, moving and left lists stay as they were`() = runBlocking<Unit> {
        val a = shared("Shared trip")
        val b = made("Moving")
        val c = made("Left")
        lists.store.changeLocal(b) { it.copy(state = LocalState.MOVING) }
        lists.store.changeLocal(c) { it.copy(state = LocalState.LEFT) }
        val before = lists.store.readAll().associateBy { it.id }
        val keysBefore = lists.readableTokens()!!
        val locals = listOf(a, b, c).map { lists.store.local(it) }

        val created = (lists.createAll(listOf(weekend, weekend)) as CreateAllResult.Created).listIds
        assertEquals(2, created.size)
        val after = lists.store.readAll().associateBy { it.id }
        for (id in listOf(a, b, c)) assertEquals(before.getValue(id), after.getValue(id))
        assertEquals(locals, listOf(a, b, c).map { lists.store.local(it) })
        assertEquals(keysBefore + created, lists.readableTokens())
    }

    @Test
    fun `a backup holds lists that are moving or read-only copies`() = runBlocking<Unit> {
        val a = shared("Shared trip")
        val b = made("Moving")
        val c = made("Left")
        lists.store.changeLocal(b) { it.copy(state = LocalState.MOVING) }
        lists.store.changeLocal(c) { it.copy(state = LocalState.LEFT) }
        val all = lists.store.readAll()
        assertEquals(setOf(a, b, c), all.map { it.id }.toSet())
        val file = ListFile.Backup(emptyList(), all.map { it.toListData() })
        val bytes = ListFile.encode(file).toByteArray(Charsets.UTF_8)
        assertTrue(ListFile.readsBack(file, bytes))
        assertEquals(setOf("Shared trip", "Moving", "Left"), all.map { it.name.value }.toSet())
    }
}
