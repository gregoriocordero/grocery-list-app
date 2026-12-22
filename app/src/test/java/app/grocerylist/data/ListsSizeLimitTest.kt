package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.changeCategory
import app.grocerylist.shared.deleteItem
import app.grocerylist.shared.moveItem
import app.grocerylist.shared.renameItem
import app.grocerylist.shared.tick
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A shared list at 48,000 measured bytes takes no new item or category; everything else stays allowed. */
@RunWith(RobolectricTestRunner::class)
class ListsSizeLimitTest {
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

    /** A list with one category and one item; shared (a relay) unless [shared] is false; last measured size [size]. */
    private fun make(size: Int, shared: Boolean = true): String = runBlocking {
        val id = (lists.create("Weekend", listOf("Dairy")) as CreateResult.Created).listId
        val category = visibleCategories(lists.store.read(id)!!).single()
        add(id, category, "Milk")
        if (shared) lists.edit(id) { s, key -> addRelay(s, key, "relay.example") }
        lists.store.changeLocal(id) { it.copy(lastSize = size) }
        id
    }

    private suspend fun add(id: String, category: String, name: String): EditResult {
        val st = lists.store.read(id)!!
        val newId = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        return lists.edit(id) { s, key -> addItem(s, key, newId, category, name) }
    }

    private fun category(id: String) = visibleCategories(runBlocking { lists.store.read(id)!! }).single()
    private fun lastSize(id: String) = runBlocking { lists.store.local(id)!!.lastSize }

    private fun addsItem(size: Int): EditResult = runBlocking {
        val id = make(size)
        add(id, category(id), "Cheese")
    }

    @Test
    fun `an item is added at 38,999, 39,000 and 47,999 bytes`() {
        for (size in listOf(38_999, 39_000, 47_999)) assertTrue("size $size", addsItem(size) is EditResult.Done)
    }

    @Test
    fun `an item is refused at 48,000 bytes with its own reason`() {
        val r = addsItem(48_000)
        assertEquals(EditResult.Refused(Refusal.SIZE_LIMIT), r)
    }

    @Test
    fun `a category is refused at 48,000 bytes and added at 47,999`() = runBlocking<Unit> {
        val full = make(48_000)
        assertEquals(EditResult.Refused(Refusal.SIZE_LIMIT), lists.edit(full) { s, key -> addCategory(s, key, Ids.next(s.categories.keys + s.items.keys), "Bakery") })
        val open = make(47_999)
        assertTrue(lists.edit(open) { s, key -> addCategory(s, key, Ids.next(s.categories.keys + s.items.keys), "Bakery") } is EditResult.Done)
    }

    @Test
    fun `a refused add writes nothing`() = runBlocking<Unit> {
        val id = make(48_000)
        val before = lists.store.read(id)
        add(id, category(id), "Cheese")
        assertEquals(before, lists.store.read(id))
        assertEquals(48_000, lastSize(id))
    }

    @Test
    fun `edit, tick, delete, move and rename stay allowed at 60,000 bytes`() = runBlocking<Unit> {
        val id = make(60_000)
        val st = lists.store.read(id)!!
        val item = st.items.keys.single()
        val cat = category(id)
        assertTrue(lists.edit(id) { s, key -> renameItem(s, key, item, "Oat milk") } is EditResult.Done)
        assertTrue(lists.edit(id) { s, key -> tick(s, key, item, false, 1) } is EditResult.Done)
        assertTrue(lists.edit(id) { s, key -> moveItem(s, key, item, 0) } is EditResult.Done)
        assertTrue(lists.edit(id) { s, key -> changeCategory(s, key, item, cat) } is EditResult.Done)
        assertTrue(lists.edit(id) { s, key -> deleteItem(s, key, item) } is EditResult.Done)
        assertEquals(60_000, lastSize(id))
    }

    @Test
    fun `a list that is not shared has no limit`() {
        val id = make(60_000, shared = false)
        assertTrue(runBlocking { add(id, category(id), "Cheese") } is EditResult.Done)
    }

    @Test
    fun `an allowed add counts its names and a fixed share at once`() = runBlocking<Unit> {
        val id = make(40_000)
        add(id, category(id), "Cheese")
        assertEquals(40_000 + Lists.ITEM_SHARE + "Cheese".toByteArray().size, lastSize(id))
        // Multi-byte names count in bytes.
        add(id, category(id), "Crème")
        assertEquals(40_000 + 2 * Lists.ITEM_SHARE + "Cheese".toByteArray().size + "Crème".toByteArray().size, lastSize(id))
    }

    @Test
    fun `fifty items typed offline stop at the limit by less than one item`() = runBlocking<Unit> {
        val id = make(42_000)
        var done = 0
        var refused = 0
        for (n in 1..50) {
            when (add(id, category(id), "Item $n")) {
                is EditResult.Done -> done++
                is EditResult.Refused -> refused++
                EditResult.ReadOnly, EditResult.SaveFailed -> error("not saved")
            }
        }
        val size = lastSize(id)
        assertTrue("refused after the limit: $refused", refused > 0)
        assertTrue("size $size", size >= 48_000 && size < 48_000 + Lists.ITEM_SHARE + 10)
        // The same fifty items without a count would have ended at 42,000 + 50 shares, far past the limit.
        assertTrue(done < 50)
    }

    @Test
    fun `a measured size from a sync round replaces the estimate`() = runBlocking<Unit> {
        val id = make(48_500)
        assertEquals(EditResult.Refused(Refusal.SIZE_LIMIT), add(id, category(id), "Cheese"))
        lists.store.changeLocal(id) { it.copy(lastSize = 30_000) }
        assertTrue(add(id, category(id), "Cheese") is EditResult.Done)
    }
}
