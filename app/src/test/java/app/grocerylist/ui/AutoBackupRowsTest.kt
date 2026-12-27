package app.grocerylist.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.backup.AutoBackup
import app.grocerylist.backup.BackupEvery
import app.grocerylist.backup.OneFileProvider
import app.grocerylist.backup.newerBackupBytes
import app.grocerylist.data.ListData
import app.grocerylist.data.ListFile
import app.grocerylist.data.PhoneSettings
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.onAllNodesWithText
import androidx.activity.ComponentDialog
import org.robolectric.shadows.ShadowDialog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class AutoBackupRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var picks = 0

    @Before
    fun setUp() {
        Robolectric.setupContentProvider(OneFileProvider::class.java, "autobackup.test")
        OneFileProvider.file = File(context.cacheDir, "picked.json").apply { writeText("") }
        OneFileProvider.denied = false
    }

    /** The system's file picker: the person picks the test file at once. */
    private val picker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                picks++
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(OneFileProvider.URI))
            }
        }
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performScrollTo().performClick()
        rule.waitForIdle()
    }

    /** The run is started after the file was read off the main thread: the main looper has to run it. */
    private fun idleUntil(done: () -> Boolean) = rule.waitUntil(UI_WAIT_MS) { shadowOf(Looper.getMainLooper()).idle(); done() }

    private fun shown(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertExists()

    @Test
    fun `the file is picked once, the page shows success and failure, and Off forgets it`() {
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                AppTheme { SettingsPage(PhoneSettings(context), emptyLists(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
            }
        }
        shown("It holds no keys and no members, and it is not encrypted.")
        tap("Automatic backup")
        rule.onNodeWithText("Every day").performClick()
        rule.waitForIdle()
        // The page learns of the run through a prefs listener posted to the main looper: wait for the text itself.
        waitFor("Last backup:")
        shown("File: backup.json")
        shown("Last backup:")

        tap("Automatic backup")
        rule.onNodeWithText("Every week").performClick()
        rule.waitForIdle()
        assertEquals(BackupEvery.WEEKLY, AutoBackup.frequency(context))
        assertEquals(1, picks)

        OneFileProvider.denied = true
        runBlocking { AutoBackup.run(context) }
        assertNotNull(AutoBackup.lastFailure(context))
        waitFor("Last failed backup:")
        shown("Last failed backup:")
        shown("Last backup:")

        tap("Automatic backup")
        rule.onNodeWithText("Off").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Change file").assertDoesNotExist()
        assertEquals(BackupEvery.OFF, AutoBackup.frequency(context))
    }

    private val lists by lazy { emptyLists(context) }

    private fun page() {
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                AppTheme { SettingsPage(PhoneSettings(context), lists, onBack = {}, onNavigate = {}, onShowTour = {}) }
            }
        }
    }

    private fun everyDay() {
        tap("Automatic backup")
        rule.onNodeWithText("Every day").performClick()
        rule.waitForIdle()
    }

    private fun waitFor(text: String) = idleUntil { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `a file that holds lists is asked about before anything is stored or written`() {
        val full = ListFile.encode(ListFile.Backup(emptyList(), listOf(ListData("A", emptyList()), ListData("B", emptyList())))).toByteArray()
        OneFileProvider.file.writeBytes(full)
        page()
        everyDay()
        waitFor("a backup with 2 lists")
        rule.onNodeWithText("bring them in first with Restore backup", substring = true).assertExists()
        rule.onNodeWithText("the first backup after you add a list replaces it", substring = true).assertExists()
        assertNull(AutoBackup.uri(context))
        assertEquals(BackupEvery.OFF, AutoBackup.frequency(context))

        rule.onNodeWithText("Choose another file").performClick()
        rule.waitForIdle()
        assertEquals(2, picks)
        waitFor("a backup with 2 lists")
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Choose another file").assertDoesNotExist()
        assertNull(AutoBackup.uri(context))
        assertArrayEquals(full, OneFileProvider.file.readBytes())

        everyDay()
        waitFor("a backup with 2 lists")
        rule.onNodeWithText("Replace").performClick()
        rule.waitForIdle()
        assertEquals(BackupEvery.DAILY, AutoBackup.frequency(context))
        // This phone has no lists: the file is still not replaced, and the page says why.
        waitFor("there are no lists")
        assertArrayEquals(full, OneFileProvider.file.readBytes())
        assertNull(AutoBackup.lastSuccess(context))
        // A list appears: the line goes at once, without waiting for a run.
        runBlocking { lists.create("Weekend", emptyList()) }
        idleUntil { rule.onAllNodesWithText("there are no lists", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `with lists on the phone the question does not say the file stays`() {
        OneFileProvider.file.writeBytes(ListFile.encode(ListFile.Backup(emptyList(), listOf(ListData("A", emptyList())))).toByteArray())
        runBlocking { lists.create("Weekend", emptyList()) }
        page()
        everyDay()
        waitFor("a backup with 1 list")
        rule.onNodeWithText("the first backup after you add a list", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an app without lists leaves a picked backup from a newer version alone`() {
        val newer = newerBackupBytes()
        OneFileProvider.file.writeBytes(newer)
        page()
        everyDay()
        waitFor("there are no lists")
        assertArrayEquals(newer, OneFileProvider.file.readBytes())
    }

    @Test
    fun `a picked file that cannot be read is dropped, with nothing stored`() {
        OneFileProvider.denied = true
        page()
        everyDay()
        waitFor("cannot keep access to this file")
        assertNull(AutoBackup.uri(context))
        assertEquals(BackupEvery.OFF, AutoBackup.frequency(context))
    }

    @Test
    fun `a new, empty file is taken`() {
        page()
        everyDay()
        // The first run is waited for: one left running would keep its lock into the next test.
        idleUntil { AutoBackup.lastSuccess(context) != null }
        assertEquals(OneFileProvider.URI, AutoBackup.uri(context))
        rule.onNodeWithText("cannot keep access", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a file whose name cannot be read has no name line`() {
        AutoBackup.enable(context, BackupEvery.DAILY, OneFileProvider.URI)
        OneFileProvider.file.delete()
        page()
        shown("No backup yet.")
        rule.onNodeWithText("File:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an old failure loses the advice once a later run works`() {
        AutoBackup.enable(context, BackupEvery.DAILY, OneFileProvider.URI)
        OneFileProvider.denied = true
        runBlocking { AutoBackup.run(context) }
        page()
        shown("tap Change file")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        OneFileProvider.denied = false
        runBlocking { AutoBackup.run(context) }
        waitFor("Last backup:")
        shown("Last failed backup:")
        rule.onNodeWithText("tap Change file", substring = true).assertDoesNotExist()
    }
}
