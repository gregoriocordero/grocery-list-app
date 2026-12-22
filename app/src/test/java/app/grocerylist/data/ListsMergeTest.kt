package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.PendingJoin
import app.grocerylist.shared.renameList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.SecureRandom

/**
 * Where the key code and the sharing code meet: a new list must not drop a pending join or
 * a move slot, every edit that is Done tells the schedule, and a list that is gone or locked meanwhile gives ReadOnly.
 * Invented names only.
 */
@RunWith(RobolectricTestRunner::class)
class ListsMergeTest {
    private lateinit var db: AppDatabase
    private lateinit var store: ListStore
    private lateinit var lists: Lists
    private var file: ByteArray? = null
    private val edited = mutableListOf<String>()
    private var beforeAccessCheck: suspend () -> Unit = {}

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = ListStore(db)
        lists = Lists(store, KeyFile(
            read = {
                // The first read after the test armed the hook is the one of the access check in Lists.edit.
                if (armed) { armed = false; runBlocking { beforeAccessCheck() } }
                file
            },
            write = { file = it },
        ), onEdited = { edited += it })
    }

    private var armed = false

    @After
    fun tearDown() {
        db.close()
    }

    private val weekend = ListData("Weekend", listOf(CategoryData("Dairy", listOf(ItemData("Oat milk", "1 l", true, 2, 0)))))

    private val joinToken = Derive.listIdToken(Derive.listId(ByteArray(32) { 7 }, ByteArray(16) { 9 }))
    private fun secret() = Schnorr.generate(SecureRandom()).secret.bytes()

    private suspend fun plantJoin() {
        val planted = lists.keys.update { d ->
            d.copy(
                joins = d.joins + (joinToken to PendingJoin(ByteArray(16) { 3 }, 99, listOf("relay-a.example"), secret(), "Quill", 5, "{}")),
                move = MoveSlot.Ephemeral(secret()),
            )
        }
        assertTrue("planted: $planted", planted is KeyFile.Outcome.Written)
        assertTrue("reload: ${lists.keys.load()}", lists.keys.load() is KeyFile.Load.Ok)
    }

    private fun assertJoinAndMoveKept() {
        val d = (lists.keys.load() as KeyFile.Load.Ok).data
        assertEquals(setOf(joinToken), d.joins.keys)
        assertTrue(d.move is MoveSlot.Ephemeral)
    }

    @Test
    fun `a new list, an import and a delete keep the pending joins and the move slot`() = runBlocking<Unit> {
        plantJoin()
        val one = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        assertJoinAndMoveKept()
        assertTrue(lists.createAll(listOf(weekend)) is CreateAllResult.Created)
        assertJoinAndMoveKept()
        assertEquals(DeleteResult.Deleted, lists.delete(one))
        assertJoinAndMoveKept()
    }

    @Test
    fun `an edit that is Done and an import tell the schedule, a refused or read-only edit does not`() = runBlocking<Unit> {
        val id = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        assertTrue(edited.isEmpty())
        assertTrue(lists.edit(id) { s, key -> renameList(s, key, "Trip 2") } is EditResult.Done)
        assertEquals(listOf(id), edited)
        assertEquals(EditResult.ReadOnly, lists.edit("NoSuchListAAAAAAAAAA") { s, key -> renameList(s, key, "x") })
        assertEquals(listOf(id), edited)
        val created = (lists.createAll(listOf(weekend)) as CreateAllResult.Created).listIds
        assertEquals(listOf(id) + created, edited)
    }

    @Test
    fun `an edit gives ReadOnly when the list is deleted during the access check`() = runBlocking<Unit> {
        val id = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        // UNVERIFIED: the catch of ListGone in Lists.edit is not reached here (the delete cascades to the local record, so
        // the second local() read already gives ReadOnly); the window for it is the time between that read and the update.
        armed = true
        beforeAccessCheck = { db.openHelper.writableDatabase.execSQL("DELETE FROM lists WHERE listId = ?", arrayOf(id)) }
        assertEquals(EditResult.ReadOnly, lists.edit(id) { s, key -> renameList(s, key, "late") })
        assertTrue(edited.isEmpty())
    }

    @Test
    fun `an edit gives ReadOnly when the list starts to move after the access check`() = runBlocking<Unit> {
        val id = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        armed = true
        beforeAccessCheck = { store.changeLocal(id) { it.copy(state = LocalState.MOVING) } }
        assertEquals(EditResult.ReadOnly, lists.edit(id) { s, key -> renameList(s, key, "late") })
        assertTrue(edited.isEmpty())
    }
}
