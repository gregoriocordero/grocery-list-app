package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Derive
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.PendingJoin
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.renameItem
import app.grocerylist.shared.renameList
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.textRes
import app.grocerylist.R
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ListsTest {
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var context: Context
    /** The key file's bytes; null means no file. */
    private var file: ByteArray? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun categoryNames(state: app.grocerylist.shared.ListState): List<String> =
        visibleCategories(state).map { state.categories.getValue(it).name.value }

    @Test
    fun `a list from the template has the twelve names in order`() = runBlocking<Unit> {
        val template = PhoneSettings(context).template()
        val id = (lists.create("Weekend", template) as CreateResult.Created).listId
        val state = requireNotNull(lists.store.read(id))
        assertEquals(12, template.size)
        assertEquals(template, categoryNames(state))
        assertEquals("Weekend", state.name.value)
    }

    @Test
    fun `an empty list has no categories`() = runBlocking<Unit> {
        val id = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        assertTrue(categoryNames(requireNotNull(lists.store.read(id))).isEmpty())
    }

    @Test
    @Config(qualifiers = "it")
    fun `the Italian template has the Italian names`() {
        val names = PhoneSettings(context).template()
        assertEquals("PROFUMERIA", names.first())
        assertEquals("GATTO", names.last())
        assertEquals(12, names.size)
    }

    @Test
    fun `a saved template is used until reset`() {
        val settings = PhoneSettings(context)
        settings.saveTemplate(listOf("Mint", "Basil"))
        assertEquals(listOf("Mint", "Basil"), settings.template())
        settings.resetTemplate()
        assertEquals(12, settings.template().size)
    }

    @Test
    fun `names are trimmed and refused when empty or over 100 characters`() {
        assertEquals(NameError.EMPTY, ListNames.error("   "))
        assertEquals(NameError.TOO_LONG, ListNames.error("x".repeat(101)))
        assertEquals(null, ListNames.error("  ${"x".repeat(100)}  "))
    }

    @Test
    fun `a list whose keys are missing is read only and not changed`() = runBlocking<Unit> {
        val id = (lists.create("Keys", emptyList()) as CreateResult.Created).listId
        file = KeyFile.encode(KeyData.EMPTY)
        assertEquals(Access.NO_KEYS, lists.access(id))
        assertEquals(EditResult.ReadOnly, lists.edit(id) { s, key -> renameList(s, key, "Changed") })
        assertEquals("Keys", requireNotNull(lists.store.read(id)).name.value)
        assertTrue(lists.readableTokens()!!.isEmpty())
    }

    @Test
    fun `a damaged key file is never overwritten`() = runBlocking<Unit> {
        val id = (lists.create("First", emptyList()) as CreateResult.Created).listId
        file = "not a key file".toByteArray()
        val before = file!!
        assertEquals(Access.KEYS_DAMAGED, lists.access(id))
        assertEquals(CreateResult.KeyFileFailed, lists.create("Second", emptyList()))
        assertArrayEquals(before, file)
        assertEquals(null, lists.readableTokens())
    }

    @Test
    fun `an edit of a live list is done and a refused edit says why`() = runBlocking<Unit> {
        val id = (lists.create("Edits", emptyList()) as CreateResult.Created).listId
        val done = lists.edit(id) { s, key -> renameList(s, key, "Renamed") }
        assertTrue(done is EditResult.Done)
        val refused = lists.edit(id) { s, key -> renameItem(s, key, "NOPE00AA", "x") }
        assertEquals(EditResult.Refused(Refusal.ITEM_GONE), refused)
    }

    @Test
    fun `every refusal has a text`() {
        Refusal.entries.forEach { assertTrue(it.textRes() != 0) }
        assertEquals(R.string.refusal_item_gone, Refusal.ITEM_GONE.textRes())
    }

    @Test
    fun `a list that is not shared is deleted with its keys`() = runBlocking<Unit> {
        val id = (lists.create("Gone", emptyList()) as CreateResult.Created).listId
        assertEquals(DeleteResult.Deleted, lists.delete(id))
        assertEquals(null, lists.store.read(id))
        assertTrue(lists.readableTokens()!!.isEmpty())
    }

    @Test
    fun `a list with relays is not deleted here`() = runBlocking<Unit> {
        val id = (lists.create("Shared", emptyList()) as CreateResult.Created).listId
        lists.edit(id) { s, key -> addRelay(s, key, "relay.example") }
        assertEquals(DeleteResult.Shared, lists.delete(id))
        requireNotNull(lists.store.read(id))
    }

    @Test
    fun `creating and deleting a list keeps a pending join`() = runBlocking<Unit> {
        val join = PendingJoin(ByteArray(16) { 1 }, 2_000_000_000, listOf("relay.example"), ByteArray(32) { 2 }, "Bob", 1, "{}")
        val token = Derive.listIdToken(ByteArray(16) { 3 })
        lists.keys.update { it.copy(joins = mapOf(token to join)) }
        fun joins() = (lists.keys.load() as KeyFile.Load.Ok).data.joins.keys
        val id = (lists.create("Weekend", emptyList()) as CreateResult.Created).listId
        assertEquals(setOf(token), joins())
        assertEquals(DeleteResult.Deleted, lists.delete(id))
        assertEquals(setOf(token), joins())
    }

    @Test
    fun `an edit on a list that starts to move meanwhile is read only`() = runBlocking<Unit> {
        val id = (lists.create("Weekend", emptyList()) as CreateResult.Created).listId
        // The key file is read between the check of the list's state and the write: the move starts right there.
        val late = Lists(lists.store, KeyFile(
            read = { runBlocking { lists.store.changeLocal(id) { it.copy(state = LocalState.MOVING) } }; file },
            write = { file = it },
        ))
        assertEquals(EditResult.ReadOnly, late.edit(id) { s, me -> renameList(s, me, "Other") })
        assertEquals("Weekend", requireNotNull(lists.store.read(id)).name.value)
    }
}
