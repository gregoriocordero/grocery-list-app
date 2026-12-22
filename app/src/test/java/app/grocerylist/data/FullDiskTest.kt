package app.grocerylist.data

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.renameList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** A full disk or an I/O error, made real: SQL that aborts every write, and files that cannot be written. */
@RunWith(RobolectricTestRunner::class)
class FullDiskTest {
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var context: Context
    private var keys: ByteArray? = null
    private val weekend = ListData("Zorblax", listOf(CategoryData("Wibble", listOf(ItemData("Frob", null, true, 1, 0)))))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun breakWrites() {
        val sql = db.openHelper.writableDatabase
        for (table in listOf("lists", "categories", "items")) {
            sql.execSQL("CREATE TRIGGER no_ins_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END")
            sql.execSQL("CREATE TRIGGER no_upd_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END")
            sql.execSQL("CREATE TRIGGER no_del_$table BEFORE DELETE ON $table BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END")
        }
    }

    private fun count(table: String): Int = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun `an edit on a full disk says so and changes nothing`() = runBlocking<Unit> {
        val id = (lists.create("Before", listOf("Dairy")) as CreateResult.Created).listId
        val before = requireNotNull(lists.store.read(id))
        breakWrites()
        assertEquals(EditResult.SaveFailed, lists.edit(id) { s, me -> renameList(s, me, "After") })
        assertEquals(before, lists.store.read(id))
    }

    @Test
    fun `a new list on a full disk is not created and leaves no key`() = runBlocking<Unit> {
        breakWrites()
        assertEquals(CreateResult.Failed, lists.create("Nope", listOf("Dairy")))
        assertEquals(0, count("lists"))
        assertEquals(emptySet<String>(), lists.readableTokens())
    }

    @Test
    fun `an import on a full disk creates nothing and leaves no key`() = runBlocking<Unit> {
        breakWrites()
        assertEquals(CreateAllResult.Failed, lists.createAll(listOf(weekend, weekend)))
        assertEquals(0, count("lists"))
        assertEquals(emptySet<String>(), lists.readableTokens())
    }

    @Test
    fun `deleting on a full disk keeps the list and its key`() = runBlocking<Unit> {
        val id = (lists.create("Stay", listOf("Dairy")) as CreateResult.Created).listId
        breakWrites()
        assertEquals(DeleteResult.Failed, lists.delete(id))
        assertEquals(1, count("lists"))
        assertTrue(id in lists.readableTokens()!!)
    }

    @Test
    fun `a picked file that cannot be kept is not kept, and nothing stays half written`() {
        val pending = PendingImport(context)
        File(context.filesDir, "pending-import.json").mkdirs() // a directory where the file goes: the write fails
        val src = File(context.filesDir, "src.json").apply {
            writeBytes(ListFile.encode(ListFile.Template(listOf("Dairy"))).toByteArray())
        }
        assertEquals(PendingImport.Taken.NotKept, pending.take(context, android.net.Uri.fromFile(src)))
        assertFalse(File(context.filesDir, "pending-import.name").exists())
    }

    @Test
    fun `an export that cannot be written is deleted and reported`() {
        assertNull(ExportFiles(context).write("sub/missing-folder.json", ListFile.Template(listOf("Dairy"))))
        assertEquals(0, File(context.cacheDir, "exports").listFiles()?.size ?: 0)
    }

    /** A phone whose commit fails: the stored value is the old one and the page can show it. */
    private class FailingPrefs(private val inner: SharedPreferences, var fail: Boolean) : SharedPreferences by inner {
        override fun edit(): SharedPreferences.Editor {
            val e = inner.edit()
            return object : SharedPreferences.Editor by e {
                override fun commit(): Boolean { if (fail) { e.clear(); return false }; return e.commit() }
            }
        }
    }

    @Test
    fun `a setting that cannot be written reports it and keeps the old value`() = runBlocking<Unit> {
        val prefs = FailingPrefs(context.getSharedPreferences("test-phone", Context.MODE_PRIVATE), fail = false)
        val settings = PhoneSettings(context, prefs)
        assertTrue(settings.setInventoryOn(false))
        prefs.fail = true
        assertFalse(settings.setInventoryOn(true))
        assertFalse(settings.inventoryOn)
        assertFalse(settings.setTemplate(listOf("Mint")))
        assertEquals(null, settings.savedTemplate())
    }
}
