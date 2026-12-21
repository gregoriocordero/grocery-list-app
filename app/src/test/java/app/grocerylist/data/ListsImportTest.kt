package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import app.grocerylist.crypto.Derive
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys

/** Invented names only. Keys and rows of restored lists, and what a crash between the writes leaves behind. */
@RunWith(RobolectricTestRunner::class)
class ListsImportTest {
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var context: Context
    private var file: ByteArray? = null
    private var failKeyWrite = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(
            ListStore(db),
            KeyFile(
                read = { file },
                write = { bytes ->
                    if (failKeyWrite) throw IOException("disk full")
                    file = bytes
                },
            ),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private val item = ItemData("Oat milk", "1 l", toBuy = true, buyNumber = 2, stock = 0)
    private val weekend = ListData(
        "Weekend",
        listOf(
            CategoryData("Dairy", listOf(item, ItemData("Cheese", null, toBuy = false, buyNumber = null, stock = -3))),
            CategoryData("Empty shelf", emptyList()),
            CategoryData("Fruit", listOf(ItemData("Pears", null, true, null, 999_999_999))),
        ),
    )

    private fun listRows(): Int = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM lists").use { c ->
        c.moveToFirst()
        c.getInt(0)
    }

    private fun names(state: app.grocerylist.shared.ListState) = visibleCategories(state).map { state.categories.getValue(it).name.value }

    @Test
    fun `restored lists keep names, order, to-buy, buy numbers and stock below zero`() = runBlocking<Unit> {
        val ids = (lists.createAll(listOf(weekend)) as CreateAllResult.Created).listIds
        val state = requireNotNull(lists.store.read(ids.single()))
        assertEquals("Weekend", state.name.value)
        assertEquals(listOf("Dairy", "Empty shelf", "Fruit"), names(state))
        val dairy = itemsOf(state, "Dairy")
        assertEquals(listOf("Oat milk", "Cheese"), dairy.map { it.name.value })
        assertEquals("1 l", dairy[0].unit.value)
        assertTrue(dairy[0].toBuy.value)
        assertEquals(2L, dairy[0].buyQty.value)
        assertFalse(dairy[1].toBuy.value)
        assertNull(dairy[1].buyQty.value)
        assertEquals(-3L, stock(state, dairy[1].id).total)
        assertEquals(0L, stock(state, dairy[1].id).shown)
        assertEquals(999_999_999L, stock(state, itemsOf(state, "Fruit").single().id).total)
    }

    private data class Row(val id: String, val name: app.grocerylist.shared.Field<String>, val unit: app.grocerylist.shared.Field<String?>, val toBuy: app.grocerylist.shared.Field<Boolean>, val buyQty: app.grocerylist.shared.Field<Long?>)

    private fun itemsOf(state: app.grocerylist.shared.ListState, category: String): List<Row> {
        val catId = state.categories.entries.single { it.value.name.value == category }.key
        return state.items.entries
            .filter { it.value.categoryId.value == catId }
            .sortedBy { it.value.position.value }
            .map { Row(it.key, it.value.name, it.value.unit, it.value.toBuy, it.value.buyQty) }
    }

    @Test
    fun `restored lists get new ids and their own keys, and the same name twice is allowed`() = runBlocking<Unit> {
        val first = (lists.createAll(listOf(weekend, weekend)) as CreateAllResult.Created).listIds
        assertEquals(2, first.toSet().size)
        assertEquals(setOf(first[0], first[1]), lists.readableTokens())
        val again = (lists.createAll(listOf(weekend)) as CreateAllResult.Created).listIds
        assertNotEquals(first[0], again[0])
        assertEquals(3, listRows())
    }

    @Test
    fun `existing lists are not touched by a restore`() = runBlocking<Unit> {
        val old = (lists.create("Trip", listOf("Dairy")) as CreateResult.Created).listId
        val before = requireNotNull(lists.store.read(old))
        val keysBefore = file
        lists.createAll(listOf(weekend))
        assertEquals(before, lists.store.read(old))
        assertTrue(lists.readableTokens()!!.contains(old))
        assertTrue(file!!.size > keysBefore!!.size)
    }

    @Test
    fun `a key file that cannot be written creates nothing`() = runBlocking<Unit> {
        failKeyWrite = true
        assertEquals(CreateAllResult.KeyFileFailed, lists.createAll(listOf(weekend)))
        assertEquals(0, listRows())
        assertNull(file)
    }

    @Test
    fun `a failed database write rolls the keys back and leaves no list`() = runBlocking<Unit> {
        db.close()
        assertEquals(CreateAllResult.Failed, lists.createAll(listOf(weekend, weekend)))
        assertEquals(emptySet<String>(), lists.readableTokens())
    }

    @Test
    fun `a key written before its rows, as a join or a move does, is left alone by a restore`() = runBlocking<Unit> {
        val kept = (lists.create("Trip", emptyList()) as CreateResult.Created).listId
        // Join and Move write the key first; its rows come later. Nothing here removes that key.
        val early = Derive.listIdToken(Derive.listId(ByteArray(32) { 7 }, ByteArray(16) { 9 }))
        lists.keys.update { d -> KeyData(d.lists + (early to ListKeys(ByteArray(32) { 1 }, 0, mapOf(0L to ByteArray(32) { 2 }))), d.move) }
        assertTrue(lists.createAll(listOf(weekend)) is CreateAllResult.Created)
        assertEquals(setOf(kept, early) + (lists.store.readAll().map { it.id }.toSet() - kept), lists.readableTokens())
    }

    @Test
    fun `a restore of an empty backup part writes nothing`() = runBlocking<Unit> {
        assertEquals(CreateAllResult.Created(emptyList()), lists.createAll(emptyList()))
        assertEquals(0, listRows())
    }

    @Test
    fun `four hundred items restore in one step`() = runBlocking<Unit> {
        val many = ListData("Big", listOf(CategoryData("Shelf", (1..400).map { ItemData("Item $it", null, true, null, it.toLong()) })))
        val id = (lists.createAll(listOf(many)) as CreateAllResult.Created).listIds.single()
        val state = requireNotNull(lists.store.read(id))
        assertEquals(400, state.items.size)
    }

    @Test
    fun `a backup of this phone reads back to the same lists`() = runBlocking<Unit> {
        lists.createAll(listOf(weekend, weekend.copy(name = "Trip")))
        val all = lists.store.readAll().map { it.toListData() }
        val text = ListFile.encode(ListFile.Backup(listOf("Dairy"), all))
        assertEquals(ReadResult.Ok(ListFile.Backup(listOf("Dairy"), all)), ListFile.read(text.toByteArray(Charsets.UTF_8)))
        assertEquals(listOf("Trip", "Weekend"), all.map { it.name }.sorted())
    }
}
