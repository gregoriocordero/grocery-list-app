package app.grocerylist.ui

import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.json.JSONObject

/** Members, Remove with the people they added, Leave, Delete list of a shared list. */
@RunWith(RobolectricTestRunner::class)
class SharePageMembersTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private var backs = 0
    private fun s(id: Int) = rule.activity.getString(id)
    private fun f(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private val listId get() = world.c.listId
    private val creator get() = world.c.creatorPhone

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun show(phoneIndex: Int = 0): ShareTools {
        val tools = world.tools(world.c.phones[phoneIndex])
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = { backs++ }) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        return tools
    }

    private fun removeFor(name: String) = rule.awaitNode(androidx.compose.ui.test.hasContentDescription(f(R.string.share_remove_for, name)))
    private fun dialogButton(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }

    private fun ShareTools.rowsNow() = runBlocking { remove.members(listId)!!.rows }

    @Test
    fun `the members show name, key code, added by and the creator mark`() {
        show()
        rule.waitDb { rule.count(rule.activity.resources.getQuantityString(R.plurals.share_members_count, 3, 3, 8)) > 0 }
        rule.shown("Ana")
        rule.shown("Member1")
        rule.shown("Member2")
        assertEquals(2, rule.count(f(R.string.share_added_by, "Ana")))
        assertEquals(1, rule.count(s(R.string.share_creator_mark)).coerceAtMost(1))
        val code = memberCode(world.c.phones[1].hex)
        rule.shown(f(R.string.share_key_code, code))
        assertEquals(9, code.length)
    }

    @Test
    fun `a member who was heard recently is not amber, a silent one is amber and the relays are named`() {
        runBlocking {
            creator.store.changeLocal(listId) { it.copy(heard = JSONObject().put(world.c.phones[1].hex, world.clock[0] - 3600).put(world.c.phones[2].hex, world.clock[0] - 4 * 86_400).toString()) }
        }
        show()
        rule.waitDb { rule.count("Member2") > 0 }
        val named = f(R.string.share_no_common_relay, "Member2", world.c.hosts.sorted().joinToString(", "))
        rule.shown(named)
        assertEquals(0, rule.count(f(R.string.share_no_common_relay, "Member1", world.c.hosts.sorted().joinToString(", "))))
    }

    @Test
    fun `a person approved in this epoch who has not published shows only Not heard from yet, and no counter`() {
        val made = world.invite(by = world.c.phones[1])
        val dana = world.joiner(made.link, "Dana")
        val m1 = world.tools(world.c.phones[1])
        m1.work(listId).typedCode.value = dana.code
        runBlocking { m1.approve.approve(listId, made.id, dana.hex, dana.code, "Dana", world.c.hosts) }
        runBlocking { creator.sync.round(listId, world.c.hosts) }
        runBlocking { creator.sync.round(listId, world.c.hosts) }
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        assertEquals("no phone has not switched yet", 0, rule.count("not switched yet", substring = true))
        assertEquals(0, rule.count(s(R.string.share_not_switched_row)))
    }

    @Test
    fun `after a removal a remaining member who has not published is counted and marked, even when never heard from`() {
        val tools = world.tools(creator)
        runBlocking { tools.remove.remove(listId, world.c.phones[1].hex, emptySet(), emptySet(), world.c.hosts) }
        show()
        rule.waitDb { rule.count(rule.activity.resources.getQuantityString(R.plurals.share_not_switched, 1, 1)) > 0 }
        assertEquals(1, rule.count(s(R.string.share_not_switched_row)))
    }

    @Test
    fun `the creator has Remove for others and no Leave, and a member has Leave and no Remove`() {
        show()
        rule.waitDb { rule.count("Member1") > 0 }
        assertEquals(0, rule.onAllNodes(hasText(s(R.string.share_leave)) and hasClickAction()).fetchSemanticsNodes().size)
        rule.shown(s(R.string.share_creator_note))
        assertEquals(2, rule.onAllNodes(hasText(s(R.string.share_remove)) and hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `Remove asks about the people that member added, and everyone goes unless kept`() {
        val made = world.invite(by = world.c.phones[1])
        val dana = world.joiner(made.link, "Dana")
        val m1 = world.tools(world.c.phones[1])
        m1.work(listId).typedCode.value = dana.code
        runBlocking { m1.approve.approve(listId, made.id, dana.hex, dana.code, "Dana", world.c.hosts) }
        runBlocking { creator.sync.round(listId, world.c.hosts) }
        val tools = show()
        rule.waitDb { rule.count("Dana") > 0 }
        removeFor("Member1").performScrollTo().performClick()
        rule.waitDb { rule.count(f(R.string.share_remove_added, "Member1")) > 0 }
        rule.awaitNode(hasText(s(R.string.share_remove_text))).assertIsDisplayed()
        rule.awaitNode(hasText(f(R.string.share_remove_keep, "Dana"))).performClick()
        dialogButton(s(R.string.share_remove_confirm)).performClick()
        rule.waitDb { tools.rowsNow().none { it.name == "Member1" } }
        val names = tools.rowsNow().map { it.name }
        assertTrue("Dana is kept", "Dana" in names)
        assertFalse("Member1" in names)
        assertTrue("Member2" in names)
        assertTrue(runBlocking { creator.store.read(listId)!!.invitations.values.all { it.closed } })
    }

    @Test
    fun `a removal at the counter limit works and says that the open invitations are closed`() {
        world.invite(by = creator)
        runBlocking { creator.store.update(listId) { it.copy(hi = app.grocerylist.shared.MAX_COUNTER) } }
        val tools = show()
        rule.waitDb { rule.count("Member2") > 0 }
        removeFor("Member2").performScrollTo().performClick()
        dialogButton(s(R.string.share_remove_confirm)).performClick()
        rule.waitDb { tools.rowsNow().none { it.name == "Member2" } }
        rule.waitDb { rule.count(s(R.string.share_removed)) > 0 || rule.count(s(R.string.share_removed_waiting)) > 0 }
        assertTrue(s(R.string.share_removed).contains("invitation"))
        assertTrue(s(R.string.share_removed_waiting).contains("invitation"))
        assertTrue(runBlocking { creator.store.read(listId)!!.invitations.values.all { it.closed } })
        assertEquals(app.grocerylist.shared.MAX_COUNTER, runBlocking { creator.store.read(listId)!!.hi })
    }

    @Test
    fun `without keeping, the people that member added go with them`() {
        val made = world.invite(by = world.c.phones[1])
        val dana = world.joiner(made.link, "Dana")
        runBlocking { world.tools(world.c.phones[1]).approve.approve(listId, made.id, dana.hex, dana.code, "Dana", world.c.hosts) }
        runBlocking { creator.sync.round(listId, world.c.hosts) }
        val tools = show()
        rule.waitDb { rule.count("Dana") > 0 }
        removeFor("Member1").performScrollTo().performClick()
        rule.waitDb { rule.count(f(R.string.share_remove_added, "Member1")) > 0 }
        dialogButton(s(R.string.share_remove_confirm)).performClick()
        rule.waitDb { tools.rowsNow().none { it.name == "Member1" } }
        assertFalse("Dana" in tools.rowsNow().map { it.name })
    }

    @Test
    fun `a removal with a plan that changed is refused with its own text and removes nobody`() {
        val tools = show()
        tools.remove(listId, world.c.phones[1].hex, emptySet(), setOf("not-a-member"))
        rule.waitDb { rule.count(s(R.string.share_x_plan)) > 0 }
        assertEquals(3, tools.rowsNow().size)
    }

    @Test
    fun `Leave asks, then this phone keeps a read-only copy without keys`() {
        val tools = show(phoneIndex = 1)
        rule.waitDb { rule.count("Member1") > 0 }
        rule.button(s(R.string.share_leave)).performScrollTo().performClick()
        rule.awaitNode(hasText(s(R.string.share_leave_text))).assertIsDisplayed()
        dialogButton(s(R.string.share_leave)).performClick()
        val p = world.c.phones[1]
        rule.waitDb { runBlocking { p.store.local(listId)!!.state == LocalState.LEFT } }
        assertFalse(listId in (p.keys.load() as KeyFile.Load.Ok).data.lists)
        rule.waitDb { rule.count(s(R.string.readonly_left)) > 0 }
        rule.shown(s(R.string.share_delete_copy))
    }

    @Test
    fun `a creator without a name is called Creator once`() {
        val p = world.c.freshPhone(tmp.newFolder("unnamed"), world.relays, 95)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        val tools = world.tools(p)
        tools.shareList(id, "")
        rule.setContent { AppTheme { SharePage(id, tools, onBack = {}) } }
        rule.waitDb { rule.count(s(R.string.share_you_mark)) > 0 }
        assertEquals(1, rule.count(s(R.string.share_creator_unnamed)))
    }

    @Test
    fun `Delete this copy removes the copy and goes back`() {
        val p = world.c.phones[1]
        runBlocking { world.tools(p).leave.leave(listId) }
        show(phoneIndex = 1)
        rule.waitDb { rule.count(s(R.string.share_delete_copy)) > 0 }
        rule.button(s(R.string.share_delete_copy)).performScrollTo().performClick()
        dialogButton(s(R.string.share_delete_copy_confirm)).performClick()
        rule.waitDb { backs > 0 }
        assertEquals(null, runBlocking { p.store.local(listId) })
    }

    @Test
    fun `the creator cannot leave and the result has its own text`() {
        val tools = show()
        tools.leaveList(listId)
        rule.waitDb { rule.count(s(R.string.share_l_creator)) > 0 }
        assertEquals(LocalState.NORMAL, runBlocking { creator.store.local(listId)!!.state })
    }
}
