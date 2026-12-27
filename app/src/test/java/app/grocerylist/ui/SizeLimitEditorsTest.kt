package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.addRelay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Item and Category editors show the size refusal, keep the typed name and write nothing. */
@RunWith(RobolectricTestRunner::class)
class SizeLimitEditorsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backs = 0
    private var listId = ""

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context).also { it.firstStartDone = true; it.inventoryOn = false }
        listId = runBlocking {
            val id = (lists.create("Weekend", listOf("Dairy")) as CreateResult.Created).listId
            lists.edit(id) { s, key -> addRelay(s, key, "relay.example") }
            lists.store.changeLocal(id) { it.copy(lastSize = 48_000) }
            id
        }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun text() = rule.activity.getString(R.string.refusal_size)

    private fun typeAndSave(name: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasSetTextAction())[0].performTextInput(name)
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(text())).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text()).assertIsDisplayed()
    }

    @Test
    fun `a new item at the limit shows the refusal, keeps the typed name and writes nothing`() {
        rule.setContent { AppTheme { ItemEditorPage(listId, null, lists, settings, onBack = { backs++ }) } }
        typeAndSave("Zorvik")
        assertEquals(0, backs)
        assertEquals(0, runBlocking { lists.store.read(listId)!!.items.size })
        // The dialog closes and the typed name is still in the field, so the person can keep it or leave.
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Zorvik").assertIsDisplayed()
    }

    @Test
    fun `a new category at the limit shows the refusal, keeps the typed name and writes nothing`() {
        val before = runBlocking { lists.store.read(listId)!!.categories.size }
        rule.setContent { AppTheme { CategoryEditorPage(listId, null, lists, settings, onBack = { backs++ }) } }
        typeAndSave("Quibble")
        assertEquals(0, backs)
        assertEquals(before, runBlocking { lists.store.read(listId)!!.categories.size })
        rule.onNodeWithText("OK").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Quibble").assertIsDisplayed()
    }
}
