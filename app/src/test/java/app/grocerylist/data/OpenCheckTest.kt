package app.grocerylist.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Real database files: a file that cannot be opened is never deleted, changed or made anew. */
@RunWith(RobolectricTestRunner::class)
class OpenCheckTest {
    private lateinit var context: Context
    private lateinit var file: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        file = context.getDatabasePath("lists.db").also { it.parentFile!!.mkdirs() }
    }

    @After
    fun tearDown() {
        file.parentFile!!.deleteRecursively()
    }

    private fun sqlite(version: Int, sql: String = "CREATE TABLE other (x INTEGER)") {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            sql.split(";").forEach { db.execSQL(it) }
            db.version = version
        }
    }

    @Test
    fun `no file yet opens a new database`() {
        val r = openChecked(context)
        assertTrue(r is OpenResult.Opened)
        (r as OpenResult.Opened).db.close()
        assertTrue(file.exists())
    }

    @Test
    fun `a database of a newer version is refused and stays as it was`() {
        sqlite(version = 7)
        val before = file.readBytes()
        assertEquals(OpenResult.Newer, openChecked(context))
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun `a database with another schema is refused and its data stays`() {
        sqlite(version = 1, sql = "CREATE TABLE other (x INTEGER); INSERT INTO other VALUES (42)")
        assertEquals(OpenResult.Newer, openChecked(context))
        // Room may switch the journal mode before it finds the schema: the data is what must stay.
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT x FROM other", null).use { c -> assertTrue(c.moveToFirst()); assertEquals(42, c.getInt(0)) }
            assertEquals(1, db.version)
        }
    }

    @Test
    fun `a damaged file is reported and not deleted`() {
        val junk = ByteArray(4096) { (it * 31 % 251).toByte() }
        file.writeBytes(junk)
        assertEquals(OpenResult.Damaged, openChecked(context))
        assertTrue(file.exists())
        assertArrayEquals(junk, file.readBytes())
    }

    @Test
    fun `room itself does not delete a damaged file either`() {
        val junk = ByteArray(4096) { (it * 17 % 251).toByte() }
        file.writeBytes(junk)
        val db = openAppDatabase(context)
        runCatching { db.openHelper.writableDatabase }
        runCatching { db.close() }
        assertTrue(file.exists())
        assertArrayEquals(junk, file.readBytes())
    }

    @Test
    fun `a file that cannot be reached is reported as cannot open and nothing is made anew`() {
        file.mkdirs() // a directory where the file goes: an I/O error
        assertEquals(OpenResult.CannotOpen, openChecked(context))
        assertTrue(file.isDirectory)
    }
}
