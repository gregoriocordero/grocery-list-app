package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CategoryData
import app.grocerylist.data.CreateAllResult
import app.grocerylist.data.ItemData
import app.grocerylist.data.ListData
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

@RunWith(RobolectricTestRunner::class)
class SearchPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private val opened = mutableListOf<Page>()

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = false
        settings.firstStartDone = true
        val items = listOf(ItemData("Milk", null, true, null, 0), ItemData("Oat milk", null, false, null, 0))
        val data = ListData("Weekend", listOf(CategoryData("Dairy", items)))
        listId = (runBlocking { lists.createAll(listOf(data)) } as CreateAllResult.Created).listIds.single()
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun toBuy(name: String) = runBlocking { lists.store.read(listId)!! }.items.values.first { it.name.value == name }.toBuy.value

    private fun await(text: String) = rule.waitUntil(UI_WAIT_MS) {
        rule.onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun search(text: String) {
        rule.onNodeWithContentDescription("Search").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement(text)
    }

    private fun listPage() {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        await("Add item")
    }

    @Test
    fun `the list search finds a ticked item that To buy hides, and the tick circle works`() {
        listPage()
        rule.onNodeWithText("Oat milk").assertDoesNotExist()
        search("oat")
        await("Oat milk")
        rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsOn().performClick()
        rule.waitDb { toBuy("Oat milk") }
        // The page reads the list again off the main thread.
        rule.waitUntil(UI_WAIT_MS) {
            rule.onAllNodes(androidx.compose.ui.test.isToggleable().and(androidx.compose.ui.test.isOff())).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsOff()
    }

    @Test
    fun `tapping a result closes the search and shows the item in the list`() {
        listPage()
        search("oat")
        await("Oat milk")
        rule.onNodeWithText("Oat milk").performClick()
        await("Add item")
        rule.onNodeWithText("Oat milk").assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun `no match says so in one line`() {
        listPage()
        search("zzz")
        await("No item matches.")
    }

    @Test
    fun `the typed text survives a restore`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        await("Add item")
        search("oat")
        tester.emulateSavedInstanceStateRestore()
        await("Oat milk")
        rule.onNodeWithText("oat").assertIsDisplayed()
    }

    @Test
    fun `the Lists search names the list and opens it at the item`() {
        rule.setContent { AppTheme { ListsPage(lists, settings, onNavigate = { opened += it }) } }
        await("Weekend")
        search("oat")
        await("Weekend · Dairy")
        rule.onNodeWithText("Oat milk").performClick()
        val id = runBlocking { lists.store.read(listId)!! }.items.entries.first { it.value.name.value == "Oat milk" }.key
        assertEquals(listOf<Page>(Page.List(listId, id)), opened)
    }
}
