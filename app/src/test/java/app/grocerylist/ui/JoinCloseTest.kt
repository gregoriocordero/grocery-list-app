package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.grocerylist.R
import app.grocerylist.crypto.SecretKey
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.Received
import app.grocerylist.sync.Join
import app.grocerylist.sync.Phone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A message of the Join page that ends the join (moving list, expired link) is closed by deleting the pending join; a Welcome that came in time still opens the list. */
@RunWith(RobolectricTestRunner::class)
class JoinCloseTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private var ms = 1_000_000L
    private val opened = mutableListOf<String>()

    @Before
    fun setUp() { world = ShareWorld(tmp.root) }

    private fun s(id: Int) = rule.activity.getString(id)
    private fun pending(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.joins

    private fun runsOf(p: Phone): JoinRuns = JoinRuns(
        Join(p.store, p.keys, p.sync, { world.clock[0] }),
        world.scope, { world.c.hosts }, { world.clock[0] }, { ms },
    )

    private fun show(runs: JoinRuns) {
        rule.setContent { AppTheme { JoinPage(world.c.listId, runs, onBack = {}, onOpenList = { opened += it }) } }
    }

    private fun shown(t: String) = try { rule.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() } catch (e: IllegalArgumentException) { false }
    private fun waitShown(t: String) { rule.waitUntil(UI_WAIT_MS) { shown(t) } }

    private fun pendingJoiner(): Phone {
        val made = world.invite()
        return world.joiner(made.link, "Dana").phone
    }

    @Test
    fun anExpiredJoinIsDeletedWhenTheMessageIsClosed() {
        val j = pendingJoiner()
        assertTrue(pending(j).containsKey(world.c.listId))
        world.clock[0] += 25 * 3600
        show(runsOf(j))
        waitShown(s(R.string.join_expired))
        rule.onNodeWithText(s(R.string.join_close)).performClick()
        rule.waitUntil(UI_WAIT_MS) { pending(j).isEmpty() }
        assertTrue(pending(j).isEmpty())
        assertTrue(opened.isEmpty())
    }

    @Test
    fun aJoinOfAListThatIsMovingIsDeletedWhenTheMessageIsClosed() {
        val j = pendingJoiner()
        val entry = Move.Entry(world.c.listId16, SecretKey.fromBytes(world.c.secretOf(5))!!, ByteArray(32), 0, ByteArray(32), ByteArray(16))
        j.keys.update { d -> d.copy(move = MoveSlot.Ack(ByteArray(8), lists = mapOf(world.c.listId to Received(entry, false)))) }
        show(runsOf(j))
        waitShown(s(R.string.join_list_moving))
        rule.onNodeWithText(s(R.string.join_close)).performClick()
        rule.waitUntil(UI_WAIT_MS) { pending(j).isEmpty() }
        assertTrue(pending(j).isEmpty())
    }

    @Test
    fun aWelcomeThatCameInTimeStillOpensTheListAfterTheLinkExpired() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        val creator = world.c.creatorPhone
        val tools = world.tools(creator)
        runBlocking { tools.approve.approve(world.c.listId, made.id, dana.hex, dana.code, "Dana", world.c.hosts) }
        runBlocking { creator.sync.round(world.c.listId, world.c.hosts) }
        world.clock[0] += 25 * 3600
        show(runsOf(dana.phone))
        rule.waitUntil(UI_WAIT_MS) { opened.isNotEmpty() }
        assertEquals(listOf(world.c.listId), opened)
        assertNotNull(runBlocking { dana.phone.store.read(world.c.listId) })
        assertFalse(pending(dana.phone).containsKey(world.c.listId))
        assertFalse(shown(s(R.string.join_expired)))
    }
}
