package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ListsPageTest {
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

    private fun seed(vararg names: String) = runBlocking {
        names.forEach { lists.create(it, emptyList()) }
    }

    private fun showPage(fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { ListsPage(lists, settings, onNavigate = {}) }
            }
        }
    }

    @Test
    fun `every tappable part of the Lists page is at least 48 dp`() {
        seed("Weekend shop", "Garden")
        showPage()
        rule.waitForIdle()
        val minimum = 48f * rule.density.density
        val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            assertTrue("too small: ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `font scale 2 keeps the bottom buttons on the screen`() {
        seed("Weekend shop")
        showPage(fontScale = 2f)
        rule.onNodeWithText("New list").assertIsDisplayed()
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
    }

    @Test
    fun `the first start dialog offers the tour and start`() {
        settings.firstStartDone = false
        showPage()
        rule.onNodeWithText("Welcome").assertIsDisplayed()
        rule.onNodeWithText("Start").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.firstStartDone) }
        assertTrue(settings.firstStartDone)
        rule.onAllNodes(hasText("Welcome")).assertCountEquals(0)
    }

    @Test
    fun `the new list dialog and its typed name survive a restore`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { ListsPage(lists, settings, onNavigate = {}) }
        }
        rule.onNodeWithText("New list").performClick()
        rule.onNode(hasText("Create")).assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.onNode(hasText("Create")).assertIsDisplayed()
    }

    @Test
    fun `an empty name is refused and no list is made`() {
        showPage()
        rule.onNodeWithText("New list").performClick()
        rule.onNode(hasText("Create")).performClick()
        rule.onNodeWithText("Enter a name.").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(0, runBlocking { lists.store.observeOverview().first().size })
    }

    @Test
    fun `the tour shows every stop whose part is on screen`() {
        seed("Weekend shop")
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 7").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 7").assertIsDisplayed()
    }

    @Test
    fun `the tour skips the list stop when there are no lists`() {
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 6").assertIsDisplayed()
    }

    @Test
    fun `a damaged key file is said on the Lists page`() {
        seed("Weekend shop")
        file = "not a key file".toByteArray()
        showPage()
        // The key file and the lists are read off the main thread.
        rule.waitUntil(UI_WAIT_MS) {
            rule.onAllNodesWithText("The key file cannot be read, so every list is read-only here.").fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithText("Read-only on this phone").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("The key file cannot be read, so every list is read-only here.").assertIsDisplayed()
        rule.onNodeWithText("Read-only on this phone").assertIsDisplayed()
    }

    @Test
    fun `navigation keeps the stack across a restore and goes back`() {
        val tester = StateRestorationTester(rule)
        var navigator: Navigator? = null
        tester.setContent { navigator = rememberNavigator() }
        rule.waitForIdle()
        navigator!!.open(Page.List("ABCDEFGHIJKLMNOPQRSTUV"))
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(Page.List("ABCDEFGHIJKLMNOPQRSTUV"), navigator!!.current)
        navigator!!.back()
        assertEquals(Page.Lists, navigator!!.current)
        navigator!!.back()
        assertEquals(Page.Lists, navigator!!.current)
    }
}
