package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Invitation
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.Tally
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class ListStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var store: ListStore

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        store = ListStore(db)
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun roundTripsThreeHundredSeededStatesByteForByte() = runBlocking {
        for (seed in 0L until 300L) {
            val state = RandomStates.make(seed)
            store.createList(state, localFor(state))
            val back = store.read(state.id)!!
            assertArrayEquals("seed $seed", ListCodec.encode(state), ListCodec.encode(back))
            assertEquals("seed $seed", state, back)
            store.deleteList(state.id)
        }
    }

    @Test
    fun updateWritesOnlyTheRowsThatChanged() = runBlocking {
        val before = small()
        store.createList(before, localFor(before))
        installAudit()

        store.update(before.id) { s -> s.copy(items = s.items.replaceItem(A) { it.copy(name = Field(stamp(s), "renamed")) }) }
        assertEquals(mapOf("items:U" to 1), audit())

        // Tallies of A: two live rows change to one new row, the count record is untouched.
        store.update(before.id) { s -> s.copy(items = s.items.replaceItem(A) { it.copy(tallies = mapOf(KEY_K to Tally(5, 1))) }) }
        assertEquals(mapOf("tallies:D" to 2, "tallies:I" to 1), audit())

        assertEquals(before.id, store.update(before.id) { it }.id)
        assertEquals(emptyMap<String, Int>(), audit())

        store.update(before.id) { s -> s.copy(items = s.items - A, deletedItems = s.deletedItems + "ZZZZZZZZ") }
        // Item A still has the live tally KEY_K and two seen tallies.
        assertEquals(
            mapOf("items:D" to 1, "counts:D" to 1, "tallies:D" to 3, "deleted_items:I" to 1),
            audit(),
        )
        assertNull(store.read(before.id)!!.items[A])

        // Every other table: a row left out of the state must be deleted from its table.
        store.update(before.id) { it.copy(categories = emptyMap()) }
        assertEquals(mapOf("categories:D" to 1), audit())
        store.update(before.id) { s -> s.copy(items = s.items.replaceItem("BBBBBBBB") { it.copy(count = CountRecord(Stamp(3, KEY_K), 1, mapOf(KEY_K to Tally(1, 0)))) }) }
        assertEquals(mapOf("counts:I" to 1, "tallies:I" to 1), audit())
        store.update(before.id) { s -> s.copy(items = s.items.replaceItem("BBBBBBBB") { it.copy(count = null) }) }
        assertEquals(mapOf("counts:D" to 1, "tallies:D" to 1), audit())
        store.update(before.id) { it.copy(adds = emptySet(), invitations = emptyMap(), relays = emptySet(), deletedItems = emptySet()) }
        assertEquals(mapOf("adds:D" to 1, "invitations:D" to 1, "relays:D" to 1, "deleted_items:D" to 2), audit())
        val left = store.read(before.id)!!
        assertTrue(left.categories.isEmpty() && left.adds.isEmpty() && left.invitations.isEmpty() && left.relays.isEmpty())
        assertTrue(left.deletedItems.isEmpty() && left.items.values.none { it.count != null })
    }

    @Test
    fun fiftyParallelUpdatesAllSurvive() = runBlocking {
        val empty = ListState(
            id = RandomStates.make(1).id, hi = 0, name = Field(Stamp(0, ZERO), ""), creatorName = Field(Stamp(0, ZERO), null),
            categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = emptySet(),
            invitations = emptyMap(), relays = emptySet(),
        )
        store.createList(empty, localFor(empty))
        coroutineScope {
            (1..50).map { n ->
                async(Dispatchers.IO) {
                    store.update(empty.id) { s ->
                        s.copy(hi = s.hi + 1, items = s.items + (Ids.next(s.items.keys) to item("item $n")))
                    }
                }
            }.awaitAll()
        }
        val result = store.read(empty.id)!!
        assertEquals(50, result.items.size)
        assertEquals(50L, result.hi)
        assertEquals((1..50).map { "item $it" }.toSet(), result.items.values.map { it.name.value }.toSet())
    }

    @Test
    fun observeEmitsTheStateAfterEveryUpdate() = runBlocking {
        val state = small()
        store.createList(state, localFor(state))
        val seen = Channel<ListState>(Channel.UNLIMITED)
        val job = launch(Dispatchers.IO) { store.observe(state.id).collect { seen.send(it) } }
        assertEquals(state, withTimeout(10_000) { seen.receive() })
        store.update(state.id) { it.copy(hi = it.hi + 1) }
        assertEquals(state.hi + 1, withTimeout(10_000) { seen.receive() }.hi)
        job.cancelAndJoin()
    }

    @Test
    fun observeOfMissingListCompletesAtOnce() = runBlocking {
        val missing = RandomStates.make(120).id
        assertEquals(emptyList<ListState>(), withTimeout(10_000) { store.observe(missing).toList() })
    }

    @Test
    fun fileDatabaseReopensWithTheSameStateAndForeignKeys() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "reopen-test.db"
        context.deleteDatabase(name)
        val state = RandomStates.make(5, full = true)
        val first = openAppDatabase(context, name)
        ListStore(first).createList(state, localFor(state))
        assertEquals(1L, foreignKeysSetting(first))
        first.close()

        val second = openAppDatabase(context, name)
        try {
            assertEquals(1L, foreignKeysSetting(second))
            val back = ListStore(second).read(state.id)!!
            assertArrayEquals(ListCodec.encode(state), ListCodec.encode(back))
            assertEquals(state, back)
        } finally {
            second.close()
            context.deleteDatabase(name)
        }
    }

    private fun foreignKeysSetting(database: AppDatabase): Long =
        database.openHelper.readableDatabase.query("PRAGMA foreign_keys").use { c -> c.moveToFirst(); c.getLong(0) }

    @Test
    fun slowCollectorEndsWithTheFinalState() = runBlocking {
        val state = small(seed = 111)
        store.createList(state, localFor(state))
        val gate = CompletableDeferred<Unit>()
        val received = CopyOnWriteArrayList<ListState>()
        val job = launch(Dispatchers.IO) {
            store.observe(state.id).collect { s ->
                received += s
                // Slow collector: holds the first value while 200 updates are written.
                if (received.size == 1) gate.await()
            }
        }
        while (received.isEmpty()) delay(5)
        // The pause keeps Room from merging the notifications: each write must reach the collector's buffer.
        repeat(200) { store.update(state.id) { it.copy(hi = it.hi + 1) }; delay(5) }
        gate.complete(Unit)
        val final = store.read(state.id)!!
        val deadline = System.currentTimeMillis() + 10_000
        while (received.lastOrNull() != final && System.currentTimeMillis() < deadline) delay(5)
        job.cancelAndJoin()
        assertEquals(final, received.lastOrNull())
    }

    @Test
    fun overviewCountsItemsToBuyAndSortsIgnoringCase() = runBlocking {
        val milk = small("Milk", toBuy = 2, seed = 101)
        val apples = small("apples", toBuy = 0, seed = 102)
        val bread = small("bread", toBuy = 1, seed = 103)
        val plorbo = small("Plorbo", toBuy = 3, seed = 104)
        val lower = small("milk", toBuy = 1, seed = 105)
        for (s in listOf(milk, apples, bread, plorbo, lower)) store.createList(s, localFor(s))
        store.changeLocal(lower.id) { it.copy(state = LocalState.LEFT) }

        val overview = withTimeout(10_000) { store.observeOverview().first() }
        assertEquals(
            listOf(
                ListOverview(apples.id, "apples", 0, LocalState.NORMAL),
                ListOverview(bread.id, "bread", 1, LocalState.NORMAL),
                ListOverview(milk.id, "Milk", 2, LocalState.NORMAL),
                ListOverview(lower.id, "milk", 1, LocalState.LEFT),
                ListOverview(plorbo.id, "Plorbo", 3, LocalState.NORMAL),
            ),
            overview,
        )
    }

    @Test
    fun deleteListLeavesNoRowInAnyTable() = runBlocking {
        val gone = RandomStates.make(7, full = true)
        val kept = small("kept", toBuy = 1, seed = 106)
        store.createList(gone, localFor(gone))
        store.createList(kept, localFor(kept))
        val tables = tableNames()
        assertTrue(tables.size >= 10)
        for (t in tables) assertTrue("table $t has rows before the delete", count(t, gone.id) > 0)

        store.deleteList(gone.id)
        for (t in tables) assertEquals("table $t", 0, count(t, gone.id))
        assertEquals(kept, store.read(kept.id))
    }

    @Test
    fun twoListsNeverMix() = runBlocking {
        val a = small("A", seed = 107)
        val b = small("B", toBuy = 2, seed = 108)
        store.createList(a, localFor(a))
        store.createList(b, localFor(b))
        store.update(a.id) { s -> s.copy(items = s.items.replaceItem(A) { it.copy(name = Field(stamp(s), "only in A")) }) }
        assertEquals(b, store.read(b.id))
        assertEquals("only in A", store.read(a.id)!!.items.getValue(A).name.value)
        store.deleteList(a.id)
        assertEquals(b, store.read(b.id))
        assertNull(store.read(a.id))
    }

    @Test
    fun localRecordChangesNeverTouchListRows() = runBlocking {
        val s = small(seed = 109)
        store.createList(s, localFor(s))
        assertEquals(localFor(s), store.local(s.id))
        installAudit()
        val changed = store.changeLocal(s.id) { it.copy(epoch = 3, state = LocalState.MOVING) }
        assertEquals(changed, store.local(s.id))
        assertEquals(mapOf("local_lists:U" to 1), audit())
        try {
            store.createList(s, localFor(s))
            fail("a second createList for the same id must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains(s.id))
        }
    }

    @Test
    fun largeListWritesAndReadsBack() = runBlocking {
        val rnd = Random(42)
        val used = HashSet<String>()
        fun id() = Ids.next(used, rnd).also { used += it }
        val members = (0 until 8).map { "%064x".format(rnd.nextLong() and Long.MAX_VALUE) }
        val categoryIds = (0 until 12).map { id() }
        val categories = categoryIds.mapIndexed { i, cid ->
            cid to CategoryRecord(Field(Stamp(1, members[0]), "Cat $i"), Field(Stamp(1, members[0]), "b$i"), Field(Stamp(1, members[0]), false))
        }.toMap()
        val items = (0 until 400).associate { i ->
            id() to ItemRecord(
                name = Field(Stamp(i.toLong(), members[i % 8]), "Item $i"),
                unit = Field(Stamp(1, members[0]), null),
                toBuy = Field(Stamp(1, members[1]), i % 2 == 0),
                buyQty = Field(Stamp(1, members[1]), (i % 5).toLong()),
                categoryId = Field(Stamp(1, members[0]), categoryIds[i % 12]),
                position = Field(Stamp(1, members[0]), "p" + i.toString(36)),
                tallies = members.associateWith { Tally(rnd.nextInt(100).toLong(), rnd.nextInt(50).toLong()) },
                count = if (i % 3 == 0) CountRecord(Stamp(2, members[2]), 7, members.associateWith { Tally(1, 0) }) else null,
            )
        }
        val marks = (0 until 2000).map { id() }.toSet()
        val state = ListState(
            id = RandomStates.make(110).id, hi = 500, name = Field(Stamp(1, members[0]), "Big"),
            creatorName = Field(Stamp(1, members[0]), "Creator"), categories = categories, items = items,
            deletedItems = marks,
            adds = members.drop(1).map { AddRecord(it, "Member", members[0], "%0128x".format(rnd.nextLong() and Long.MAX_VALUE), "BBBBBBBB") }.toSet(),
            invitations = mapOf("CCCCCCCC" to Invitation("CCCCCCCC", "A".repeat(22), 1000, false, false)),
            relays = setOf("relay.example", "nos.example"),
        )
        val t0 = System.nanoTime()
        store.createList(state, localFor(state))
        val writeMs = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        val back = store.read(state.id)!!
        val readMs = (System.nanoTime() - t1) / 1_000_000
        assertEquals(state, back)
    }

    private fun localFor(state: ListState) = LocalList(
        listId = state.id,
        creatorPub = "c".repeat(64),
        nonce = "N".repeat(21) + "A",
        ownMemberPub = "d".repeat(64),
        epoch = 0,
        state = LocalState.NORMAL,
    )

    /**
     * Invented list: item A ("AAAAAAAA") has two live tallies and a count record with two seen tallies;
     * item B is not to buy; [toBuy] more items are to buy. Overview counts [toBuy].
     */
    private fun small(name: String = "small", toBuy: Int = 1, seed: Long = 99): ListState {
        val member = "e".repeat(64)
        val other = "f".repeat(64)
        val a = ItemRecord(
            name = Field(Stamp(1, member), "Tea"),
            unit = Field(Stamp(1, member), "box"),
            toBuy = Field(Stamp(1, member), false),
            buyQty = Field(Stamp(1, member), 2),
            categoryId = Field(Stamp(1, member), CATEGORY),
            position = Field(Stamp(1, member), "b"),
            tallies = mapOf(member to Tally(3, 1), other to Tally(0, 0)),
            count = CountRecord(Stamp(2, other), 4, mapOf(member to Tally(3, 0), other to Tally(0, 0))),
        )
        val b = ItemRecord(
            name = Field(Stamp(1, member), "Bread"),
            unit = Field(Stamp(1, member), null),
            toBuy = Field(Stamp(1, member), false),
            buyQty = Field(Stamp(1, member), null),
            categoryId = Field(Stamp(1, member), CATEGORY),
            position = Field(Stamp(1, member), "c"),
            tallies = emptyMap(),
            count = null,
        )
        val extra = (0 until toBuy).associate { "CCCCCCC$it" to item("To buy $it").copy(categoryId = Field(Stamp(1, member), CATEGORY)) }
        return ListState(
            id = RandomStates.make(seed).id, hi = 7, name = Field(Stamp(1, member), name), creatorName = Field(Stamp(1, member), null),
            categories = mapOf(CATEGORY to CategoryRecord(Field(Stamp(1, member), "Pantry"), Field(Stamp(1, member), "a"), Field(Stamp(1, member), false))),
            items = mapOf(A to a, "BBBBBBBB" to b) + extra,
            deletedItems = setOf("DDDDDDDD"),
            adds = setOf(AddRecord(other, "Ann", member, "1".repeat(128), "EEEEEEEE")),
            invitations = mapOf("EEEEEEEE" to Invitation("EEEEEEEE", "B".repeat(22), 1000, false, false)),
            relays = setOf("relay.example"),
        )
    }

    private fun item(name: String) = ItemRecord(
        name = Field(Stamp(1, ZERO), name),
        unit = Field(Stamp(1, ZERO), null),
        toBuy = Field(Stamp(1, ZERO), true),
        buyQty = Field(Stamp(1, ZERO), null),
        categoryId = Field(Stamp(1, ZERO), CATEGORY),
        position = Field(Stamp(1, ZERO), "b"),
        tallies = emptyMap(),
        count = null,
    )

    private fun Map<String, ItemRecord>.replaceItem(id: String, change: (ItemRecord) -> ItemRecord): Map<String, ItemRecord> =
        this + (id to change(getValue(id)))

    private fun stamp(s: ListState) = Stamp(s.hi + 1, "9".repeat(64))

    private fun installAudit() {
        val sqlite = db.openHelper.writableDatabase
        sqlite.execSQL("CREATE TABLE audit (tbl TEXT NOT NULL, op TEXT NOT NULL)")
        for (t in tableNames()) for ((op, code) in listOf("INSERT" to "I", "UPDATE" to "U", "DELETE" to "D")) {
            sqlite.execSQL("CREATE TRIGGER audit_${t}_$code AFTER $op ON $t BEGIN INSERT INTO audit VALUES ('$t', '$code'); END")
        }
    }

    /** Row changes since the last call, as "table:I|U|D" with counts. Clears the audit table. */
    private fun audit(): Map<String, Int> {
        val sqlite = db.openHelper.writableDatabase
        val out = HashMap<String, Int>()
        sqlite.query("SELECT tbl || ':' || op FROM audit").use { c ->
            while (c.moveToNext()) out.merge(c.getString(0), 1, Int::plus)
        }
        sqlite.execSQL("DELETE FROM audit")
        return out
    }

    /** Every table of the database except Room's own bookkeeping and the audit table. */
    private fun tableNames(): List<String> {
        val out = ArrayList<String>()
        db.openHelper.readableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                "AND name NOT IN ('room_master_table', 'android_metadata', 'audit')",
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out.sorted()
    }

    private fun count(table: String, listId: String): Int = db.openHelper.readableDatabase
        .query("SELECT COUNT(*) FROM $table WHERE listId = ?", arrayOf(listId)).use { c -> c.moveToFirst(); c.getInt(0) }

    private companion object {
        const val A = "AAAAAAAA"
        const val CATEGORY = "CATEGORY"
        val ZERO = "0".repeat(64)
        val KEY_K = "a".repeat(64)
    }
}
