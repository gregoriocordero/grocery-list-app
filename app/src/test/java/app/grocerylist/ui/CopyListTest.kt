package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CategoryData
import app.grocerylist.data.CreateAllResult
import app.grocerylist.data.ListData
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CopyListTest {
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
        val data = ListData("Weekend", listOf(CategoryData("Dairy", emptyList())))
        listId = (runBlocking { lists.createAll(listOf(data)) } as CreateAllResult.Created).listIds.single()
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun page(wait: String) {
        rule.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(wait, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun copyAndCheck() {
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Copy list").performClick()
        rule.onNode(hasSetTextAction() and hasText("Weekend copy")).assertExists()
        rule.onNodeWithText("Create").performClick()
        rule.waitDb { opened.isNotEmpty() }
        val names = runBlocking { lists.store.observeOverview().first().map { it.name } }
        org.junit.Assert.assertEquals(listOf("Weekend", "Weekend copy"), names)
    }

    @Test
    fun `the menu copies the list under the suggested name and opens it`() {
        page("Add item")
        copyAndCheck()
    }

    @Test
    fun `a read-only list offers only the copy in its menu`() {
        file = null
        page("read-only")
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onAllNodes(hasText("Rename")).assertCountEquals(0)
        rule.onAllNodes(hasText("Delete list")).assertCountEquals(0)
        rule.onNodeWithText("Copy list").assertExists()
    }
}
