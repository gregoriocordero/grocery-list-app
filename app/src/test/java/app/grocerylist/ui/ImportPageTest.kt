package app.grocerylist.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The Import page. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class ImportPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private val dir by lazy { File(context.filesDir, "picked").apply { mkdirs() } }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        PendingImport(context).clear()
        dir.deleteRecursively()
        rule.closeAfterPage(db)
    }

    private val backup = ListFile.Backup(
        template = listOf("Dairy"),
        lists = listOf(
            ListData("Weekend", listOf(CategoryData("Dairy", listOf(ItemData("Oat milk", "1 l", true, 2, 0))))),
            ListData("Trip", listOf(CategoryData("Shelf", listOf(ItemData("Tea", null, true, null, 3))))),
        ),
    )

    /** Keeps [file] as if it was picked, the way the picker does. */
    private fun keep(name: String, file: ListFile) {
        val picked = Uri.fromFile(File(dir, name).apply { writeBytes(ListFile.encode(file).toByteArray(Charsets.UTF_8)) })
        assertTrue(PendingImport(context).take(context, picked) is PendingImport.Taken.Ok)
    }

    private var backed = false

    private fun pageContent(): @androidx.compose.runtime.Composable () -> Unit = {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
            AppTheme { ImportPage(lists, settings, onBack = { backed = true }) }
        }
    }

    private fun showPage() {
        rule.setContent(pageContent())
        awaitFile()
    }

    /** The page reads the kept file on a background thread. */
    private fun awaitFile() {
        rule.awaitNode(androidx.compose.ui.test.hasText("Cancel"))
    }

    private fun listCount(): Int = runBlocking { lists.observeOverview().first().size }

    @Test
    fun `a double tap on Create all lists makes the lists once`() {
        keep("backup.json", backup)
        showPage()
        rule.onNodeWithText("Create all lists").performClick()
        rule.onNodeWithText("Create all lists").performClick()
        rule.waitUntil(UI_WAIT_MS) { listCount() >= 2 }
        rule.waitForIdle()
        assertEquals(2, listCount())
    }

    @Test
    fun aListFileShowsItsCountsAndCreatesOneList() {
        keep("weekend.json", ListFile.One(backup.lists.first()))
        showPage()
        rule.onNodeWithText("File: weekend.json").assertExists()
        rule.onNodeWithText("Create list").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        assertEquals(listOf("Weekend"), listNames())
        assertEquals(null, PendingImport(context).load())
    }

    @Test
    fun aTemplateFileReplacesTheTemplate() {
        keep("names.json", ListFile.Template(listOf("Fruit", "Bread")))
        showPage()
        rule.onNodeWithText("Replace template").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        assertEquals(listOf("Fruit", "Bread"), settings.template())
        assertEquals(0, listCount())
    }

    @Test
    fun aBackupShowsEveryListAndCreatesAllOfThemWithTheTemplateUnchanged() {
        settings.saveTemplate(listOf("Keep me"))
        keep("backup.json", backup)
        showPage()
        rule.onNodeWithText("Weekend").assertExists()
        rule.onNodeWithText("Trip").assertExists()
        rule.onNodeWithText("Also replace the template").assertIsOff()
        rule.onNodeWithText("Create all lists").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        assertEquals(listOf("Trip", "Weekend"), listNames())
        assertEquals(listOf("Keep me"), settings.template())
    }

    @Test
    fun aBackupWithAlsoReplaceTheTemplateTickedReplacesIt() {
        keep("backup.json", backup)
        showPage()
        rule.onNodeWithText("Also replace the template").performClick()
        rule.onNodeWithText("Create all lists").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        assertEquals(listOf("Dairy"), settings.template())
        assertEquals(2, listCount())
    }

    @Test
    fun aBackupShownForAListCreatesNothingUntilAButtonIsTapped() {
        keep("backup.json", backup)
        showPage()
        rule.waitForIdle()
        assertEquals(0, listCount())
        assertFalse(backed)
        assertTrue(PendingImport(context).load() != null)
    }

    @Test
    fun cancelChangesNothingAndForgetsTheFile() {
        settings.saveTemplate(listOf("Keep me"))
        keep("backup.json", backup)
        showPage()
        rule.awaitNode(androidx.compose.ui.test.hasText("Cancel")).performScrollTo().performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        assertEquals(0, listCount())
        assertEquals(listOf("Keep me"), settings.template())
        assertEquals(null, PendingImport(context).load())
    }

    @Test
    fun rotationKeepsTheFileTheTickAndNothingIsCreatedTwice() {
        keep("backup.json", backup)
        val tester = StateRestorationTester(rule)
        tester.setContent(pageContent())
        awaitFile()
        rule.onNodeWithText("Also replace the template").performClick()
        tester.emulateSavedInstanceStateRestore()
        awaitFile()
        rule.onNodeWithText("File: backup.json").assertExists()
        rule.onNodeWithText("Create all lists").performClick()
        rule.onNodeWithText("Create all lists").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        rule.waitForIdle()
        assertEquals(2, listCount())
        assertEquals(listOf("Dairy"), settings.template())
    }

    @Test
    fun processDeathAfterTheTapCreatesNothingTwice() {
        keep("backup.json", backup)
        val tester = StateRestorationTester(rule)
        tester.setContent(pageContent())
        awaitFile()
        rule.onNodeWithText("Create all lists").performClick()
        rule.waitUntil(UI_WAIT_MS) { backed }
        // the new process: the file is gone, the page has nothing to apply
        tester.emulateSavedInstanceStateRestore()
        rule.awaitNode(androidx.compose.ui.test.hasText("The file cannot be opened.")).assertExists()
        assertEquals(2, listCount())
    }

    private fun listNames(): List<String> = runBlocking { lists.observeOverview().first().map { it.name }.sorted() }
}
