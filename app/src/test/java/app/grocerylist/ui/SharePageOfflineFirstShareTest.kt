package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import app.grocerylist.R
import app.grocerylist.sync.Join
import app.grocerylist.sync.Leave
import app.grocerylist.sync.DeleteResult
import app.grocerylist.sync.Requests
import app.grocerylist.sync.Sync
import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A first share whose upload fails keeps the list shared on this phone and tries again. The page
 * says so, the invitation made meanwhile works once a relay has the list, and Delete list stops the sharing.
 */
@RunWith(RobolectricTestRunner::class)
class SharePageOfflineFirstShareTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private lateinit var listId: String
    private lateinit var phone: app.grocerylist.sync.Phone

    private fun s(id: Int) = rule.activity.getString(id)
    private fun offline() = world.c.urls.forEach { world.relays.relay(it).silent = true }

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        phone = world.c.freshPhone(tmp.root, world.relays, 95)
        listId = phone.createLocalList("Weekend shop", world.c.rnd)
        offline()
        val tools = world.tools(phone)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        rule.waitDb { rule.count(s(R.string.share_start)) > 0 }
        rule.button(s(R.string.share_start)).performClick()
        rule.waitDb { runBlocking { phone.store.read(listId)!!.relays.isNotEmpty() } }
        rule.waitForIdle()
    }

    @Test
    fun `the list stays shared on this phone, and the page says that nobody answered and that the change goes out later`() {
        assertEquals(world.c.hosts.toSet(), runBlocking { phone.store.read(listId)!!.relays })
        rule.waitDb { rule.count(s(R.string.share_o_no_relay)) > 0 }
        rule.shown(s(R.string.share_o_no_relay))
        // The relay line is amber and honest: no relay has the list yet.
        rule.shown(rule.activity.getString(R.string.share_relay_line, 0, 3))
        // The change waits to be sent.
        assertNotNull(runBlocking { phone.store.local(listId)!!.pendingEvent })
    }

    @Test
    fun `the invitation made offline works as soon as a relay has the list`() = runBlocking<Unit> {
        val tools = world.tools(phone)
        val made = tools.invitations.make(listId, false, world.c.hosts)
        val ok = made as app.grocerylist.sync.Invitations.Made.Ok
        // Nobody can answer yet: a person who opens the link now finds nothing, and the creator sees no request.
        world.relays.healthy()
        val round = phone.sync.round(listId, world.c.hosts)
        assertTrue("accepted: $round", round is Sync.Outcome.Done && round.accepted > 0)
        val joiner = world.c.freshPhone(tmp.root, world.relays, 96)
        Join(joiner.store, joiner.keys, joiner.sync, { world.clock[0] }).start(ok.link, "Dana", world.c.hosts)
        val listed = tools.requests.requests(listId, world.c.hosts) as Requests.Listed.Ok
        assertEquals(listOf("Dana"), listed.open.invitations.flatMap { it.requests }.map { it.name })
    }

    @Test
    fun `Delete list stops the sharing before anybody joined`() = runBlocking<Unit> {
        val result = Leave(phone.store, phone.keys).deleteShared(listId)
        assertEquals(DeleteResult.DELETED_CREATOR, result)
        assertNull(phone.store.local(listId))
    }
}
