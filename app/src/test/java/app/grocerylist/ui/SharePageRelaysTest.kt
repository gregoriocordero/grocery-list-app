package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.relay.RelayAddress
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The relay line, Relays of this list, Stop using on this phone, Use again. */
@RunWith(RobolectricTestRunner::class)
class SharePageRelaysTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)
    private fun f(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private val listId get() = world.c.listId
    private val creator get() = world.c.creatorPhone
    private val hosts get() = world.c.hosts.sorted()

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun show() {
        val tools = world.tools(creator)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
    }

    private fun report(vararg lines: Pair<String, String>) = runBlocking {
        creator.store.changeLocal(listId) { it.copy(relayReport = JSONObject(lines.toMap()).toString()) }
    }

    private fun open() {
        rule.waitDb { rule.count(s(R.string.share_relays_open)) > 0 }
        rule.button(s(R.string.share_relays_open)).performScrollTo().performClick()
        rule.waitForIdle()
    }
    private fun dialogButton(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }

    @Test
    fun `under two relays the line is amber and says so`() {
        runBlocking { creator.store.changeLocal(listId) { it.copy(acceptedRelays = 1) } }
        show()
        rule.shown(f(R.string.share_relay_line, 1, 3))
        rule.shown(s(R.string.share_relay_amber))
    }

    @Test
    fun `with two or more relays there is no warning`() {
        runBlocking { creator.store.changeLocal(listId) { it.copy(acceptedRelays = 3) } }
        show()
        rule.shown(f(R.string.share_relay_line, 3, 3))
        assertEquals(0, rule.count(s(R.string.share_relay_amber)))
    }

    @Test
    fun `Relays of this list shows each relay with what it did`() {
        report(
            RelayAddress.url(hosts[0])!! to "ACCEPTED ok",
            RelayAddress.url(hosts[1])!! to "REFUSED blocked: no\nsecond line " + "x".repeat(200),
        )
        show()
        open()
        rule.shown(hosts[0])
        rule.shown(s(R.string.share_p_accepted), substring = true)
        rule.waitDb { rule.count(s(R.string.share_p_refused), substring = true) > 0 }
        rule.shown(s(R.string.share_p_untried), substring = true)
        val refused = rule.onAllNodes(hasText(s(R.string.share_p_refused), substring = true)).fetchSemanticsNodes().single()
        val text = refused.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)!!.joinToString("") { it.text }
        assertTrue("one line, cut", !text.contains('\n') && text.length < 140)
    }

    @Test
    fun `Stop using warns, stops the relay on this phone only, and Use again brings it back`() {
        show()
        open()
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(f(R.string.share_stop_for, hosts.last()))).performScrollTo().performClick()
        rule.awaitNode(hasText(s(R.string.share_stop_text))).assertExists()
        dialogButton(s(R.string.share_stop_using)).performClick()
        rule.waitDb { runBlocking { JSONArray(creator.store.local(listId)!!.stoppedRelays).length() } == 1 }
        assertEquals(hosts.toSet(), runBlocking { creator.store.read(listId)!!.relays }.sorted().toSet())
        rule.shown(s(R.string.share_p_stopped), substring = true)
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(f(R.string.share_use_again_for, hosts.last()))).performScrollTo().performClick()
        rule.waitDb { runBlocking { JSONArray(creator.store.local(listId)!!.stoppedRelays).length() } == 0 }
    }

    @Test
    fun `the last relay of the list cannot be stopped and the page says so`() {
        runBlocking {
            world.tools(creator).relays.stopUsing(listId, hosts[0])
            world.tools(creator).relays.stopUsing(listId, hosts[1])
        }
        show()
        open()
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(f(R.string.share_stop_for, hosts.last()))).performScrollTo().performClick()
        dialogButton(s(R.string.share_stop_using)).performClick()
        rule.waitDb { rule.count(s(R.string.share_y_last)) > 0 }
    }
}
