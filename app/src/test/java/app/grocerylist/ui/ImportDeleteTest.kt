package app.grocerylist.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.GroceryApp
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CategoryData
import app.grocerylist.data.ItemData
import app.grocerylist.data.ListData
import app.grocerylist.data.ListFile
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PendingImport
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The question after an import: delete the file or keep it. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class ImportDeleteTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backed = false
    private var backs = 0
    private val deleted = CopyOnWriteArrayList<Uri>()
    private var deleteResult = true
    /** Holds the first delete until the test opens it; null: deletes end at once. */
    private var hold: CountDownLatch? = null
    private val dir by lazy { File(context.filesDir, "picked").apply { mkdirs() } }
    private val defaultFlags = PickedFile.flags
    private val defaultDelete = PickedFile.delete

    private val weekend = ListData("Weekend", listOf(CategoryData("Dairy", listOf(ItemData("Oat milk", "1 l", true, 2, 0)))))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        PickedFile.flags = { _, _ -> DocumentsContract.Document.FLAG_SUPPORTS_DELETE }
        PickedFile.delete = { _, uri ->
            deleted += uri
            if (deleted.size == 1) hold?.await(UI_WAIT_MS, TimeUnit.MILLISECONDS)
            deleteResult && File(uri.path!!).delete()
        }
    }

    @After
    fun tearDown() {
        hold?.countDown()
        PendingImport(context).clear()
        dir.deleteRecursively()
        PickedFile.flags = defaultFlags
        PickedFile.delete = defaultDelete
        rule.closeAfterPage(db)
    }

    /** Keeps [file] as if the picker had picked it, and returns its address. */
    private fun keep(name: String, file: ListFile): Uri {
        val picked = Uri.fromFile(File(dir, name).apply { writeBytes(ListFile.encode(file).toByteArray(Charsets.UTF_8)) })
        assertTrue(PendingImport(context).take(context, picked) is PendingImport.Taken.Ok)
        return picked
    }

    private fun pageContent(): @androidx.compose.runtime.Composable () -> Unit = {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
            AppTheme { ImportPage(lists, settings, onBack = { backed = true; backs++; if (closes) visible.value = false }) }
        }
    }

    private fun shown(text: String): Boolean = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** True when nothing runs in the process-wide write scope: a released delete has been handled. */
    private fun writesDone() = (context as GroceryApp).writes.coroutineContext.job.children.none { it.isActive }

    /** Imports, taps Delete and leaves that delete running. */
    private fun startHeldDelete() {
        hold = CountDownLatch(1)
        import("Create list")
        rule.waitDb { shown("Keep") }
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { deleted.size == 1 }
    }

    private fun endHeldDelete() {
        hold!!.countDown()
        rule.waitDb { writesDone() }
        rule.waitForIdle()
    }

    /** Taps the page's import button, once the page has read the kept file. */
    private fun import(button: String) {
        rule.waitDb { shown(button) }
        rule.onNodeWithText(button).performClick()
    }

    private fun listCount(): Int = runBlocking { lists.observeOverview().first().size }

    private fun breakListWrites() {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER no_ins BEFORE INSERT ON lists BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END")
    }

    @Test
    fun aListAsksAfterItIsCreatedAndDeleteRemovesExactlyThisFile() {
        val picked = keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Delete the file weekend.json?") }
        assertTrue(shown("The import is done."))
        assertEquals(1, listCount())
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { backed }
        assertEquals(listOf(picked), deleted.toList())
    }

    @Test
    fun aTemplateAsksAfterItIsReplaced() {
        keep("names.json", ListFile.Template(listOf("Fruit")))
        rule.setContent(pageContent())
        import("Replace template")
        rule.waitDb { shown("Delete the file names.json?") }
        assertEquals(listOf("Fruit"), settings.template())
    }

    @Test
    fun aBackupNeverAsks() {
        keep("backup.json", ListFile.Backup(listOf("Dairy"), listOf(weekend)))
        rule.setContent(pageContent())
        import("Create all lists")
        rule.waitDb { backed }
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
    }

    @Test
    fun noQuestionWithoutTheDeleteFlag() {
        PickedFile.flags = { _, _ -> 0 }
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { backed }
        assertEquals(1, listCount())
        assertEquals(emptyList<Uri>(), deleted.toList())
    }

    @Test
    fun noQuestionWhenTheProviderGivesNoAccess() {
        PickedFile.flags = defaultFlags // a file:// address the app holds no provider access for
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { backed }
        assertFalse(shown("Keep"))
    }

    @Test
    fun noQuestionAfterAFailedImport() {
        keep("weekend.json", ListFile.One(weekend))
        breakListWrites()
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Nothing was created. Your lists are unchanged.") }
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertTrue(PendingImport(context).load() != null)
    }

    @Test
    fun keepLeavesTheFileAndClosesThePage() {
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        rule.onNodeWithText("Keep").performClick()
        rule.waitDb { backed }
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertEquals(1, listCount())
    }

    @Test
    fun aFailedDeleteSaysSoAndTheListIsThere() {
        deleteResult = false
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Delete") }
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { shown("The import is done, but the file could not be deleted.") }
        assertEquals(1, listCount())
        assertFalse(backed)
        rule.onNodeWithText("OK").performClick()
        rule.waitDb { backed }
    }

    @Test
    fun theQuestionSurvivesARotation() {
        val picked = keep("weekend.json", ListFile.One(weekend))
        val tester = StateRestorationTester(rule)
        tester.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        tester.emulateSavedInstanceStateRestore()
        rule.waitDb { shown("Delete the file weekend.json?") }
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { backed }
        assertEquals(listOf(picked), deleted.toList())
        assertEquals(1, listCount())
    }

    @Test
    fun aDoubleTapOnCreateImportsOnce() {
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.onNodeWithText("Create list").performClick()
        rule.waitDb { shown("Keep") }
        rule.waitForIdle()
        assertEquals(1, listCount())
        assertNull(PendingImport(context).load())
    }

    @Test
    fun aLongFileNameIsCutInTheMiddleWithItsExtensionKept() {
        val long = "a".repeat(190) + ".json"
        keep(long, ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        assertTrue(shown("Delete the file ${shortFileName(long)}?"))
        assertTrue(shown("Delete"))
        assertEquals(40, shortFileName(long).length)
        assertTrue(shortFileName(long).endsWith("….json"))
        assertEquals("short.json", shortFileName("short.json"))
    }

    private val visible = mutableStateOf(true)
    /** True: onBack removes the page, as the app's navigation does. */
    private var closes = false

    /** A phone whose settings write fails: the template is not replaced. */
    private class FailingPrefs(private val inner: android.content.SharedPreferences) : android.content.SharedPreferences by inner {
        override fun edit(): android.content.SharedPreferences.Editor {
            val e = inner.edit()
            return object : android.content.SharedPreferences.Editor by e {
                override fun commit(): Boolean { e.clear(); return false }
                override fun apply() { commit() }
            }
        }
    }

    @Test
    fun aFileChangedAfterThePickIsNotDeletedAndNoQuestionIsAsked() {
        keep("weekend.json", ListFile.One(weekend))
        File(dir, "weekend.json").writeBytes("changed by a cloud app".toByteArray())
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { backed }
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertEquals(1, listCount())
        assertTrue(File(dir, "weekend.json").exists())
    }

    @Test
    fun aFileChangedWhileTheQuestionIsOpenIsNotDeletedAndSaysSo() {
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        File(dir, "weekend.json").writeBytes("changed by a cloud app".toByteArray())
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { shown("The import is done, but the file could not be deleted.") }
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertEquals(1, listCount())
        assertFalse(backed)
        rule.onNodeWithText("OK").performClick()
        rule.waitDb { backed }
    }

    @Test
    fun aStaleAddressOfAnotherFileGivesNoQuestion() {
        keep("weekend.json", ListFile.One(weekend))
        val other = File(dir, "other.json").apply { writeBytes("another file".toByteArray()) }
        File(context.filesDir, "pending-import.uri").writeText(Uri.fromFile(other).toString(), Charsets.UTF_8)
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { backed }
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertTrue(other.exists())
    }

    @Test
    fun aKeptFileWithoutAnAddressImportsWithoutAQuestion() {
        keep("weekend.json", ListFile.One(weekend))
        File(context.filesDir, "pending-import.uri").delete()
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { backed }
        assertEquals(1, listCount())
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
    }

    @Test
    fun aTemplateThatCannotBeSavedGivesNoQuestion() {
        settings = PhoneSettings(context, FailingPrefs(context.getSharedPreferences("import-delete-full", Context.MODE_PRIVATE)))
        keep("names.json", ListFile.Template(listOf("Fruit")))
        rule.setContent(pageContent())
        import("Replace template")
        rule.waitDb { shown("Nothing was created. Your lists are unchanged.") }
        assertFalse(shown("Keep"))
        assertEquals(emptyList<Uri>(), deleted.toList())
        assertTrue(PendingImport(context).load() != null)
    }

    @Test
    fun aDoubleTapOnDeleteDeletesOnce() {
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        // Both taps before a recomposition could hide the button.
        val tap = rule.onNodeWithText("Delete").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread { tap(); tap() }
        rule.waitDb { backed && writesDone() }
        assertEquals(1, deleted.size)
        assertEquals(1, backs)
    }

    @Test
    fun backDuringADeleteLeavesTheNextImportPageOpen() = aDeleteEndsUnderTheNextPage {
        rule.onNodeWithContentDescription("Back").performClick()
    }

    /** The system Back removes the page without the page's own close. */
    @Test
    fun systemBackDuringADeleteLeavesTheNextImportPageOpen() = aDeleteEndsUnderTheNextPage { visible.value = false }

    private fun aDeleteEndsUnderTheNextPage(goBack: () -> Unit) {
        closes = true
        var page by mutableStateOf(1)
        val first = keep("weekend.json", ListFile.One(weekend))
        rule.setContent { if (visible.value) key(page) { pageContent()() } }
        startHeldDelete()
        goBack()
        rule.waitForIdle()
        val second = keep("second.json", ListFile.One(weekend))
        page = 2
        visible.value = true
        import("Create list")
        rule.waitDb { shown("Keep") }
        val before = backs
        endHeldDelete()
        assertEquals(before, backs)
        assertTrue(shown("Delete the file second.json?"))
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { backs == before + 1 }
        assertEquals(listOf(first, second), deleted.toList())
    }

    @Test
    fun deleteAfterARotationDuringADeleteOnlySaysItFailed() {
        keep("weekend.json", ListFile.One(weekend))
        val tester = StateRestorationTester(rule)
        tester.setContent(pageContent())
        startHeldDelete()
        tester.emulateSavedInstanceStateRestore()
        rule.waitDb { shown("Keep") } // the accepted limit: asked again while the first delete runs
        endHeldDelete()
        assertFalse(backed)
        rule.onNodeWithText("Delete").performClick()
        rule.waitDb { shown("The import is done, but the file could not be deleted.") }
        assertEquals(1, deleted.size)
        assertEquals(1, listCount())
        rule.onNodeWithText("OK").performClick()
        rule.waitDb { backed }
    }

    @Test
    fun aKeepAndABackTapCloseThePageOnce() {
        keep("weekend.json", ListFile.One(weekend))
        rule.setContent(pageContent())
        import("Create list")
        rule.waitDb { shown("Keep") }
        rule.onNodeWithText("Keep").performClick()
        rule.waitDb { backed }
        rule.onNodeWithContentDescription("Back").performClick() // the page's own Back button, still composed in this test
        rule.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun aLongNameWithAnEmojiIsNotCutInsideIt() {
        val head = shortFileName("a" + "\uD83D\uDED2".repeat(50) + ".json").substringBefore("…")
        assertFalse(Character.isHighSurrogate(head.last()))
    }
}
