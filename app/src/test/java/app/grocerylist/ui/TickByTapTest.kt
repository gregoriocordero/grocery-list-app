package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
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
import app.grocerylist.shared.plus
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.stock
import app.grocerylist.shared.tick
import app.grocerylist.shared.untick
import app.grocerylist.shared.visibleCategories
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The tick circle with inventory on: one tap ticks, a long press asks the number, and untick takes it back. */
@RunWith(RobolectricTestRunner::class)
class TickByTapTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private var file: ByteArray? = null
    private var listId = ""
    private var milk = ""
    private val opened = mutableListOf<Page>()
    private val vibrations = mutableListOf<HapticFeedbackType>()
    private val count = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { vibrations += hapticFeedbackType }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        lists = Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        settings = PhoneSettings(context)
        settings.inventoryOn = true
        settings.firstStartDone = true
        runBlocking {
            listId = (lists.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId
            val st = state()
            val category = visibleCategories(st).single()
            milk = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
            lists.edit(listId) { s, key -> addItem(s, key, milk, category, "Milk") }
            lists.edit(listId) { s, key -> setBuyQty(s, key, milk, 3L) }
        }
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun state(): ListState = runBlocking { lists.store.read(listId)!! }

    private fun stock() = stock(state(), milk).total

    private fun toBuy() = state().items.getValue(milk).toBuy.value

    private fun circle() = rule.onNodeWithContentDescription("Bought: Milk")

    private fun awaitText(text: String) = rule.waitUntil(UI_WAIT_MS) {
        rule.onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun checked(on: Boolean): Boolean {
        val nodes = rule.onAllNodes(hasContentDescription("Bought: Milk")).fetchSemanticsNodes()
        val expected = if (on) ToggleableState.On else ToggleableState.Off
        return nodes.singleOrNull()?.config?.getOrElseNullable(SemanticsProperties.ToggleableState) { null } == expected
    }

    /** Taps the circle and waits for the database and then for the circle. */
    private fun tap() {
        val before = toBuy()
        circle().performClick()
        rule.waitDb { toBuy() != before }
        rule.waitDb { checked(before) }
    }

    private fun listPage() {
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides count) {
                AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = { opened += it }) }
            }
        }
        awaitText("Add item")
        rule.waitDb { rule.onAllNodes(hasContentDescription("Bought: Milk")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun longPressLabel() =
        circle().fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.OnLongClick) { null }?.label

    private fun noDialog() = rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)

    @Test
    fun `one tap adds the buy number at once and the item stays in place`() {
        listPage()
        tap()
        noDialog()
        assertEquals(3L, stock())
        circle().assertIsDisplayed()
    }

    @Test
    fun `one tap without a buy number adds 1`() {
        runBlocking { lists.edit(listId) { s, key -> setBuyQty(s, key, milk, null) } }
        listPage()
        tap()
        assertEquals(1L, stock())
    }

    @Test
    fun `untick in the same visit takes the number back`() {
        listPage()
        tap()
        tap()
        assertEquals(0L, stock())
    }

    @Test
    fun `untick takes back the number typed after a long press`() {
        listPage()
        circle().performTouchInput { longClick() }
        rule.onNode(hasSetTextAction()).performTextReplacement("5")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy() }
        rule.waitDb { checked(true) }
        assertEquals(5L, stock())
        tap()
        assertEquals(0L, stock())
    }

    @Test
    fun `typing after a tap on the number of the long press dialog replaces it`() {
        listPage()
        circle().performTouchInput { longClick() }
        rule.onNode(hasSetTextAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("7")
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy() }
        rule.waitDb { stock() == 7L }
    }

    @Test
    fun `rotation keeps what the visit can take back`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { ListPage(listId, lists, settings, onBack = {}, onNavigate = {}) } }
        awaitText("Add item")
        tap()
        tester.emulateSavedInstanceStateRestore()
        rule.waitDb { checked(true) }
        tap()
        assertEquals(0L, stock())
    }

    @Test
    fun `a tick by Tick all is not taken back, also after an earlier tap`() {
        listPage()
        tap()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Untick all").performClick()
        rule.onNodeWithText("Untick all").performClick()
        rule.waitDb { toBuy() && checked(false) }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Tick all").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy() }
        rule.onNodeWithText("All").performClick()
        rule.waitDb { checked(true) }
        tap()
        assertEquals(6L, stock())
    }

    @Test
    fun `a second tap before the screen follows adds once`() {
        listPage()
        val tap = circle().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread { tap(); tap() }
        rule.waitDb { !toBuy() }
        rule.waitWrites()
        assertEquals(3L, stock())
    }

    @Test
    fun `the circle stays a checkbox and names the long press only where it works`() {
        listPage()
        val config = circle().fetchSemanticsNode().config
        assertEquals(Role.Checkbox, config[SemanticsProperties.Role])
        assertEquals(ToggleableState.Off, config[SemanticsProperties.ToggleableState])
        assertEquals("enter another number", longPressLabel())
        tap()
        assertEquals(null, longPressLabel())
        assertEquals(Role.Checkbox, circle().fetchSemanticsNode().config[SemanticsProperties.Role])
    }

    @Test
    fun `with inventory off there is no long press and no stock`() {
        settings.inventoryOn = false
        listPage()
        assertEquals(null, longPressLabel())
        tap()
        noDialog()
        assertEquals(0L, stock())
    }

    @Test
    fun `a tap and a long press vibrate once each`() {
        listPage()
        circle().performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.LongPress), vibrations)
        rule.onNodeWithText("Cancel").performClick()
        vibrations.clear()
        tap()
        assertEquals(listOf(HapticFeedbackType.VirtualKey), vibrations)
    }

    @Test
    fun `with button vibration off the circle does not vibrate`() {
        settings.tapHapticsOn = false
        try {
            listPage()
            circle().performTouchInput { longClick() }
            rule.onNodeWithText("Cancel").performClick()
            tap()
            assertEquals(emptyList<HapticFeedbackType>(), vibrations)
        } finally {
            settings.tapHapticsOn = true
        }
    }

    @Test
    fun `a tick that another phone redid is unticked without touching the stock`() {
        listPage()
        tap()
        // What a merge brings: the item unticked and ticked again elsewhere, so the tick has another stamp.
        runBlocking {
            lists.edit(listId) { s, _ -> untick(s, "a".repeat(64), milk) }
            lists.edit(listId) { s, _ -> tick(s, "a".repeat(64), milk, false, 0) }
        }
        rule.waitForIdle()
        rule.waitDb { checked(true) }
        tap()
        assertEquals(3L, stock())
    }

    // ---- search

    private fun search() {
        rule.onNodeWithContentDescription("Search").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("milk")
        rule.waitDb { rule.onAllNodes(hasContentDescription("Bought: Milk")).fetchSemanticsNodes().size == 1 }
    }

    private fun listsPage() {
        rule.setContent { AppTheme { ListsPage(lists, settings, onNavigate = { opened += it }) } }
        awaitText("Weekend shop")
    }

    private fun tickAndTakeBack() {
        search()
        tap()
        assertEquals(3L, stock())
        tap()
        assertEquals(0L, stock())
    }

    private fun closedSearchForgets() {
        search()
        tap()
        rule.onNodeWithContentDescription("Close search").performClick()
        search()
        tap()
        assertEquals(3L, stock())
    }

    @Test
    fun `a tick on the list is taken back in its search`() {
        listPage()
        tap()
        search()
        tap()
        assertEquals(0L, stock())
    }

    @Test
    fun `a tick in the list search is taken back on the list after the search closed`() {
        listPage()
        search()
        tap()
        rule.onNodeWithContentDescription("Close search").performClick()
        rule.waitDb { checked(true) }
        tap()
        assertEquals(0L, stock())
    }

    @Test
    fun `the circle in the list search ticks and takes back`() {
        listPage()
        tickAndTakeBack()
    }

    @Test
    fun `the circle in the Lists search ticks and takes back`() {
        listsPage()
        tickAndTakeBack()
    }

    @Test
    fun `closing the Lists search forgets its ticks`() {
        listsPage()
        closedSearchForgets()
    }

    @Test
    fun `a long press in the Lists search asks the number`() {
        listsPage()
        search()
        rule.waitDb { longPressLabel() == "enter another number" }
        circle().performTouchInput { longClick() }
        rule.onNodeWithText("How many did you buy?").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        rule.waitDb { !toBuy() }
        assertEquals(3L, stock())
    }

    @Test
    fun `a read-only list has no long press in the search`() {
        file = null
        listsPage()
        search()
        rule.waitForIdle()
        assertEquals(null, longPressLabel())
    }
}
