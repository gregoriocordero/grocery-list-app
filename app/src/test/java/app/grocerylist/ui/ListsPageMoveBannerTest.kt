package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.sync.Cluster
import app.grocerylist.sync.FakeRelays
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.Phone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** The Lists page banner for an open move says the right thing for each direction (Run 6 of the two-phone test). Invented data only. */
@RunWith(RobolectricTestRunner::class)
class ListsPageMoveBannerTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val now = 1_800_000_000L
    private val relays = FakeRelays(Random(31))
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private lateinit var c: Cluster
    private lateinit var settings: PhoneSettings

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 31) { now }
        c.setUp()
        settings = PhoneSettings(context).also { it.firstStartDone = true }
    }

    private fun tools(p: Phone) = MoveTools(
        MoveOut(p.store, p.keys, p.sync, { now }, c.rnd), MoveIn(p.store, p.keys, p.sync, c.rnd), p.keys,
    ) { block -> runBlocking { block() } }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(88)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    /** The new phone confirmed while no relay took its acknowledgement: the confirmation is open on it, as after both apps were killed in the middle. */
    private fun confirmationOpen(n: Phone) {
        val old = c.phones[1]
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { MoveOut(old.store, old.keys, old.sync, { now }, c.rnd) { old.hook(it) }.start(qr, emptyList()) } as MoveOut.Started.Shown).code
        c.urls.forEach { relays.relay(it).refuse = true }
        runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.confirm(code, hosts, emptyList()) }
    }

    private fun show(p: Phone) {
        val t = tools(p)
        rule.setContent {
            AppTheme { ListsPage(Lists(p.store, p.keys), settings, onNavigate = {}, moveOpen = { t.moveOpen() }, moveInOpen = { t.moveInOpen() }) }
        }
        rule.waitForIdle()
        Thread.sleep(500)
        rule.waitForIdle()
    }

    private fun shown(id: Int) = rule.onAllNodesWithText(context.getString(id)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the receiving phone with an open confirmation gets its own text, not the old phone text`() {
        val n = newPhone()
        confirmationOpen(n)
        show(n)
        assertTrue(shown(R.string.lists_move_in_open))
        assertEquals(false, shown(R.string.lists_move_open))
    }

    @Test
    fun `the receiving phone that only shows its code has nothing to finish and no banner`() {
        val n = newPhone()
        runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) }
        show(n)
        assertEquals(false, shown(R.string.lists_move_in_open))
        assertEquals(false, shown(R.string.lists_move_open))
    }

    @Test
    fun `the old phone keeps its text and gets no receiving text`() {
        val old = c.phones[1]
        runBlocking { old.store.lockForMove(listOf(c.listId)) }
        show(old)
        assertTrue(shown(R.string.lists_move_open))
        assertEquals(false, shown(R.string.lists_move_in_open))
    }
}
