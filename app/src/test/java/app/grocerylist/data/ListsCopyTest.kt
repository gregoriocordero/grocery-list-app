package app.grocerylist.data

import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.deleteItem
import app.grocerylist.shared.deleteCategoryWithItems
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ListsCopyTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
    private var file: ByteArray? = null
    private val lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))

    @After
    fun close() = db.close()

    private fun make(vararg categories: CategoryData): String = runBlocking {
        (lists.createAll(listOf(ListData("Home", categories.toList()))) as CreateAllResult.Created).listIds.single()
    }

    private fun copy(id: String): String = runBlocking {
        (lists.copy(id, "Home copy") as CreateAllResult.Created).listIds.single()
    }

    private fun data(id: String) = runBlocking { lists.store.read(id)!!.toListData() }

    @Test
    fun `a copy keeps categories, order, units and buy numbers, all to buy with stock 0`() {
        val id = make(
            CategoryData("B", listOf(ItemData("z", "kg", false, 3, 5), ItemData("a", null, true, null, 2))),
            CategoryData("A", emptyList()),
        )
        val new = copy(id)
        assertNotEquals(id, new)
        assertEquals(
            ListData(
                "Home copy",
                listOf(
                    CategoryData("B", listOf(ItemData("z", "kg", true, 3, 0), ItemData("a", null, true, null, 0))),
                    CategoryData("A", emptyList()),
                ),
            ),
            data(new),
        )
    }

    @Test
    fun `removed categories and items do not come back`() {
        val id = make(CategoryData("Keep", listOf(ItemData("one", null, true, null, 0), ItemData("two", null, true, null, 0))), CategoryData("Gone", emptyList()))
        runBlocking {
            val s = lists.store.read(id)!!
            val one = s.items.entries.first { it.value.name.value == "one" }.key
            lists.edit(id) { x, key -> deleteItem(x, key, one) }
            lists.edit(id) { x, key -> deleteCategoryWithItems(x, key, visibleCategories(x)[1], emptyList()) }
        }
        val new = runBlocking { lists.store.read(copy(id))!! }
        assertEquals(1, new.categories.size)
        assertEquals(listOf("two"), new.items.values.map { it.name.value })
        assertEquals(emptySet<String>(), new.deletedItems)
    }

    @Test
    fun `a copy of a shared list is not shared and has its own keys and member`() {
        val id = make(CategoryData("C", listOf(ItemData("x", null, true, null, 1))))
        runBlocking { lists.edit(id) { x, key -> addRelay(x, key, "relay.example") } }
        val new = copy(id)
        runBlocking {
            val s = lists.store.read(new)!!
            assertEquals(emptySet<String>(), s.relays)
            assertEquals(emptySet<Any>(), s.adds)
            assertEquals(emptyMap<String, Any>(), s.invitations)
            assertEquals(0, stock(s, s.items.keys.single()).total)
            assertNotEquals(lists.store.local(id)!!.ownMemberPub, lists.store.local(new)!!.ownMemberPub)
            // every stamp is this phone's new member
            assertEquals(setOf(lists.store.local(new)!!.ownMemberPub), s.items.values.map { it.name.stamp.key }.toSet())
            assertEquals(Access.WRITABLE, lists.access(new))
        }
    }

    @Test
    fun `a read-only list can be copied and the copy is editable`() {
        val id = make(CategoryData("C", listOf(ItemData("x", null, true, null, 0))))
        runBlocking { lists.store.changeLocal(id) { it.copy(state = LocalState.MOVING) } }
        val new = copy(id)
        runBlocking {
            assertEquals(Access.WRITABLE, lists.access(new))
            assertEquals(LocalState.MOVING, lists.store.local(id)!!.state)
        }
    }

    @Test
    fun `a list of 500 items is copied`() {
        val id = make(CategoryData("C", (1..500).map { ItemData("item $it", null, false, null, 1) }))
        assertEquals((1..500).map { "item $it" }, data(copy(id)).categories.single().items.map { it.name })
    }

    @Test
    fun `a list that is gone is not copied`() = runBlocking {
        assertEquals(CreateAllResult.Failed, lists.copy("nothing", "Home copy"))
    }
}
