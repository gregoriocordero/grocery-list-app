package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import app.grocerylist.R
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.Leave
import app.grocerylist.sync.Phone
import app.grocerylist.sync.freshPhone
import app.grocerylist.sync.pendingKeyPair
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A person who joined in this run of the app and meets an invitation to the same list again is not thrown into the old copy. */
@RunWith(RobolectricTestRunner::class)
class JoinRejoinPageTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private lateinit var phone: Phone
    private lateinit var runs: JoinRuns
    private val opened = mutableListOf<String>()
    private val id get() = world.c.listId

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        phone = world.c.freshPhone(tmp.newFolder("joiner"), world.relays, 70)
        runs = JoinRuns(Join(phone.store, phone.keys, phone.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { ms })
    }

    private var ms = 0L

    private fun restart() {
        runs = JoinRuns(Join(phone.store, phone.keys, phone.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { ms })
    }

    private fun s(r: Int) = rule.activity.getString(r)
    private fun shown(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(what: () -> Boolean) = runBlocking { repeat(500) { if (!what()) delay(10) }; assertTrue(what()) }

    /** The phone asks, the creator approves, the check gives Joined. */
    private fun joinInThisRun() {
        val made = world.invite()
        runs.draft(made.link)
        runs.start(made.link, "Dana")
        waitFor { runs.results.value[id] is JoinState.Waiting }
        val pub = phone.pendingKeyPair(id).publicKey
        runBlocking { world.tools(world.c.creatorPhone).approve.approve(id, made.id, Hex.encode(pub), Derive.checkCode(world.c.listId16, pub), "Dana", world.c.hosts) }
        runs.check(id)
        waitFor { runs.results.value[id] is JoinState.Joined }
        runs.draft(null)
    }

    private fun show() = rule.setContent { AppTheme { JoinPage(null, runs, onBack = {}, onOpenList = { opened += it }) } }

    private fun leaveThenOpen(again: Boolean) {
        joinInThisRun()
        runBlocking { Leave(phone.store, phone.keys).leave(id) }
        val link = world.invite().link
        runs.arrive(link)
        if (again) runs.arrive(link)
        show()
        waitFor { shown(s(R.string.join_request)) }
        runBlocking { delay(JoinRuns.LOOK_DELAY_MS + 300) }
        rule.waitForIdle()
        assertTrue("the old copy was opened", opened.isEmpty())
        assertTrue(shown(s(R.string.join_request)))
    }

    @Test
    fun afterLeavingANewInvitationShowsTheFormAndOpensNoOldCopy() = leaveThenOpen(again = false)

    @Test
    fun afterLeavingTheSameInvitationTwiceShowsTheFormAndOpensNoOldCopy() = leaveThenOpen(again = true)

    /** The creator removed this phone, and a check ran (the waiting card or the start of the app). Then a new invitation. */
    private fun removedThenOpen(restarted: Boolean) {
        joinInThisRun()
        runBlocking { phone.store.changeLocal(id) { it.copy(notInList = true) } }
        if (restarted) restart()
        runs.arrive(world.invite().link)
        ms += JoinRuns.MIN_CHECK_MS
        assertTrue(runs.check(id))
        waitFor { id !in runs.running.value && runs.results.value[id] !is JoinState.Joined }
        show()
        waitFor { shown(s(R.string.join_request)) }
        runBlocking { delay(JoinRuns.LOOK_DELAY_MS + 300) }
        rule.waitForIdle()
        assertTrue("nobody cancelled", !shown(s(R.string.join_cancelled)))
    }

    @Test
    fun aRemovedMemberOpensANewInvitationWithoutACancelledText() = removedThenOpen(restarted = false)

    @Test
    fun aRemovedMemberOpensANewInvitationAfterARestartWithoutACancelledText() = removedThenOpen(restarted = true)

    @Test
    fun aPageForAListWithoutARequestShowsThePasteField() {
        rule.setContent { AppTheme { JoinPage(id, runs, onBack = {}, onOpenList = {}) } }
        runBlocking { delay(300) }
        rule.waitForIdle()
        assertTrue("nobody cancelled", !shown(s(R.string.join_cancelled)))
        assertTrue(shown(s(R.string.join_paste)))
    }

    @Test
    fun aMemberWhoJoinedInThisRunSeesAlreadyMemberWithoutFormAndStaysOnThePage() {
        joinInThisRun()
        runs.arrive(world.invite().link)
        show()
        waitFor { shown(s(R.string.join_already)) }
        rule.waitForIdle()
        assertTrue(opened.isEmpty())
        assertTrue(!shown(s(R.string.join_request)))
        assertEquals(JoinState.AlreadyMember, runs.results.value[id])
    }
}
