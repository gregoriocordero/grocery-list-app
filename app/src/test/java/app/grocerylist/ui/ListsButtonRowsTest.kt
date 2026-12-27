package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** New list has a row of its own; Join and Import go side by side while each label fits on one line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListsButtonRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun show(fontScale: Float) {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val lists = Lists(ListStore(db), KeyFile(read = { null }, write = {}))
        val settings = PhoneSettings(context).also { it.firstStartDone = true }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { ListsPage(lists, settings, onNavigate = {}) }
            }
        }
        rule.waitForIdle()
    }

    private fun bounds(id: Int) =
        rule.onNode(hasText(context.getString(id)) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun rows(): Int =
        listOf(R.string.lists_new, R.string.lists_join, R.string.lists_import).map { bounds(it).top }.distinct().size

    private fun assertNewIsFullWidth() {
        val newList = bounds(R.string.lists_new)
        assertTrue("New list is not full width: $newList", newList.width >= bounds(R.string.lists_join).width)
        assertTrue(newList.width >= 250)
    }

    /** The gear is at the top right, after the help button, and both stay whole beside the title. */
    private fun assertGearAtTopRight() {
        val gear = rule.onNode(hasContentDescription(context.getString(R.string.lists_settings))).fetchSemanticsNode().boundsInRoot
        val help = rule.onNode(hasContentDescription(context.getString(R.string.help_open))).fetchSemanticsNode().boundsInRoot
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("gear $gear, help $help", help.right <= gear.left && gear.top == help.top && gear.width >= 48 && gear.right <= root.right)
        assertTrue(gear.bottom < bounds(R.string.lists_new).top)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `English at 360 dp and font scale 1_3 has the gear at the top right`() {
        show(1.3f)
        assertGearAtTopRight()
    }

    @Test
    @Config(qualifiers = "it-w360dp-h740dp")
    fun `Italian at 360 dp and font scale 1_3 has the gear at the top right`() {
        show(1.3f)
        assertGearAtTopRight()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun `English at normal size takes two rows, Join and Import side by side`() {
        show(1f)
        assertEquals(2, rows())
        assertEquals(bounds(R.string.lists_join).top, bounds(R.string.lists_import).top, 0.5f)
        assertTrue(bounds(R.string.lists_join).right <= bounds(R.string.lists_import).left)
        assertNewIsFullWidth()
    }

    @Test
    @Config(qualifiers = "it-w360dp-h740dp")
    fun `Italian at normal size takes at most three rows, a long label gets a row of its own`() {
        show(1f)
        assertTrue("rows: ${rows()}", rows() <= 3)
        assertTrue(bounds(R.string.lists_join).width >= 250)
        assertNewIsFullWidth()
    }

    @Test
    @Config(qualifiers = "it-w320dp-h640dp")
    fun `Italian at 320 dp and font scale 2 takes one row per button`() {
        show(2f)
        assertEquals(3, rows())
        for (id in listOf(R.string.lists_new, R.string.lists_join, R.string.lists_import)) {
            assertTrue(bounds(id).width >= 250)
        }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp")
    fun `English at 320 dp and font scale 2 takes one row per button`() {
        show(2f)
        assertEquals(3, rows())
    }
}
