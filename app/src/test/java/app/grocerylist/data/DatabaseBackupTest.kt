package app.grocerylist.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.GroceryApp
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class DatabaseBackupTest {
    private val app = ApplicationProvider.getApplicationContext<Context>() as GroceryApp
    private val file get() = app.getDatabasePath("lists.db")
    private val root get() = File(app.filesDir, "db-backups")
    private val folders get() = root.list().orEmpty().sorted()

    @Before
    fun setUp() {
        file.parentFile!!.mkdirs()
    }

    @After
    fun tearDown() {
        file.parentFile!!.deleteRecursively()
    }

    private fun installed(code: Int) {
        @Suppress("DEPRECATION")
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).versionCode = code
    }

    /** An existing database, as 0.2.0 left it. */
    private fun database(): ByteArray {
        (openChecked(app) as OpenResult.Opened).db.close()
        app.getSharedPreferences("db_guard", Context.MODE_PRIVATE).edit().clear().commit()
        root.deleteRecursively()
        return file.readBytes()
    }

    private fun open() = (openChecked(app) as OpenResult.Opened).db.close()

    @Test
    fun `a newer version copies the database before it opens it, once`() {
        val before = database()
        File(app.noBackupFilesDir, "keys.json").writeText("invented")
        installed(300)
        open()
        assertEquals(listOf("0"), folders)
        assertArrayEquals(before, File(root, "0/lists.db").readBytes())
        assertTrue(File(root, "0").list()!!.all { it.startsWith("lists.db") })
        root.deleteRecursively()
        open()
        assertEquals(emptyList<String>(), folders)
    }

    @Test
    fun `a new installation copies nothing, also at the next update of nothing`() {
        installed(300)
        open()
        assertEquals(emptyList<String>(), folders)
    }

    @Test
    fun `at most three copies are kept`() {
        database()
        for (code in 300..304) {
            installed(code)
            open()
        }
        assertEquals(listOf("301", "302", "303"), folders)
    }

    @Test
    fun `a copy that fails leaves no half copy and the app still opens`() {
        database()
        val wal = File(file.path + "-wal").apply { writeText("x") }
        assertTrue(wal.setReadable(false))
        installed(300)
        DatabaseBackup.backupBeforeUpdate(app, file)
        wal.setReadable(true)
        wal.delete()
        assertEquals(emptyList<String>(), folders)
        assertEquals(300L, app.getSharedPreferences("db_guard", Context.MODE_PRIVATE).getLong("lastVersionCode", -1))
        open()
        // Not tried again: the file may by now be the changed one.
        assertEquals(emptyList<String>(), folders)
    }

    @Test
    fun `a database of a newer app is not copied`() {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.version = 7 }
        installed(300)
        assertEquals(OpenResult.Newer, openChecked(app))
        assertFalse(root.exists())
    }

    @Test
    fun `deleting a list removes the copies`() = runBlocking {
        database()
        installed(300)
        app.open()
        assertEquals(listOf("0"), folders)
        val id = (app.lists.create("Invented", app.settings.template()) as CreateResult.Created).listId
        app.lists.delete(id)
        assertEquals(emptyList<String>(), folders)
    }
}
