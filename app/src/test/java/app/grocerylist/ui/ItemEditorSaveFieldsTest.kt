package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Item editor: every field the person sets is saved, new item and existing item alike. */
@RunWith(RobolectricTestRunner::class)
class ItemEditorSaveFieldsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backs = 0
    private lateinit var listId: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
        listId = runBlocking { (lists.create("Weekend", listOf("Dairy")) as CreateResult.Created).listId }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun read(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun show(itemId: String?) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { ItemEditorPage(listId, itemId, lists, settings, onBack = { backs++ }) }
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    /** The text fields in order: name, unit, buy number, stock (when inventory is on). */
    private fun typeInto(index: Int, text: String) {
        rule.onAllNodes(hasSetTextAction())[index].performTextClearance()
        rule.onAllNodes(hasSetTextAction())[index].performTextInput(text)
        rule.waitForIdle()
    }

    private fun save() {
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(UI_WAIT_MS) { backs >= 1 }
        rule.waitForIdle()
    }

    @Test
    fun `a stock number typed for a new item is saved`() {
        show(null)
        typeInto(0, "Oat")
        typeInto(3, "4")
        save()
        val s = read()
        val id = s.items.keys.single { s.items.getValue(it).name.value == "Oat" }
        assertEquals(4L, stock(s, id).total)
    }

    @Test
    fun `the to-buy checkbox of an existing item is saved when it changes`() {
        runBlocking {
            val s = read()
            val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
            lists.edit(listId) { st, key -> addItem(st, key, id, visibleCategories(st).single(), "Milk") }
        }
        val id = read().items.keys.single()
        show(id)
        rule.onNode(isToggleable()).performClick()
        rule.waitForIdle()
        save()
        rule.waitUntil(UI_WAIT_MS) { (read().items.getValue(id).toBuy.value) == (false) }
        assertEquals(false, read().items.getValue(id).toBuy.value)
    }
}
