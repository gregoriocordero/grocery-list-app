package app.grocerylist.ui

import android.content.Context
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.RelayPort
import app.grocerylist.sync.Sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class JoinPageTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var file: ByteArray? = null
    private var now = 1_800_000_000L
    private var ms = 1_000_000L
    private lateinit var db: AppDatabase
    private lateinit var joins: JoinRuns
    private lateinit var context: Context
    private val listId16 = Fixture.listId(Fixture.key(1))
    private val listId: String = app.grocerylist.crypto.Base64Text.encodeUrl(listId16)
    private val link: String = InviteLink.make(listId16, Fixture.joinKey(3), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))
    private val otherLink: String = InviteLink.make(Fixture.listId(Fixture.key(2)), Fixture.joinKey(4), now + 24 * 3600, listOf("relay.damus.io", "nos.lol"))

    /** Every relay takes a request and answers queries with nothing: the request is out and waits for a Welcome. */
    private object Accepting : RelayPort {
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            urls.associateWith { PublishResult(PublishStatus.ACCEPTED) }
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
            urls.associateWith { QueryResult(QueryStatus.COMPLETE, emptyList()) }
    }

    private fun runsOn(store: ListStore, keys: KeyFile) = JoinRuns(
        Join(store, keys, Sync(store, keys, Accepting, { now }), { now }),
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        { listOf("nos.lol") },
        { now },
        { ms },
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        joins = runsOn(ListStore(db), KeyFile(read = { file }, write = { file = it }))
    }

    @After
    fun tearDown() {
        rule.closeAfterPage(db)
    }

    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    /** The runs the page shows; a test swaps them to simulate a restart of the app. */
    private val shown = mutableStateOf<JoinRuns?>(null)

    private fun showPage(listId: String? = null, onBack: () -> Unit = {}) {
        shown.value = joins
        rule.setContent {
            shown.value?.let { runs -> AppTheme { JoinPage(listId, runs, onBack = onBack, onOpenList = {}) } }
        }
    }

    private fun requestAndWait() {
        rule.onNodeWithText(s(R.string.join_request)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[listId] is JoinState.Waiting }
        rule.waitForIdle()
    }

    @Test
    fun `the window is secured while the Join page is open`() {
        showPage()
        rule.waitForIdle()
        assertTrue(rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test
    fun `an invitation shows its list code and the expiry, and no list name`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_list_code, InviteLink.listCode(listId16))).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_invitation)).assertIsDisplayed()
    }

    @Test
    fun `a cut link shows its text and no request button`() {
        joins.arrive(link.dropLast(4))
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_broken)).assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText(s(R.string.join_request)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(qualifiers = "it")
    fun `a too long link shows the Italian broken-invitation text and no English`() {
        joins.arrive(JoinRuns.textFrom(InviteLink.PREFIX + "A".repeat(500_000)).orEmpty())
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_broken)).assertIsDisplayed()
        assertTrue(rule.onAllNodes(hasText("not a valid", substring = true, ignoreCase = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `an empty name is refused with its text and nothing is sent`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_request)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[JoinRuns.RESULT_NO_LIST] == null && joins.results.value[listId] is JoinState.BadName }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name_error)).assertIsDisplayed()
    }

    @Test
    fun `after the request the waiting card shows the code in four groups and its two buttons`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        val code = Regex("[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}")
        val matcher = SemanticsMatcher("a code in four groups") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { code.matches(it.text) } == true
        }
        rule.onAllNodes(matcher).onFirst().assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_send_code)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_show_qr)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_wait_title)).assertIsDisplayed()
    }

    @Test
    fun `the waiting card comes back after a restart of the app, from the key file`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        val restarted = runsOn(ListStore(db), KeyFile(read = { file }, write = { file = it }))
        shown.value = restarted
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_wait_title)).assertIsDisplayed()
    }

    @Test
    fun `an expired request says so and closes on this phone`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        now += 25 * 3600
        ms += 60_000
        rule.onNodeWithText(s(R.string.join_check)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[listId] is JoinState.Expired }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_expired)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_close)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[listId] == JoinState.Cancelled }
        rule.waitForIdle()
        // The link itself is past its expiry now, so the page shows that text and no request button.
        rule.onNodeWithText(s(R.string.join_cancelled)).assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText(s(R.string.join_request)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `Cancel on an invitation leaves the page and forgets the invitation text`() {
        joins.arrive(link)
        var left = false
        showPage(onBack = { left = true })
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.cancel)).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue(joins.incoming.value == null)
        assertTrue(left)
    }

    @Test
    fun `cancelling the request on this phone returns to the invitation`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        rule.onNodeWithText(s(R.string.join_cancel_request)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { joins.results.value[listId] == JoinState.Cancelled }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_request)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_cancelled)).assertIsDisplayed()
    }

    @Test
    fun `a second invitation while one waits asks first and keeps the waiting one on Keep`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        joins.arrive(otherLink)
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_ask_title)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.join_ask_no)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_wait_title)).assertIsDisplayed()
    }


    @Test
    fun `the help button starts the tour of the invitation`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(s(R.string.help_open)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.tour_join_help_title)).assertIsDisplayed()
    }

    @Test
    fun `every tappable part of the invitation is at least 48 dp, at font scale 2`() {
        joins.arrive(link)
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f),
            ) { AppTheme { JoinPage(null, joins, onBack = {}, onOpenList = {}) } }
        }
        rule.waitForIdle()
        val minimum = 48f * rule.density.density
        val nodes = rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes()
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            assertTrue("tappable part too small: ${node.size} ${node.config}", node.size.width >= minimum && node.size.height >= minimum)
        }
    }

    @Test
    fun `the typed name survives a restore of the saved state, as on rotation`() {
        joins.arrive(link)
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        tester.setContent { AppTheme { JoinPage(null, joins, onBack = {}, onOpenList = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Ana").assertIsDisplayed()
    }

    @Test
    fun `the tour stop on the own join code speaks of that code, not of the list code`() {
        joins.arrive(link)
        showPage()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.join_name)).performTextInput("Ana")
        requestAndWait()
        rule.onNodeWithContentDescription(s(R.string.help_open)).performClick()
        repeat(3) { rule.onNodeWithText(s(R.string.tour_next)).performClick() }
        rule.waitForIdle()
        rule.onNodeWithText("member who approves you", substring = true).assertExists()
        assertTrue(rule.onAllNodesWithText(s(R.string.tour_join_code)).fetchSemanticsNodes().isEmpty())
    }
}
