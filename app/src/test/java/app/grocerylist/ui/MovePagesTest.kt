package app.grocerylist.ui

import android.content.Context
import androidx.activity.ComponentActivity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.MoveSlot
import app.grocerylist.sync.Cluster
import app.grocerylist.sync.FakeRelays
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.Phone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import java.util.Locale
import kotlin.random.Random

/** The two move pages on top of the real move objects, with invented lists and relays only. */
@RunWith(RobolectricTestRunner::class)
class MovePagesTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(21))
    private lateinit var c: Cluster
    private lateinit var settings: PhoneSettings
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val hosts = listOf("relay-a.example", "relay-b.example")

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }
        c.setUp()
        settings = PhoneSettings(context)
        settings.firstStartDone = true
    }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(70)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun tools(p: Phone) = MoveTools(
        MoveOut(p.store, p.keys, p.sync, { now }, c.rnd),
        MoveIn(p.store, p.keys, p.sync, c.rnd),
        p.keys,
    ) { block -> runBlocking { block() } }

    private fun text(id: Int): String = context.getString(id)

    private fun shown(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    /** The pages read the key file and the store off the main thread: wait for the text before checking it. */
    private fun assertShown(t: String) {
        rule.waitUntil(UI_WAIT_MS) { shown(t) }
        assertTrue("not shown: $t", shown(t))
    }
    private fun assertNotShown(t: String) = assertTrue("shown: $t", !shown(t))

    private fun oldPage(p: Phone) {
        val t = tools(p)
        rule.setContent { AppTheme { MoveOutPage(Lists(p.store, p.keys), settings, t, onBack = {}) } }
        rule.waitForIdle()
    }

    private fun newPage(p: Phone, t: MoveTools = tools(p)): MoveTools {
        rule.setContent { AppTheme { MoveInPage(settings, t, onBack = {}) } }
        rule.waitForIdle()
        return t
    }

    @Test
    fun oldPhoneOffersABackupOfTheListsThatStay() {
        val p = newPhone()
        runBlocking { Lists(p.store, p.keys).create("Pantry", listOf("Dairy")) }
        var backups = 0
        val t = tools(p)
        rule.setContent { AppTheme { MoveOutPage(Lists(p.store, p.keys), settings, t, onBack = {}, onBackup = { backups++ }) } }
        rule.waitForIdle()
        assertShown(text(R.string.settings_backup))
        rule.onNodeWithText(text(R.string.settings_backup)).performClick()
        rule.waitForIdle()
        // The same warning as in Settings comes first, and nothing is written before the person agrees.
        assertShown(text(R.string.backup_warn_title))
        assertEquals(0, backups)
        rule.onNodeWithText(text(R.string.backup_confirm)).performClick()
        rule.waitForIdle()
        assertEquals(1, backups)
    }

    @Test
    fun oldPhoneWithoutSharedListsSaysNothingToMove() {
        val p = newPhone()
        oldPage(p)
        assertShown(text(R.string.move_out_nothing))
        assertNotShown(text(R.string.move_out_scan))
    }

    @Test
    fun withoutACameraNothingIsLockedAndTheScanIsOff() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false)
        val p = c.phones[1]
        oldPage(p)
        assertShown(text(R.string.move_out_no_camera))
        rule.onNodeWithText(text(R.string.move_out_scan)).assertIsNotEnabled()
        assertEquals(MoveOut.Status.Idle, runBlocking { tools(p).out.status() })
    }

    @Test
    fun waitingShowsTheCodeAndAsksBeforeCancel() {
        val n = newPhone()
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        val p = c.phones[1]
        val started = runBlocking { tools(p).out.start(qr, emptyList()) } as MoveOut.Started.Shown
        oldPage(p)
        assertShown(started.code)
        assertShown(text(R.string.move_out_waiting))
        rule.onNodeWithText(text(R.string.move_out_cancel)).performScrollTo().performClick()
        assertShown(text(R.string.move_out_cancel_text))
    }

    @Test
    fun interruptedMoveOffersOnlyCancel() {
        val p = c.phones[1]
        runBlocking { p.store.lockForMove(listOf(c.listId)) }
        oldPage(p)
        assertShown(text(R.string.move_out_interrupted))
        assertNotShown(text(R.string.move_out_scan))
        assertShown(text(R.string.move_out_cancel))
    }

    @Test
    fun newPhoneWithAnAckWaitingShowsProgressAndNoNewMove() {
        val n = newPhone()
        n.keys.update { d -> d.copy(move = MoveSlot.Ack(ByteArray(8))) }
        newPage(n)
        assertShown(text(R.string.move_in_finishing))
        assertNotShown(text(R.string.move_in_show))
    }

    @Test
    fun showMyCodeShowsTheQrAndKeepsItSecure() {
        val n = newPhone()
        val t = newPage(n)
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        rule.waitForIdle()
        assertEquals("message", null, t.inGate.message.value?.let { context.getString(it) })
        assertEquals(settings.relays().take(2), t.inHosts.value)
        rule.waitUntil(UI_WAIT_MS) { shown(text(R.string.move_in_qr_text)) }
        assertTrue(rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    /** The QR code is centred on the page: its centre is the centre of the screen, as on the Share page. */
    private fun assertCentred(description: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty() }
        val qr = rule.onNode(androidx.compose.ui.test.hasContentDescription(description)).fetchSemanticsNode().boundsInRoot
        val page = rule.onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().boundsInRoot
        assertEquals("centre of the QR code", page.center.x, qr.center.x, 1f)
    }

    private fun oldQrCentred() {
        val n = newPhone()
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        val p = c.phones[1]
        runBlocking { tools(p).out.start(qr, emptyList()) }
        oldPage(p)
        assertShown(text(R.string.move_out_waiting))
        assertCentred(text(R.string.move_out_code_qr))
    }

    private fun newQrCentred() {
        val n = newPhone()
        newPage(n)
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        rule.waitUntil(UI_WAIT_MS) { shown(text(R.string.move_in_qr_text)) }
        assertCentred(text(R.string.move_in_qr_desc))
    }

    @Test
    @Config(qualifiers = "en-w320dp-h740dp")
    fun oldPhoneQrIsCentredAt320dp() = oldQrCentred()

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun oldPhoneQrIsCentredAt411dp() = oldQrCentred()

    @Test
    @Config(qualifiers = "en-w320dp-h740dp")
    fun newPhoneQrIsCentredAt320dp() = newQrCentred()

    @Test
    @Config(qualifiers = "en-w411dp-h891dp")
    fun newPhoneQrIsCentredAt411dp() = newQrCentred()

    @Test
    fun oldPhoneWindowIsSecure() {
        oldPage(c.phones[1])
        assertTrue(rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test
    fun everyMoveTextIsInBothLanguagesAndHasNoDash() {
        val ids = app.grocerylist.R.string::class.java.fields
            .filter { f -> listOf("move_", "tour_move_", "tour_settings_move", "settings_move_", "lists_move_open").any { f.name.startsWith(it) } }
            .map { it.getInt(null) }
        assertTrue(ids.size > 60)
        val cfg = Configuration(context.resources.configuration).apply { setLocale(Locale.ITALIAN) }
        val italian = context.createConfigurationContext(cfg)
        for (id in ids) {
            val en = context.getString(id)
            val ita = italian.getString(id)
            assertTrue(en.isNotBlank() && ita.isNotBlank())
            assertNotEquals(en, ita)
            assertTrue("dash in: $en", !en.contains('\u2014') && !en.contains('\u2013'))
            assertTrue("dash in: $ita", !ita.contains('\u2014') && !ita.contains('\u2013'))
        }
    }

    /** The QR text of the new phone's one-time key, as the page shows it. */
    private fun qrOf(n: Phone): String {
        val slot = (n.keys.load() as app.grocerylist.messages.KeyFile.Load.Ok).data.move as MoveSlot.Ephemeral
        val pub = app.grocerylist.crypto.Schnorr.publicKey(app.grocerylist.crypto.SecretKey.fromBytes(slot.secret)!!)
        return app.grocerylist.sync.MoveQr.make(pub, hosts)
    }

    @Test
    fun cancelDialogCancelsTheMove() {
        val n = newPhone()
        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
        val p = c.phones[1]
        runBlocking { tools(p).out.start(qr, emptyList()) }
        oldPage(p)
        assertShown(text(R.string.move_out_cancel))
        rule.onNodeWithText(text(R.string.move_out_cancel)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.move_out_cancel_confirm)).performClick()
        rule.waitForIdle()
        assertEquals(MoveOut.Status.Idle, runBlocking { tools(p).out.status() })
        // Cancel keeps the lists here; delete-here would have removed them.
        assertEquals(app.grocerylist.data.LocalState.NORMAL, runBlocking { p.store.local(c.listId)!!.state })
    }

    @Test
    fun aCodeNobodySentGivesTheNoEventText() {
        val n = newPhone()
        val t = newPage(n)
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput("ABCD-EFGH-JKMN-PQRS")
        rule.onNodeWithText(text(R.string.move_in_confirm)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(R.string.move_in_no_event, t.inGate.message.value)
    }

    @Test
    fun aCodeReadWithoutAConnectionSaysThatTheRelaysCannotBeReached() {
        val n = newPhone()
        val t = newPage(n)
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        t.inHosts.value.forEach { relays.relay("wss://$it/").silent = true }
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput("ABCD-EFGH-JKMN-PQRS")
        rule.onNodeWithText(text(R.string.move_in_confirm)).performScrollTo().performClick()
        assertShown(text(R.string.move_in_unreachable))
    }

    @Test
    fun aMemberThatTakesOverIsToldThatItsEarlierEntryStays() {
        val n = c.phones[2]
        val t = tools(n)
        runBlocking { t.inn.receive(hosts) }
        t.inHosts.value = hosts
        val code = runBlocking { tools(c.phones[1]).out.start(qrOf(n), emptyList()) } as MoveOut.Started.Shown
        newPage(n, t)
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput(code.code)
        rule.onNodeWithText(text(R.string.move_in_confirm)).performScrollTo().performClick()
        assertShown(text(R.string.move_in_old_entry))
    }

    /** A gesture bar of [NAV_PX] at the bottom, large text. */
    private fun largeTextWithGestureBar(page: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) { AppTheme { page() } }
        }
        rule.waitForIdle()
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAV_PX)).build()
            ViewCompat.dispatchApplyWindowInsets(rule.activity.window.decorView, insets)
        }
        rule.waitForIdle()
    }

    private fun assertGapAndRoomAtTheBottom(status: Int, next: Int, last: Int) {
        assertShown(text(next))
        val gap = rule.onNodeWithText(text(next)).getUnclippedBoundsInRoot().top - rule.onNodeWithText(text(status)).getUnclippedBoundsInRoot().bottom
        assertTrue("gap under the status text: $gap", gap >= 8.dp)
        // To the very end, as a person drags: performScrollTo stops as soon as the node is inside the window.
        rule.onNode(androidx.compose.ui.test.hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        val bottom = rule.onNodeWithText(text(last)).fetchSemanticsNode().boundsInRoot.bottom
        val limit = rule.onRoot().fetchSemanticsNode().boundsInRoot.bottom - NAV_PX
        assertTrue("under the gesture bar: $bottom > $limit", bottom <= limit)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun theOldPagesLastButtonStaysAboveTheGestureBar() {
        val p = c.phones[1]
        val n = newPhone()
        runBlocking { tools(n).inn.receive(hosts) }
        runBlocking { tools(p).out.start(qrOf(n), emptyList()) }
        val t = tools(p)
        t.outGate.message.value = R.string.move_out_cancel_unknown
        largeTextWithGestureBar { MoveOutPage(Lists(p.store, p.keys), settings, t, onBack = {}) }
        assertGapAndRoomAtTheBottom(R.string.move_out_cancel_unknown, R.string.move_out_waiting, R.string.move_out_cancel_anyway)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun theNewPagesLastButtonStaysAboveTheGestureBar() {
        val t = tools(newPhone())
        runBlocking { t.inn.receive(hosts) }
        t.inHosts.value = hosts
        t.inGate.message.value = R.string.move_in_no_event
        largeTextWithGestureBar { MoveInPage(settings, t, onBack = {}) }
        assertGapAndRoomAtTheBottom(R.string.move_in_no_event, R.string.move_in_qr_text, R.string.move_in_stop)
    }

    @Test
    fun typedCodeMovesTheListsOrSaysWhyNot() {
        val n = newPhone()
        val t = tools(n)
        runBlocking { t.inn.receive(hosts) }
        t.inHosts.value = hosts
        val code = runBlocking { tools(c.phones[1]).out.start(qrOf(n), emptyList()) } as MoveOut.Started.Shown
        newPage(n, t)
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput(code.code)
        rule.onNodeWithText(text(R.string.move_in_confirm)).performScrollTo().performClick()
        rule.waitForIdle()
        val moved = t.inGate.message.value
        assertTrue("message: $moved", moved == R.string.move_in_moved || moved == R.string.move_in_moved_unconfirmed)
        assertNotNull(runBlocking { n.store.read(c.listId) })
    }

    @Test
    fun theTypedCodeSurvivesTheCompositionBeingBuiltAgainAsOnRotation() {
        val n = newPhone()
        val t = tools(n)
        val show = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { AppTheme { if (show.value) MoveInPage(settings, t, onBack = {}) } }
        rule.onNodeWithText(text(R.string.move_in_show)).performClick()
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput("ABCD-EFGH")
        rule.waitForIdle()
        // The page's own state goes with its composition; the code is in the tools, in memory.
        show.value = false
        rule.waitForIdle()
        show.value = true
        rule.waitForIdle()
        assertEquals("ABCDEFGH", t.typedCode.value.filter { it != '-' && it != ' ' })
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].assertTextContains("ABCD", substring = true)
    }

    @Test
    fun settingsOpensBothMovePages() {
        val opened = mutableListOf<Page>()
        rule.setContent { AppTheme { SettingsPage(settings, emptyLists(androidx.test.core.app.ApplicationProvider.getApplicationContext()), onBack = {}, onNavigate = { opened += it }, onShowTour = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.settings_move_out)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.settings_move_in)).performScrollTo().performClick()
        assertEquals(listOf(Page.MoveOld, Page.MoveNew), opened)
    }

    @Test
    fun listsPageNoticesAMoveThatIsOpen() {
        val p = c.phones[1]
        runBlocking { p.store.lockForMove(listOf(c.listId)) }
        val t = tools(p)
        rule.setContent { AppTheme { ListsPage(Lists(p.store, p.keys), settings, onNavigate = {}, moveOpen = { t.moveOpen() }) } }
        assertShown(text(R.string.lists_move_open))
    }

    private companion object {
        const val NAV_PX = 150
    }
}
