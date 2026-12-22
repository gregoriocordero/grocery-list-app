package app.grocerylist.ui

import android.app.Activity
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListFile
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.ReadResult
import app.grocerylist.data.exportBackup
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.addRelay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The backup behind the Move page is the Settings backup, so a shared list is in it too. */
@RunWith(RobolectricTestRunner::class)
class MoveBackupAllListsTest {
    @Test
    fun `the backup holds the shared list and the list that is not shared`() = runBlocking<Unit> {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        var keys: ByteArray? = null
        val lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        lists.create("Kept here", listOf("Dairy"))
        val shared = (lists.create("Passed on", listOf("Fruit")) as CreateResult.Created).listId
        lists.edit(shared) { s, key -> addRelay(s, key, "relay.example") }
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // FileProvider keeps the first test's folders in a static table, so its URI can fail here; the file is written either way (see ExportFilesTest).
        exportBackup(activity, lists, PhoneSettings(context))
        val file = File(context.cacheDir, "exports").listFiles()!!.single()
        val backup = (ListFile.read(file.readBytes()) as ReadResult.Ok).file as ListFile.Backup
        assertEquals(setOf("Kept here", "Passed on"), backup.lists.map { it.name }.toSet())
    }
}
