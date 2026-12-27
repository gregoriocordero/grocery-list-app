package app.grocerylist

import app.grocerylist.ui.UI_WAIT_MS
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.CreateResult
import app.grocerylist.data.EditResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.openAppDatabase
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.renameList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The real files, not memory: the app's own database (lists.db) and key file (keys.json in noBackupFilesDir).
 * A "kill" here means that nothing is closed: the next handles open the same files as a new process would.
 */
@RunWith(RobolectricTestRunner::class)
class AppRestartTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app get() = context as GroceryApp
    private val keyFile get() = java.io.File(app.noBackupFilesDir, KeyFile.FILE_NAME)
    private val dbFile get() = context.getDatabasePath("lists.db")

    /** Handles that a second process would open on the same files. */
    private fun reopened() = Lists(ListStore(openAppDatabase(context)), KeyFile.inDirectory(app.noBackupFilesDir))

    @Test
    fun `an empty phone starts, a list is made, the app is killed and the list opens again`() = runBlocking<Unit> {
        assertFalse(dbFile.exists())
        assertFalse(keyFile.exists())
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor { rule.onAllNodesWithText("Welcome").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Welcome").assertIsDisplayed()
        rule.onNodeWithText("Start").performClick()
        waitFor { app.settings.firstStartDone }
        assertTrue(app.settings.firstStartDone)
        rule.onNodeWithText("No lists yet. Tap New list, or import a file.").assertIsDisplayed()

        val id = (app.lists.create("Zorblax weekend", listOf("Wibble shelf")) as CreateResult.Created).listId
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Zorblax weekend").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Zorblax weekend").assertIsDisplayed()
        assertTrue(dbFile.exists())
        assertTrue(keyFile.exists())
        scenario.close()

        // Killed: nothing of the first handles is closed. A second process opens the files.
        val second = reopened()
        val state = requireNotNull(second.store.read(id))
        assertEquals("Zorblax weekend", state.name.value)
        assertEquals(listOf("Wibble shelf"), state.categories.values.map { it.name.value })
        assertEquals(EditResult.Done::class, second.edit(id) { s, me -> renameList(s, me, "Zorblax later") }::class)
        assertEquals("Zorblax later", requireNotNull(app.lists.store.read(id)).name.value)
    }

    @Test
    fun `a list made by an earlier run is on the screen when the app starts`() = runBlocking<Unit> {
        val earlier = reopened()
        val id = (earlier.create("Frumious stock", emptyList()) as CreateResult.Created).listId
        PhoneSettings(context).firstStartDone = true

        ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Frumious stock").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Frumious stock").assertIsDisplayed()
        assertEquals(EditResult.Done::class, app.lists.edit(id) { s, me -> renameList(s, me, "Frumious again") }::class)
        assertEquals("Frumious again", requireNotNull(earlier.store.read(id)).name.value)
    }

    /** The main looper runs only while the test is idle, and the start opens the database off the main thread. */
    private fun waitFor(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(20) }
    }

    @Test
    fun `a database that cannot be opened shows its page, deletes nothing, and Try again works after the space is free`() {
        dbFile.parentFile!!.mkdirs()
        dbFile.mkdirs() // an I/O error: a directory where the file goes
        ActivityScenario.launch(MainActivity::class.java)
        val text = "Free some space on this phone, then try again. Your lists are still there."
        waitFor { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
        assertTrue(dbFile.isDirectory)
        dbFile.delete() // the space is free again
        rule.onNodeWithText("Try again").performClick()
        waitFor { rule.onAllNodesWithText("Welcome").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Welcome").assertIsDisplayed()
    }

    @Test
    fun `a database from a newer version shows its page and stays`() {
        dbFile.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { it.version = 9 }
        val before = dbFile.readBytes()
        ActivityScenario.launch(MainActivity::class.java)
        val text = "Your lists were saved by a newer version of this app. Install the newest version to open them."
        waitFor { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
        assertTrue(before.contentEquals(dbFile.readBytes()))
    }

    @Test
    fun `a damaged database shows its page and stays`() {
        dbFile.parentFile!!.mkdirs()
        val junk = ByteArray(4096) { (it % 200).toByte() }
        dbFile.writeBytes(junk)
        ActivityScenario.launch(MainActivity::class.java)
        waitFor { rule.onAllNodesWithText("Your lists cannot be opened").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Your lists cannot be opened").assertIsDisplayed()
        assertTrue(junk.contentEquals(dbFile.readBytes()))
    }
}
