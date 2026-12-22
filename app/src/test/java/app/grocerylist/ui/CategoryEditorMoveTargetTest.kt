package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Category editor: "Move the items" puts the items into the category the person picked, not the first one offered. */
@RunWith(RobolectricTestRunner::class)
class CategoryEditorMoveTargetTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backs = 0

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun read(listId: String): ListState = runBlocking { lists.store.read(listId)!! }

    private fun categoryNamed(s: ListState, name: String): String = s.categories.entries.single { it.value.name.value == name }.key

    @Test
    fun `Move the items puts them into the category picked, even when it is not the first offered`() {
        val listId = runBlocking {
            (lists.create("Weekend", listOf("Dairy", "Bakery", "Drinks")) as CreateResult.Created).listId
        }
        val dairy = categoryNamed(read(listId), "Dairy")
        val drinks = categoryNamed(read(listId), "Drinks")
        runBlocking {
            val s = read(listId)
            val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
            lists.edit(listId) { st, key -> addItem(st, key, id, dairy, "Milk") }
        }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { CategoryEditorPage(listId, dairy, lists, settings, onBack = { backs++ }) }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Move the items").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Drinks") and hasClickAction()).onLast().performClick()
        rule.waitUntil(5_000) { backs >= 1 }
        rule.waitForIdle()
        val s = read(listId)
        assertEquals(listOf("Milk"), itemsOf(s, drinks).map { s.items.getValue(it).name.value })
        assertEquals(emptyList<String>(), itemsOf(s, categoryNamed(s, "Bakery")).map { s.items.getValue(it).name.value })
    }
}
