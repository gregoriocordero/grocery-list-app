package app.grocerylist.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.groups
import app.grocerylist.shared.renameItem
import app.grocerylist.shared.stock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * FROZEN. Storage format 1: a key file and a database file made by the first release (resources frozen/keys-v1.json and
 * frozen/lists-v1.db, made by FrozenSamplesMaker). Every later build must open copies of them and read every value.
 * A change of the format needs a new version number, a tested migration, and new files next to these: never edit or
 * remake these two, never loosen this test. The branch with sharing takes this test and the files over unchanged.
 */
@RunWith(RobolectricTestRunner::class)
class FrozenSamplesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Context
    private var db: AppDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        db?.close()
    }

    private fun resource(name: String): ByteArray =
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("frozen/$name")) { "missing resource frozen/$name" }.use { it.readBytes() }

    /** A copy of the frozen database in the place where the app keeps its database, opened the way the app opens it. */
    private fun openCopy(): AppDatabase {
        context.getDatabasePath("frozen.db").apply { parentFile!!.mkdirs(); writeBytes(resource("lists-v1.db")) }
        return openAppDatabase(context, "frozen.db").also { db = it }
    }

    private fun keyCopy(): KeyFile {
        File(tmp.root, KeyFile.FILE_NAME).writeBytes(resource("keys-v1.json"))
        return KeyFile.inDirectory(tmp.root)
    }

    @Test
    fun `the key file of the first release opens and every key is there`() {
        val loaded = keyCopy().load()
        val data = (loaded as KeyFile.Load.Ok).data
        assertEquals(null, data.move)
        assertEquals(emptyMap<String, Any>(), data.joins)
        val expected = FrozenSample.keyData()
        assertEquals(expected.lists.keys, data.lists.keys)
        for ((token, want) in expected.lists) {
            val got = data.lists.getValue(token)
            assertArrayEquals(want.member, got.member)
            assertEquals(want.current, got.current)
            assertEquals(want.keys.keys, got.keys.keys)
            for ((epoch, key) in want.keys) assertArrayEquals(key, got.keys.getValue(epoch))
        }
        assertEquals(3, data.lists.size)
        assertEquals(listOf(1L, 2L, 3L), data.lists.values.map { it.current }.sorted())
    }

    @Test
    fun `the key file of the first release holds exactly the keys v, lists, move and joins`() {
        val root = JSONObject(String(resource("keys-v1.json"), Charsets.UTF_8))
        assertEquals(setOf("v", "lists", "move", "joins"), root.keys().asSequence().toSet())
        assertEquals(1, root.getInt("v"))
        assertTrue(root.isNull("move"))
        assertEquals(0, root.getJSONObject("joins").length())
    }

    @Test
    fun `the code still writes the key file byte for byte as the first release did`() {
        assertArrayEquals(resource("keys-v1.json"), KeyFile.encode(FrozenSample.keyData()))
    }

    @Test
    fun `an opened key file can be changed and keeps what it held`() {
        val k = keyCopy()
        val token = FrozenSample.lists()[0].state.id
        k.update { it.copy(lists = it.lists - token) }
        val after = (KeyFile.inDirectory(tmp.root).load() as KeyFile.Load.Ok).data
        assertEquals(FrozenSample.keyData().lists.keys - token, after.lists.keys)
    }

    @Test
    fun `the database of the first release opens and every value is there`() = runBlocking<Unit> {
        val store = ListStore(openCopy())
        for (one in FrozenSample.lists()) {
            assertEquals(one.state, store.read(one.state.id))
            assertEquals(one.local, store.local(one.state.id))
        }
        assertEquals(FrozenSample.lists().map { it.state }.sortedBy { it.id }, store.readAll().sortedBy { it.id })
        assertEquals(
            FrozenSample.lists().map { it.state.name.value }.sortedBy { it.lowercase() },
            store.observeOverview().first().map { it.name },
        )
    }

    @Test
    fun `stock, order, deleted items and the moved item read as they were stored`() = runBlocking<Unit> {
        val store = ListStore(openCopy())
        val pantry = requireNotNull(store.read(FrozenSample.lists()[0].state.id))
        assertEquals(7L, stock(pantry, "ITMFROBM").total)
        val negative = stock(pantry, "ITMQUORK")
        assertEquals(-2L, negative.total)
        assertEquals(0L, negative.shown)
        assertEquals(setOf("ITMGONE1", "ITMGONE2"), pantry.deletedItems)
        // Made in the order Wibble, Snorf, Quux; the order is now Quux, Snorf, Wibble. "Frob Mix" was moved into Quux.
        val shown = groups(pantry)
        assertEquals(listOf("CATQUUXD", "CATSNORF", "CATWIBBL"), shown.map { it.categoryId })
        assertEquals(listOf("ITMFROBM"), shown[0].items)
        assertEquals(listOf("ITMQUORK", "ITMZIPPY"), shown[1].items)
        assertEquals("CATQUUXD", pantry.items.getValue("ITMFROBM").categoryId.value)
    }

    @Test
    fun `the first release's database is the database this build creates`() {
        val copy = openCopy().also { it.openHelper.writableDatabase }
        val fresh = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            fun tables(d: AppDatabase) = d.openHelper.readableDatabase.query(
                "SELECT name, sql FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%' ORDER BY name",
            ).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) to c.getString(1) else null }.toList() }
            assertEquals(tables(fresh), tables(copy))
            fun hash(d: AppDatabase) = d.openHelper.readableDatabase.query("SELECT identity_hash FROM room_master_table").use { c -> c.moveToFirst(); c.getString(0) }
            assertEquals(hash(fresh), hash(copy))
            val schema = JSONObject(File("schemas/app.grocerylist.data.AppDatabase/1.json").readText())
            assertEquals(1, schema.getJSONObject("database").getInt("version"))
            assertEquals(schema.getJSONObject("database").getString("identityHash"), hash(copy))
            assertEquals(1, copy.openHelper.readableDatabase.version)
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `an opened copy can be edited and the edit is stored`() = runBlocking<Unit> {
        val store = ListStore(openCopy())
        val keys = keyCopy()
        val lists = Lists(store, keys)
        val one = FrozenSample.lists()[1]
        val result = lists.edit(one.state.id) { s, me -> renameItem(s, me, "ITMNOODL", "Noodle, new") }
        assertTrue(result.toString(), result is EditResult.Done)
        assertEquals("Noodle, new", requireNotNull(store.read(one.state.id)).items.getValue("ITMNOODL").name.value)
    }
}
