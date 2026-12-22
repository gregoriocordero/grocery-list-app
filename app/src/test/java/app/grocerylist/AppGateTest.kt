package app.grocerylist

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.OpenResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A database that cannot be opened (here: one of a newer version): no sync, no scheduled work and no job a page starts
 * runs, and the file stays as it was. The worker's entry point is [GroceryApp.syncShared]. Invented data only.
 */
@RunWith(RobolectricTestRunner::class)
class AppGateTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app get() = context as GroceryApp
    private val file get() = context.getDatabasePath("lists.db")

    @Before
    fun setUp() {
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.execSQL("CREATE TABLE other (x INTEGER)"); it.version = 7 }
    }

    @After
    fun tearDown() {
        file.parentFile!!.deleteRecursively()
    }

    @Test
    fun `nothing starts before the database is open`() = runBlocking<Unit> {
        val before = file.readBytes()
        assertEquals(OpenResult.Newer, app.open())
        app.syncShared()
        app.sharingChanged()
        var ran = false
        app.inApp { ran = true }
        Thread.sleep(300) // inApp runs in the app's own scope
        assertFalse("a job ran on a database that is not open", ran)
        assertArrayEquals(before, file.readBytes())
    }
}
