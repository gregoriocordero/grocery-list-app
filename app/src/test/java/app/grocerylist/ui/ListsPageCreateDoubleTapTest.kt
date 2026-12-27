package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Lists page: a double tap on Create makes one list. */
@RunWith(RobolectricTestRunner::class)
class ListsPageCreateDoubleTapTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null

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
        rule.closeAfterPage(db)
    }

    private fun showPage() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { ListsPage(lists, settings, onNavigate = {}) }
            }
        }
    }

    private fun listCount(): Int = runBlocking { lists.observeOverview().first().size }

    @Test
    fun `a double tap on Create makes one list`() {
        showPage()
        rule.onNodeWithText("New list").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Weekend")
        rule.waitForIdle()
        val create = rule.onAllNodes(hasText("Create") and hasClickAction()).onLast()
        create.performClick()
        rule.onAllNodes(hasText("Create") and hasClickAction()).let { if (it.fetchSemanticsNodes().isNotEmpty()) it.onLast().performClick() }
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { listCount() >= 1 }
        rule.waitForIdle()
        assertEquals(1, listCount())
    }
}
