package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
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
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The List page: a double tap on Delete list confirms once and goes back once. */
@RunWith(RobolectricTestRunner::class)
class ListPageDeleteListDoubleTapTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private var backs = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        listId = runBlocking { (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun showPage() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { ListPage(listId, lists, settings, onBack = { backs++ }, onNavigate = {}) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Add item")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a double tap on Delete list confirms once and goes back once`() {
        showPage()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Delete list").performClick()
        rule.waitForIdle()
        // Two taps before the dialog is recomposed away.
        repeat(2) {
            rule.onAllNodes(hasText("Delete") and hasClickAction()).let { n ->
                if (n.fetchSemanticsNodes().isNotEmpty()) n.onLast().performClick()
            }
        }
        rule.waitDb { backs >= 1 }
        rule.waitForIdle()
        assertEquals(1, backs)
    }
}
