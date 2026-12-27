package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CategoryData
import app.grocerylist.data.CreateAllResult
import app.grocerylist.data.EditResult
import app.grocerylist.data.ItemData
import app.grocerylist.data.ListData
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.stock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ItemDuplicateTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private var itemId = ""
    private val duplicated = mutableListOf<String>()
    private var backs = 0

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = true
        val data = ListData(
            "Weekend",
            listOf(CategoryData("Bakery", emptyList()), CategoryData("Dairy", listOf(ItemData("Milk", "l", false, 2, 7)))),
        )
        listId = (runBlocking { lists.createAll(listOf(data)) } as CreateAllResult.Created).listIds.single()
        itemId = read().items.keys.single()
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun read() = runBlocking { lists.store.read(listId)!! }

    private fun show(item: String?, copyOf: String? = null) {
        rule.setContent {
            AppTheme {
                ItemEditorPage(listId, item, lists, settings, onBack = { backs++ }, copyOf = copyOf, onDuplicate = { duplicated += it })
            }
        }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `Duplicate asks for a copy of this item`() {
        show(itemId)
        rule.onNodeWithText("Duplicate").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf(itemId), duplicated)
    }

    @Test
    fun `Duplicate with unsaved changes asks before it discards them`() {
        show(itemId)
        rule.onNodeWithText("Milk").performTextReplacement("Cream")
        rule.onNodeWithText("Duplicate").performClick()
        assertEquals(emptyList<String>(), duplicated)
        rule.onNodeWithText("Discard").performClick()
        assertEquals(listOf(itemId), duplicated)
    }

    @Test
    fun `the copy has the same values without the stock, and nothing is stored before Save`() {
        show(null, copyOf = itemId)
        assertEquals(1, read().items.size)
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { backs == 1 }
        val s = read()
        val (id, copy) = s.items.entries.single { it.key != itemId }.toPair()
        val old = s.items.getValue(itemId)
        assertEquals("Milk", copy.name.value)
        assertEquals("l", copy.unit.value)
        assertEquals(false, copy.toBuy.value)
        assertEquals(2L, copy.buyQty.value)
        assertEquals(old.categoryId.value, copy.categoryId.value)
        assertEquals(0L, stock(s, id).total)
        assertEquals(7L, stock(s, itemId).total)
    }

    @Test
    fun `the size limit of a shared list holds for the copy`() {
        runBlocking {
            lists.edit(listId) { x, key -> addRelay(x, key, "relay.example") }
            lists.store.changeLocal(listId) { it.copy(lastSize = Limits.REFUSE_BYTES) }
            val s = read()
            val draft = initialDraft(s, listId, null, copyOf = itemId)
            val result = lists.edit(listId) { x, key -> itemSave(x, key, null, draft, draft, true) }
            assertEquals(EditResult.Refused(Refusal.SIZE_LIMIT), result)
        }
    }
}
