package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.LocalState
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.sync.Cluster
import app.grocerylist.sync.FakeRelays
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.Phone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** The cancel result, the way out of a clean-up that never ends, Stop receiving. */
@RunWith(RobolectricTestRunner::class)
class MoveCancelPageTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(33))
    private lateinit var c: Cluster
    private lateinit var settings: PhoneSettings
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private val urlB = "wss://relay-b.example/"

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }
        c.setUp()
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(71)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun tools(p: Phone) = MoveTools(
        MoveOut(p.store, p.keys, p.sync, { now }, c.rnd),
        MoveIn(p.store, p.keys, p.sync, c.rnd),
        p.keys,
    ) { block -> runBlocking { block() } }

    private fun text(id: Int): String = context.getString(id)
    // A read during a layout pass throws under load: it counts as not shown yet, the next poll reads again.
    private fun shown(t: String) = try { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() } catch (e: IllegalArgumentException) { false }
    private fun assertShown(t: String) {
        rule.waitUntil(UI_WAIT_MS) { shown(t) }
        assertTrue("not shown: $t", shown(t))
    }
    private fun assertGone(t: String) {
        rule.waitUntil(UI_WAIT_MS) { !shown(t) }
        assertFalse("shown: $t", shown(t))
    }
    private fun slot(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.move

    /** The old phone with a started move to [n]; the code of [n] is for the hosts. */
    private fun started(): Pair<Phone, Phone> {
        val n = newPhone()
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        val p = c.phones[1]
        runBlocking { tools(p).out.start(qr, emptyList()) }
        return p to n
    }

    private fun outPage(p: Phone, t: MoveTools) {
        rule.setContent { AppTheme { MoveOutPage(Lists(p.store, p.keys), settings, t, onBack = {}) } }
        rule.waitForIdle()
    }

    private fun cancelOnPage() {
        rule.onNodeWithText(text(R.string.move_out_cancel)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.move_out_cancel_confirm)).performClick()
        rule.waitForIdle()
    }

    // ---- 1

    @Test
    fun cancelWithEveryRelayInformedSaysCancelledAndShowsNoNotice() {
        val (p, _) = started()
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cancel))
        cancelOnPage()
        assertEquals(R.string.move_out_cancelled, t.outGate.message.value)
        assertFalse(runBlocking { t.out.cleanupPending() })
        assertGone(text(R.string.move_out_cleanup_notice))
    }

    @Test
    fun cancelWithARelayThatRefusesWarnsKeepsTheNoticeAndLetsItGoByItself() {
        val (p, _) = started()
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cancel))
        relays.relay(urlB).refuse = true
        cancelOnPage()
        assertEquals(R.string.move_out_cancel_not_informed, t.outGate.message.value)
        assertEquals(LocalState.NORMAL, runBlocking { p.store.local(c.listId)!!.state })
        assertTrue(slot(p) is MoveSlot.Retired)
        assertShown(text(R.string.move_out_cleanup_notice))
        // The app (start, foreground, the 15-minute work) finishes the clean-up: the notice goes without a tap.
        relays.healthy()
        assertTrue(runBlocking { t.out.finishCleanup() })
        assertGone(text(R.string.move_out_cleanup_notice))
    }

    @Test
    fun listsPageShowsTheSameNoticeUntilTheCleanupIsDone() {
        val (p, _) = started()
        val t = tools(p)
        relays.relay(urlB).refuse = true
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { t.out.cancelResult() })
        rule.setContent {
            AppTheme { ListsPage(Lists(p.store, p.keys), settings, onNavigate = {}, cleanupPending = { t.cleanupPending() }) }
        }
        assertShown(text(R.string.move_out_cleanup_notice))
        relays.healthy()
        runBlocking { t.out.finishCleanup() }
        assertGone(text(R.string.move_out_cleanup_notice))
    }

    @Test
    fun everyCancelResultHasItsOwnText() {
        val ids = MoveOut.Cancelled.entries.map { it.text() }
        assertEquals(MoveOut.Cancelled.entries.size, ids.toSet().size)
        assertEquals(R.string.move_out_cancelled, MoveOut.Cancelled.Final.text())
        assertEquals(R.string.move_out_cancel_failed, MoveOut.Cancelled.Failed.text())
        assertNotEquals(R.string.move_out_cancelled, MoveOut.Cancelled.RelaysNotInformed.text())
    }

    @Test
    fun noNoticeWhenNothingIsOpen() {
        val p = c.phones[1]
        val t = tools(p)
        outPage(p, t)
        assertNull(slot(p))
        assertFalse(shown(text(R.string.move_out_cleanup_notice)))
    }

    // ---- cancel looks first

    private fun silence(on: Boolean) = hosts.plus("relay-c.example").forEach { relays.relay("wss://$it/").silent = on }

    private fun confirmed(n: Phone, p: Phone) {
        val code = (runBlocking { tools(p).out.status() } as MoveOut.Status.Waiting).code
        runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).confirm(code, hosts, emptyList()) }
    }

    @Test
    fun cancelAfterTheNewPhoneFinishedSaysSoAndDeletesHere() {
        val (p, n) = started()
        confirmed(n, p)
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cancel))
        cancelOnPage()
        assertShown(text(R.string.move_out_cancel_finished))
        assertNull(runBlocking { p.store.local(c.listId) })
        assertFalse(shown(text(R.string.move_out_cancel_anyway)))
    }

    @Test
    fun cancelOfflineAsksASecondTime() {
        val (p, _) = started()
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cancel))
        assertFalse(shown(text(R.string.move_out_cancel_anyway)))
        silence(true)
        cancelOnPage()
        assertShown(text(R.string.move_out_cancel_unknown))
        assertShown(text(R.string.move_out_check))
        rule.onNodeWithText(text(R.string.move_out_cancel_anyway)).performScrollTo().performClick()
        assertShown(text(R.string.move_out_cancel_anyway_text))
        assertEquals(LocalState.MOVING, runBlocking { p.store.local(c.listId)!!.state })
        rule.onNodeWithText(text(R.string.move_out_cancel_confirm)).performClick()
        assertShown(text(R.string.move_out_cancel_not_informed))
        assertEquals(LocalState.NORMAL, runBlocking { p.store.local(c.listId)!!.state })
    }

    @Test
    fun theStillFinishingTextOffersCancelAnyway() {
        val (p, _) = started()
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cancel))
        t.outGate.message.value = MoveOut.Cancelled.NewPhoneFinishing.text()
        assertShown(text(R.string.move_out_cancel_finishing))
        assertShown(text(R.string.move_out_cancel_anyway))
        assertShown(text(R.string.move_out_check))
    }

    // ---- 2

    /** A cancelled move whose relay never answers: the slot is Retired and a new try fails right now. */
    private fun stuckCleanup(): Phone {
        val (p, _) = started()
        relays.relay(urlB).refuse = true
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { tools(p).out.cancelResult() })
        return p
    }

    private fun scanStart(t: MoveTools, p: Phone) {
        // The scanner is the camera: the page's start is what a scan calls, so the test calls the same work.
        val n = newPhone()
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        t.run(t.outGate) { val r = t.out.start(qr, settings.relays()); t.noteStart(r); r.text() }
    }

    @Test
    fun giveUpCleanupEmptiesOnlyARetiredSlot() {
        val p = stuckCleanup()
        val out = tools(p).out
        assertTrue(runBlocking { out.giveUpCleanup() })
        assertNull(slot(p))
        assertFalse(runBlocking { out.cleanupPending() })
        // Nothing open: nothing to give up.
        assertFalse(runBlocking { out.giveUpCleanup() })
        // A receive key and a move out are not a clean-up: they stay.
        val x = newPhone()
        runBlocking { MoveIn(x.store, x.keys, x.sync, c.rnd).receive(hosts) }
        assertFalse(runBlocking { tools(x).out.giveUpCleanup() })
        assertTrue(slot(x) is MoveSlot.Ephemeral)
        val (q, _) = started()
        assertFalse(runBlocking { tools(q).out.giveUpCleanup() })
        assertTrue(slot(q) is MoveSlot.Out)
    }

    @Test
    fun aRefusedStartOffersTheWayOutAndBothAnswersWork() {
        val p = stuckCleanup()
        val t = tools(p)
        outPage(p, t)
        assertShown(text(R.string.move_out_cleanup_notice))
        // No try has failed yet on this page: no way out is offered.
        assertFalse(shown(text(R.string.move_out_giveup)))
        scanStart(t, p)
        assertShown(text(R.string.move_out_giveup))
        rule.onNodeWithText(text(R.string.move_out_giveup)).performScrollTo().performClick()
        assertShown(text(R.string.move_out_giveup_text))
        assertTrue(text(R.string.move_out_giveup_text).contains("both phones write as the same person"))
        // No: nothing changes.
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue(slot(p) is MoveSlot.Retired)
        // Yes: the slot is empty and the notice is gone.
        rule.onNodeWithText(text(R.string.move_out_giveup)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.move_out_giveup_confirm)).performClick()
        rule.waitForIdle()
        assertNull(slot(p))
        assertEquals(R.string.move_out_giveup_done, t.outGate.message.value)
        assertGone(text(R.string.move_out_cleanup_notice))
        assertGone(text(R.string.move_out_giveup_confirm))
    }

    @Test
    fun theNoticeNamesTheRelaysThatDidNotAnswerAndCheckAgainEndsIt() {
        val p = stuckCleanup()
        val t = tools(p)
        outPage(p, t)
        val one = context.resources.getQuantityString(R.plurals.move_out_cleanup_left, 1, 1, "relay-b.example")
        // No round in this run of the page's objects: every relay of the stored slot is named.
        assertShown(context.resources.getQuantityString(R.plurals.move_out_cleanup_left, runBlocking { t.out.cleanupHosts() }.size, runBlocking { t.out.cleanupHosts() }.size, runBlocking { t.out.cleanupHosts() }.joinToString(", ")))
        rule.onNodeWithText(text(R.string.move_out_check)).performScrollTo().performClick()
        assertShown(one)
        assertShown(text(R.string.move_out_giveup))
        relays.healthy()
        rule.onNodeWithText(text(R.string.move_out_check)).performScrollTo().performClick()
        assertGone(text(R.string.move_out_cleanup_notice))
        assertNull(slot(p))
    }

    @Test
    fun theWayOutIsNotOfferedWhenTheNewTrySucceeds() {
        val p = stuckCleanup()
        val t = tools(p)
        outPage(p, t)
        relays.healthy()
        scanStart(t, p)
        rule.waitForIdle()
        assertFalse(shown(text(R.string.move_out_giveup)))
        assertTrue(t.cleanupStuck.value.not())
    }

    @Test
    fun aRefusedReceiveOffersTheWayOutOnTheNewPhonePage() {
        val p = stuckCleanup()
        val t = tools(p)
        rule.setContent { AppTheme { MoveInPage(settings, t, onBack = {}) } }
        assertShown(text(R.string.move_out_cleanup_notice))
        assertFalse(shown(text(R.string.move_out_giveup)))
        assertShown(text(R.string.move_in_show))
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        assertShown(text(R.string.move_in_cleanup))
        assertShown(text(R.string.move_out_giveup))
        rule.onNodeWithText(text(R.string.move_out_giveup)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.move_out_giveup_confirm)).performClick()
        rule.waitForIdle()
        assertNull(slot(p))
    }

    // ---- 3

    @Test
    fun stopReceivingEndsTheCodeAndLeavingThePageAsksNothingAndKeepsIt() {
        val n = newPhone()
        val t = tools(n)
        val show = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { AppTheme { if (show.value) MoveInPage(settings, t, onBack = {}) } }
        assertShown(text(R.string.move_in_show))
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        assertShown(text(R.string.move_in_stop))
        assertTrue(slot(n) is MoveSlot.Ephemeral)
        // Leaving the page: no question, the code stays open.
        show.value = false
        rule.waitForIdle()
        assertTrue(slot(n) is MoveSlot.Ephemeral)
        show.value = true
        rule.waitForIdle()
        assertShown(text(R.string.move_in_stop))
        // The button ends it.
        rule.onNodeWithText(text(R.string.move_in_stop)).performScrollTo().performClick()
        rule.waitForIdle()
        assertShown(text(R.string.move_in_show))
        assertNull(slot(n))
        assertEquals(R.string.move_in_stopped_receiving, t.inGate.message.value)
        assertEquals("", t.typedCode.value)
        assertTrue(t.inHosts.value.isEmpty())
    }

    @Test
    fun stopReceivingFreesAPhoneThatCouldNotMoveBecauseOfItsOpenCode() {
        val n = newPhone()
        val t = tools(n)
        runBlocking { t.inn.receive(hosts) }
        val qr = (runBlocking { MoveIn(c.phones[1].store, c.phones[1].keys, c.phones[1].sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        assertEquals(
            MoveOut.Started.Refused(MoveOut.Refusal.ReceiveOpen),
            runBlocking { tools(n).out.start(qr, emptyList()) },
        )
        assertTrue(runBlocking { t.inn.stopReceiving() })
        assertNull(slot(n))
    }

    @Test
    fun theReceiveOpenTextNamesTheButtonInBothLanguages() {
        val cfg = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ITALIAN) }
        for (c in listOf(context, context.createConfigurationContext(cfg))) {
            assertTrue(c.getString(R.string.move_out_receive_open).contains(c.getString(R.string.move_in_stop)))
            assertTrue(c.getString(R.string.move_out_receive_open).contains(c.getString(R.string.settings_move_in)))
        }
    }
}
