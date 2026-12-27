package app.grocerylist.ui

import android.content.Context
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** A backup with 20 lists scrolls when it is swiped at the left, the middle and the right of the screen. */
@RunWith(RobolectricTestRunner::class)
class ImportScrollTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.filesDir, "picked").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        PendingImport(context).clear()
        dir.deleteRecursively()
        rule.closeAfterPage(db)
    }

    private fun swipeAt(fraction: Float, withTour: Boolean = false) {
        val lists = (1..20).map { ListData("Zone %02d".format(it), listOf(CategoryData("Shelf", listOf(ItemData("Tea", null, true, null, 1))))) }
        val picked = Uri.fromFile(File(dir, "b.json").apply { writeBytes(ListFile.encode(ListFile.Backup(listOf("Dairy"), lists)).toByteArray()) })
        assertTrue(PendingImport(context).take(context, picked) is PendingImport.Taken.Ok)
        var keys: ByteArray? = null
        val store = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        rule.setContent { AppTheme { ImportPage(store, PhoneSettings(context), onBack = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Zone 01").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        if (withTour) {
            rule.onAllNodesWithText("Show help", useUnmergedTree = true).fetchSemanticsNodes()
        }
        assertTrue(rule.onAllNodesWithText("Zone 20").fetchSemanticsNodes().isEmpty())
        rule.onRoot().performTouchInput {
            val x = width * fraction
            swipe(Offset(x, height * 0.8f), Offset(x, height * 0.1f), durationMillis = 300)
            swipe(Offset(x, height * 0.8f), Offset(x, height * 0.1f), durationMillis = 300)
            swipe(Offset(x, height * 0.8f), Offset(x, height * 0.1f), durationMillis = 300)
        }
        rule.waitForIdle()
        val shown = (1..20).filter { rule.onAllNodesWithText("Zone %02d".format(it)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the list did not scroll when swiped at ${fraction * 100}% of the width; shown=$shown", 1 !in shown)
    }

    @Test fun `a swipe on the left scrolls`() = swipeAt(0.1f)
    @Test fun `a swipe in the middle scrolls`() = swipeAt(0.5f)
    @Test fun `a swipe on the right half scrolls`() = swipeAt(0.9f)
    @Test fun `a swipe at the right edge scrolls`() = swipeAt(0.98f)
}
