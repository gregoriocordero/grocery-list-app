package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import app.grocerylist.R
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Join
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Join page when a link is opened: a closed invitation says so at once and offers no request. */
@RunWith(RobolectricTestRunner::class)
class JoinLookPageTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private lateinit var runs: JoinRuns

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        val p = world.c.freshPhone(tmp.newFolder("joiner"), world.relays, 70)
        runs = JoinRuns(Join(p.store, p.keys, p.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { 0L })
    }

    private fun s(id: Int) = rule.activity.getString(id)
    private fun shown(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun show() = rule.setContent { AppTheme { JoinPage(null, runs, onBack = {}, onOpenList = {}) } }

    private fun invite(close: Boolean): String {
        val m = world.invite()
        if (close) runBlocking {
            val c = world.c.creatorPhone
            assertTrue(Invitations(c.store, c.keys, c.sync, { world.clock[0] }, world.c.rnd).close(world.c.listId, m.id, world.c.hosts) is Invitations.Closed.Ok)
        }
        return m.link
    }

    @Test
    fun aClosedInvitationShowsItsTextWithScanAndCancelAndNoForm() {
        runs.arrive(invite(close = true))
        show()
        rule.waitUntil(UI_WAIT_MS) { shown(s(R.string.join_no_longer)) }
        rule.onNodeWithText(s(R.string.join_scan)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.cancel)).assertIsDisplayed()
        assertTrue(!shown(s(R.string.join_request)))
        assertTrue(!shown(s(R.string.join_name)))
    }

    @Test
    fun anOpenInvitationAndAnUnreachableRelayKeepTheFormAndSayNothing() {
        world.relays.relays.values.forEach { it.silent = true }
        runs.arrive(invite(close = false))
        show()
        rule.waitUntil(UI_WAIT_MS) { shown(s(R.string.join_request)) }
        rule.waitForIdle()
        Thread.sleep(JoinRuns.LOOK_DELAY_MS + 300)
        rule.waitForIdle()
        assertTrue(shown(s(R.string.join_request)))
        assertTrue(!shown(s(R.string.join_no_relay)))
        assertTrue(!shown(s(R.string.join_no_longer)))
    }

    @Test
    fun aMemberSeesTheTextAndNoForm() {
        val member = world.c.phones[1]
        runs = JoinRuns(Join(member.store, member.keys, member.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { 0L })
        runs.arrive(invite(close = false))
        show()
        rule.waitUntil(UI_WAIT_MS) { shown(s(R.string.join_already)) }
        assertTrue(!shown(s(R.string.join_request)))
    }
}
