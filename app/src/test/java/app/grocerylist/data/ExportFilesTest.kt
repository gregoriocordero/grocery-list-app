package app.grocerylist.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.GroceryApp
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Export files in the cache folder: old ones go, and a backup holds every list. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class ExportFilesTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private val names = ListFile.Template(listOf("Dairy"))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun oldFile(name: String, ageMillis: Long) = File(dir, name).apply {
        writeText("{}")
        setLastModified(System.currentTimeMillis() - ageMillis)
    }

    /** FileProvider keeps the folders of the first test's app in a static table: its URI fails in later tests, the file does not. */
    private fun writeIgnoringUri(name: String) { runCatching { ExportFiles(context).write(name, names) } }

    @Test
    fun `the next export deletes the older ones`() {
        val old = oldFile("older-2026-01-01.json", 1_000)
        writeIgnoringUri("new-2026-01-02.json")
        assertFalse(old.exists())
        assertEquals(listOf("new-2026-01-02.json"), dir.list()!!.toList())
    }

    @Test
    fun `files older than a day are deleted, newer ones stay`() {
        val old = oldFile("old.json", ExportFiles.DAY_MILLIS + 60_000)
        val fresh = oldFile("fresh.json", ExportFiles.DAY_MILLIS - 60_000)
        ExportFiles(context).deleteOld()
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun `the start of the app deletes files older than a day`() {
        val old = oldFile("old.json", 2 * ExportFiles.DAY_MILLIS)
        (context as GroceryApp).onCreate()
        val end = System.currentTimeMillis() + 5_000
        while (old.exists() && System.currentTimeMillis() < end) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        assertFalse(old.exists())
    }

    @Test
    fun `a failed export leaves no file`() {
        assertEquals(null, ExportFiles(context).write("missing-folder/x.json", names))
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun `inventory is on at the first start`() {
        context.getSharedPreferences("phone", Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue(PhoneSettings(context).inventoryOn)
    }

    @Test
    fun `a backup holds every list, the last one too, and the template`() = runBlocking<Unit> {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        var keys: ByteArray? = null
        val lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        val settings = PhoneSettings(context)
        try {
            val titles = listOf("Alpha shop", "Beta shop", "Gamma shop")
            titles.forEach { lists.create(it, listOf("Wibble")) }
            writeBackup(context, lists, settings) // the file is what counts; see writeIgnoringUri
            val file = dir.listFiles()!!.single()
            val read = ListFile.read(file.readBytes())
            val backup = (read as ReadResult.Ok).file as ListFile.Backup
            assertEquals(titles.sorted(), backup.lists.map { it.name }.sorted())
            assertEquals(settings.template(), backup.template)
        } finally {
            db.close()
        }
    }
}
