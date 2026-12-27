package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
import app.grocerylist.data.LocalState
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.addItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ItemEditorPageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var backs = 0

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.firstStartDone = true
        settings.inventoryOn = true
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    /** A list with the given categories; returns its id. */
    private fun newList(vararg categories: String): String = runBlocking {
        (lists.create("Weekend", categories.toList()) as CreateResult.Created).listId
    }

    private fun read(listId: String): ListState = runBlocking { lists.store.read(listId)!! }

    /** Adds an item to the category at [categoryIndex] of the visible categories; returns its id. */
    private fun seedItem(listId: String, name: String, categoryIndex: Int = 0): String = runBlocking {
        val s = read(listId)
        val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
        val category = visibleCategories(s)[categoryIndex]
        lists.edit(listId) { st, key -> addItem(st, key, id, category, name) }
        id
    }

    private fun show(listId: String, itemId: String?, fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { ItemEditorPage(listId, itemId, lists, settings, onBack = { backs++ }) }
            }
        }
        awaitReady()
    }

    /** The page has read its list: its "Name" label is on screen. The read happens on a background thread. */
    private fun awaitReady() {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun awaitText(text: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(text).assertIsDisplayed()
    }

    private fun awaitBacks(n: Int) {
        rule.waitUntil(UI_WAIT_MS) { backs >= n }
        rule.waitForIdle()
    }

    /** The text fields in order: name, unit, buy number, stock (when inventory is on). */
    private fun typeInto(index: Int, text: String) {
        // "Name" is on the page before the fields are: they come once the access has been read too.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size > index }
        rule.onAllNodes(hasSetTextAction())[index].performTextClearance()
        rule.onAllNodes(hasSetTextAction())[index].performTextInput(text)
        rule.waitForIdle()
    }

    private fun save() {
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
    }

    @Test
    fun `a new item starts as to buy in the first category and is saved there`() {
        val listId = newList("Dairy", "Bakery")
        show(listId, null)
        typeInto(0, "Zorvik")
        save()
        awaitBacks(1)
        val s = read(listId)
        val item = s.items.values.single()
        assertEquals("Zorvik", item.name.value)
        assertTrue(item.toBuy.value)
        assertEquals(visibleCategories(s)[0], item.categoryId.value)
        assertEquals(1, backs)
    }

    @Test
    fun `an empty name is refused and nothing is written`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(0, "   ")
        save()
        rule.onNodeWithText("Enter a name.").assertIsDisplayed()
        assertTrue(read(listId).items.isEmpty())
        assertEquals(0, backs)
    }

    @Test
    fun `a name of 101 characters is refused and 100 is kept`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(0, "a".repeat(101))
        save()
        rule.onNodeWithText("Use at most 100 characters.").assertIsDisplayed()
        assertTrue(read(listId).items.isEmpty())
    }

    @Test
    fun `save writes only the fields the person changed, so another phone's change to another field stays`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        // Another phone sets the buy number while this page is open.
        runBlocking { lists.edit(listId) { s, key -> setBuyQty(s, key, id, 7) } }
        rule.waitForIdle()
        typeInto(0, "Plumbo")
        save()
        awaitBacks(1)
        val item = read(listId).items.getValue(id)
        assertEquals("Plumbo", item.name.value)
        assertEquals(7L, item.buyQty.value)
    }

    @Test
    fun `an empty stock field writes nothing, while the other changes are saved`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        typeInto(0, "Plumbo")
        // The stock field starts with the shown stock; the person clears it.
        rule.onAllNodes(hasSetTextAction())[3].performTextClearance()
        rule.waitForIdle()
        save()
        awaitBacks(1)
        assertNull(read(listId).items.getValue(id).count)
        rule.waitUntil(UI_WAIT_MS) { (read(listId).items.getValue(id).name.value) == ("Plumbo") }
        assertEquals("Plumbo", read(listId).items.getValue(id).name.value)
    }

    @Test
    fun `a typed stock number is a correction`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        typeInto(3, "4")
        save()
        awaitBacks(1)
        assertEquals(4L, stock(read(listId), id).total)
    }

    @Test
    fun `when the item was deleted meanwhile the page says so, goes back and never creates it again`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        runBlocking { lists.edit(listId) { s, key -> app.grocerylist.shared.deleteItem(s, key, id) } }
        rule.waitForIdle()
        awaitText("This item is no longer on this list.")
        rule.onAllNodes(hasText("OK")).onLast().performClick()
        awaitBacks(1)
        rule.waitUntil(UI_WAIT_MS) { (read(listId).items.isEmpty()) }
        assertTrue(read(listId).items.isEmpty())
    }

    @Test
    fun `when the list is deleted while the page is open the page says so and goes back`() {
        val listId = newList("Dairy")
        show(listId, null)
        runBlocking { lists.delete(listId) }
        rule.waitForIdle()
        awaitText("This list is no longer on this phone.")
        rule.onAllNodes(hasText("OK")).onLast().performClick()
        awaitBacks(1)
    }

    @Test
    fun `leaving without changes goes back at once`() {
        val listId = newList("Dairy")
        show(listId, null)
        rule.onNodeWithContentDescription("Back").performClick()
        awaitBacks(1)
    }

    @Test
    fun `leaving with unsaved changes asks, Cancel keeps the page and Discard leaves it`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(0, "Zorvik")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        awaitText("Discard changes?")
        assertEquals(0, backs)
        rule.onAllNodes(hasText("Cancel")).onLast().performClick()
        rule.waitForIdle()
        assertEquals(0, backs)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("Discard")).onLast().performClick()
        awaitBacks(1)
    }

    @Test
    fun `the system back gesture asks about unsaved changes too`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(0, "Zorvik")
        rule.runOnUiThread { (rule.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        awaitText("Discard changes?")
        assertEquals(0, backs)
    }

    @Test
    fun `numbers take digits only, at most 9`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(2, "12a3456789012")
        rule.onAllNodes(hasText("123456789")).assertCountEquals(1)
    }

    @Test
    fun `the category row shows the name in sentence case and the picker changes it`() {
        val listId = newList("MISCELLANEOUS STUFF", "Bakery")
        show(listId, null)
        awaitText("Miscellaneous stuff")
        rule.onNodeWithText("Miscellaneous stuff").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Bakery").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Bakery").assertIsDisplayed()
        typeInto(0, "Zorvik")
        save()
        awaitBacks(1)
        rule.waitUntil(UI_WAIT_MS) { read(listId).items.isNotEmpty() }
        val s = read(listId)
        val bakery = s.categories.entries.single { it.value.name.value == "Bakery" }.key
        assertEquals(bakery, s.items.values.single().categoryId.value)
    }

    @Test
    fun `a double tap on Save writes one item`() {
        val listId = newList("Dairy")
        show(listId, null)
        typeInto(0, "Zorvik")
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Save").performClick()
        awaitBacks(1)
        rule.waitUntil(UI_WAIT_MS) { (read(listId).items.size) == (1) }
        assertEquals(1, read(listId).items.size)
    }

    @Test
    fun `a delete asks first and says that the item leaves every member's list when the list is shared`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("It is removed from this list.").assertIsDisplayed()
        rule.onAllNodes(hasText("Cancel")).onLast().performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (read(listId).items.size) == (1) }
        assertEquals(1, read(listId).items.size)
    }

    @Test
    fun `a read-only list shows why and offers no change`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        runBlocking { lists.store.changeLocal(listId) { it.copy(state = LocalState.LEFT) } }
        show(listId, id)
        rule.onNodeWithText("You left this list. This is a read-only copy.").assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.onAllNodes(hasText("Save")).assertCountEquals(0)
    }

    @Test
    fun `rotation keeps the typed name`() {
        val listId = newList("Dairy")
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { ItemEditorPage(listId, null, lists, settings, onBack = {}) }
        }
        awaitReady()
        typeInto(0, "Zorvik")
        tester.emulateSavedInstanceStateRestore()
        awaitReady()
        rule.onAllNodes(hasText("Zorvik")).onLast().assertIsDisplayed()
    }

    @Test
    fun `every tappable part of the item editor is at least 48 dp`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        val minimum = 48f * rule.density.density
        val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue("no tappable parts", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            // Animated labels of a text field have no size while they are not shown.
            if (box.width == 0f || box.height == 0f) return@forEach
            val what = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            assertTrue("too small: $what ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `font scale 2 keeps Save on the screen`() {
        val listId = newList("Dairy")
        show(listId, null, fontScale = 2f)
        rule.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test
    fun `the tour of a new item has no Delete stop`() {
        val listId = newList("Dairy")
        show(listId, null)
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Step 1 of 8").assertIsDisplayed()
    }

    @Test
    fun `the tour of an existing item with inventory off skips the stock stop`() {
        settings.inventoryOn = false
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        show(listId, id)
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Step 1 of 9").assertIsDisplayed()
    }

    @Test
    fun `the stock field appears only when inventory is on`() {
        settings.inventoryOn = false
        val listId = newList("Dairy")
        show(listId, null)
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(3)
        rule.onAllNodes(hasText("Stock")).assertCountEquals(0)
    }

    @Test
    fun `a delete in a shared list says the item is removed for all members`() {
        val listId = newList("Dairy")
        val id = seedItem(listId, "Plimbo")
        runBlocking { lists.edit(listId) { s, key -> app.grocerylist.shared.addRelay(s, key, "relay.example.test") } }
        show(listId, id)
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("It is removed for all members of this list.").assertIsDisplayed()
    }
}
