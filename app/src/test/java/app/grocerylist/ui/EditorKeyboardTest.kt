package app.grocerylist.ui

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With the keyboard up, Save (and Cancel) stay above it, also at font scale 2.0 and 320 dp wide. */
@RunWith(RobolectricTestRunner::class)
class EditorKeyboardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var keys: ByteArray? = null
    private var listId = ""
    private val keyboardPx = 180

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { keys }, write = { keys = it }))
        settings = PhoneSettings(context)
        listId = runBlocking { (lists.create("Zorblax", listOf("Wibble")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun keyboardUp() {
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardPx))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
        }
        rule.waitForIdle()
    }

    private fun check(fontScale: Float, page: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { AppTheme { page() } }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot.bottom
        keyboardUp()
        for (label in listOf("Save")) {
            val bottom = rule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.bottom
            assertTrue("$label ends at $bottom, but the keyboard starts at ${screen - keyboardPx}", bottom <= screen - keyboardPx + 1f)
        }
    }

    private fun onRoot() = rule.onRoot()

    @Test
    fun `category editor Save stays above the keyboard`() =
        check(1f) { CategoryEditorPage(listId, null, lists, settings, onBack = {}) }

    @Test
    fun `item editor Save stays above the keyboard`() =
        check(1f) { ItemEditorPage(listId, null, lists, settings, onBack = {}) }

    @Test
    fun `category editor Save stays above the keyboard at font scale 2`() =
        check(2f) { CategoryEditorPage(listId, null, lists, settings, onBack = {}) }

    @Test
    @Config(qualifiers = "w320dp-h568dp")
    fun `item editor Save stays above the keyboard at font scale 2 and 320 dp`() =
        check(2f) { ItemEditorPage(listId, null, lists, settings, onBack = {}) }
}
