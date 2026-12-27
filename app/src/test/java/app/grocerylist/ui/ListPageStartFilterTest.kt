package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import app.grocerylist.data.CreateResult
import app.grocerylist.shared.Ids
import app.grocerylist.shared.addItem
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.sync.Join
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.RelayPort
import app.grocerylist.sync.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The filter a List page opens with: "All" for a list without items, so that its categories are seen; else "To buy". */
@RunWith(RobolectricTestRunner::class)
class ListPageStartFilterTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    /** Runs before a read of the key file: a test holds the read of the access level with it. */
    @Volatile private var onKeyRead: () -> Unit = {}
    private val now = 1_800_000_000L
    private lateinit var db: AppDatabase
    private lateinit var context: Context
    private lateinit var lists: Lists
    private lateinit var settings: PhoneSettings
    private lateinit var moves: MoveTools
    private lateinit var scope: CoroutineScope
    private lateinit var sync: Sync
    private lateinit var store: ListStore
    private lateinit var keys: KeyFile
    private object Silent : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> = emptyMap()
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = emptyMap()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = ListStore(db)
        keys = KeyFile(read = { onKeyRead(); file }, write = { file = it })
        sync = Sync(store, keys, Silent, { now })
        lists = Lists(store, keys)
        settings = PhoneSettings(context)
        moves = MoveTools(MoveOut(store, keys, sync, { now }), MoveIn(store, keys, sync, clock = { now }), keys) { block -> runBlocking { block() } }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() = rule.closeAfterPage(db)

    /** A new process: its own JoinRuns, whose arrivals count from 0. */
    private fun newProcess() = JoinRuns(Join(store, keys, sync, { now }), scope, { listOf("nos.lol") }, { now }, { 1_000_000L })

    private fun text(id: Int) = context.getString(id)
    private fun shown(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun await(t: String) = rule.waitUntil(UI_WAIT_MS) { shown(t) }
    private fun assertFilter(id: Int) = rule.onNodeWithText(text(id)).assertIsSelected()
    private fun scrollTo(t: String) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(t))
        rule.onNodeWithText(t).assertIsDisplayed()
    }

    private fun create(categories: List<String>, items: List<String> = emptyList()): String = runBlocking {
        val id = (lists.create("Zorblax", categories) as CreateResult.Created).listId
        for (name in items) add(id, name)
        id
    }

    private fun add(listId: String, name: String) = runBlocking {
        val st = lists.store.read(listId)!!
        val itemId = Ids.next(st.categories.keys + st.items.keys + st.deletedItems)
        lists.edit(listId) { s, key -> addItem(s, key, itemId, visibleCategories(st).first(), name) }
    }

    /** The app on the Lists page, the list "Zorblax" opened. */
    private fun open(): StateRestorationTester {
        settings.firstStartDone = true
        val tester = StateRestorationTester(rule)
        val joins = newProcess()
        tester.setContent { AppTheme { AppNav(lists, settings, joins, moves) } }
        await("Zorblax")
        rule.onNodeWithText("Zorblax").performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        return tester
    }

    private fun addCategory(name: String) {
        rule.onNodeWithText(text(R.string.list_add_category)).performClick()
        await(text(R.string.editor_field_name))
        rule.onNode(hasSetTextAction()).performTextInput(name)
        rule.onNodeWithText(text(R.string.save)).performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
    }

    @Test
    fun `a new list from the template shows its twelve categories at once`() {
        settings.firstStartDone = true
        val joins = newProcess()
        rule.setContent { AppTheme { AppNav(lists, settings, joins, moves) } }
        await(text(R.string.new_list_title))
        rule.onAllNodesWithText(text(R.string.new_list_title))[0].performClick()
        await(text(R.string.new_list_create))
        rule.onNode(hasSetTextAction()).performTextInput("Zorblax")
        rule.onNodeWithText(text(R.string.new_list_template)).performClick()
        rule.onNodeWithText(text(R.string.new_list_create)).performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_all)
        assertEquals(12, settings.template().size)
        settings.template().forEach { scrollTo(sentenceCase(it)) }
    }

    @Test
    fun `an empty list opens on All and stays there after the first item`() {
        val id = create(listOf("Wibble"))
        open()
        assertFilter(R.string.list_filter_all)
        add(id, "Milk")
        await("Milk")
        assertFilter(R.string.list_filter_all)
    }

    @Test
    fun `a list with items opens on To buy and hides a category with nothing in it`() {
        create(listOf("Wibble", "Frob"), listOf("Milk"))
        open()
        assertFilter(R.string.list_filter_to_buy)
        assertEquals(false, shown("Frob"))
    }

    @Test
    fun `after Add category the page shows All and the new category`() {
        create((1..30).map { "Zone %02d".format(it) }, listOf("Milk"))
        open()
        addCategory("Quux")
        assertFilter(R.string.list_filter_all)
        rule.onNodeWithText("Quux").assertIsDisplayed()
    }

    private fun typing() = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    /**
     * Runs [act] with the reads of the key file held where [holds] says so, as a sync writing that file holds them: the
     * access level comes late. The page may show [row] before that or wait for it, so that wait has its own short limit.
     */
    private fun withLateAccess(row: String, holds: () -> Boolean = { true }, act: () -> Unit) {
        val release = CountDownLatch(1)
        onKeyRead = { if (holds()) release.await(UI_WAIT_MS, TimeUnit.MILLISECONDS) }
        act()
        runCatching { rule.waitUntil(5_000) { !typing() && shown(row) } }
        release.countDown()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
    }

    @Test
    fun `the new category stays in view when the access level is read late`() {
        val id = create((1..30).map { "Zone %02d".format(it) }, listOf("Milk"))
        open()
        // Only reads made after the new category is saved, so that the save itself goes through.
        withLateAccess("Quux", holds = { db.listDao().categories(id).size > 30 }) {
            rule.onNodeWithText(text(R.string.list_add_category)).performClick()
            await(text(R.string.editor_field_name))
            rule.onNode(hasSetTextAction()).performTextInput("Quux")
            rule.onNodeWithText(text(R.string.save)).performClick()
        }
        rule.onNodeWithText("Quux").assertIsDisplayed()
    }

    @Test
    fun `an item opened from the search stays in view when the access level is read late`() {
        create(listOf("Wibble"), (1..30).map { "Item %02d".format(it) })
        settings.firstStartDone = true
        val joins = newProcess()
        rule.setContent { AppTheme { AppNav(lists, settings, joins, moves) } }
        await("Zorblax")
        rule.onNodeWithContentDescription(text(R.string.search_open)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Item 30")
        val result = rule.awaitNode(hasText("Item 30") and hasClickAction() and !hasSetTextAction())
        withLateAccess("Item 30") { result.performClick() }
        rule.onNodeWithText("Item 30").assertIsDisplayed()
    }

    private fun tickAll(id: String) = runBlocking {
        for (itemId in lists.store.read(id)!!.items.keys.toList()) lists.tickByCircle(id, itemId, true, false, mutableStateMapOf())
    }

    /** The Lists page with the search open and [query] typed; the result is in the tree. */
    private fun openFromSearch(query: String): StateRestorationTester {
        settings.firstStartDone = true
        val tester = StateRestorationTester(rule)
        val joins = newProcess()
        tester.setContent { AppTheme { AppNav(lists, settings, joins, moves) } }
        await("Zorblax")
        rule.onNodeWithContentDescription(text(R.string.search_open)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput(query)
        rule.awaitNode(hasText(query) and hasClickAction() and !hasSetTextAction())
        return tester
    }

    private fun resultRow(name: String) = rule.onNode(hasText(name) and hasClickAction() and !hasSetTextAction())

    @Test
    fun `an item opened from the search is shown when everything on the list is ticked`() {
        val id = create(listOf("Wibble"), listOf("Milk"))
        tickAll(id)
        openFromSearch("Milk")
        resultRow("Milk").performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_to_buy)
        assertEquals(false, shown(text(R.string.list_nothing_to_buy)))
        rule.onNodeWithText("Milk").assertIsDisplayed()
    }

    @Test
    fun `a ticked item opened from the search stays in view when the access level is read late`() {
        val id = create(listOf("Wibble"), listOf("Milk"))
        tickAll(id)
        openFromSearch("Milk")
        withLateAccess("Milk") { resultRow("Milk").performClick() }
        assertFilter(R.string.list_filter_to_buy)
        rule.onNodeWithText("Milk").assertIsDisplayed()
    }

    @Test
    fun `the last of many ticked items opened from the search is the one shown`() {
        val id = create(listOf("Wibble"), (1..30).map { "Item %02d".format(it) })
        tickAll(id)
        openFromSearch("Item 30")
        resultRow("Item 30").performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_to_buy)
        rule.onNodeWithText("Item 30").assertIsDisplayed()
    }

    @Test
    fun `tapping the filter after opening a ticked item from the search hides it again`() {
        val id = create(listOf("Wibble"), listOf("Milk"))
        tickAll(id)
        openFromSearch("Milk")
        resultRow("Milk").performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        rule.onNodeWithText("Milk").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.list_filter_all)).performClick()
        rule.onNodeWithText(text(R.string.list_filter_to_buy)).performClick()
        rule.waitForIdle()
        assertEquals(false, shown("Milk"))
        assertEquals(true, shown(text(R.string.list_nothing_to_buy)))
    }

    @Test
    fun `a ticked item opened from the search is still shown after the saved state is restored`() {
        val id = create(listOf("Wibble"), listOf("Milk"))
        tickAll(id)
        val tester = openFromSearch("Milk")
        resultRow("Milk").performClick()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_to_buy)
        rule.onNodeWithText("Milk").assertIsDisplayed()
    }

    @Test
    fun `a list opened from its row with everything ticked shows nothing left to buy`() {
        val id = create(listOf("Wibble"), listOf("Milk"))
        tickAll(id)
        open()
        rule.waitForIdle()
        assertEquals(true, shown(text(R.string.list_nothing_to_buy)))
        assertEquals(false, shown("Milk"))
    }

    @Test
    fun `Add category from the empty state shows the new category`() {
        create(emptyList())
        open()
        rule.onNodeWithText(text(R.string.list_filter_to_buy)).performClick()
        addCategory("Quux")
        assertFilter(R.string.list_filter_all)
        rule.onNodeWithText("Quux").assertIsDisplayed()
    }

    @Test
    fun `leaving the category editor without saving keeps the filter`() {
        create(listOf("Wibble"), listOf("Milk"))
        open()
        rule.onNodeWithText(text(R.string.list_add_category)).performClick()
        await(text(R.string.editor_field_name))
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_to_buy)
    }

    @Test
    fun `the choice survives rotation and the restore of the saved state`() {
        create(listOf("Wibble"))
        val tester = open()
        rule.onNodeWithText(text(R.string.list_filter_to_buy)).performClick()
        tester.emulateSavedInstanceStateRestore()
        await(text(R.string.list_add_item))
        rule.waitForIdle()
        assertFilter(R.string.list_filter_to_buy)
    }
}
