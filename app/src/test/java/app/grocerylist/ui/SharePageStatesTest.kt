package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.grocerylist.R
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The four full states: 8 members, list too large, clock wrong, removed from the list. */
@RunWith(RobolectricTestRunner::class)
class SharePageStatesTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)
    private fun f(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private val listId get() = world.c.listId
    private val creator get() = world.c.creatorPhone

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun show(): ShareTools {
        val tools = world.tools(creator)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        return tools
    }

    private fun local(change: (app.grocerylist.data.LocalList) -> app.grocerylist.data.LocalList) =
        runBlocking { creator.store.changeLocal(listId, change) }

    @Test
    fun `a full list of 8 members says so, refuses a ninth with its own text and adds nobody`() {
        val made = world.invite()
        val tools = world.tools(creator)
        for (n in 1..5) {
            val j = world.joiner(made.link, "Guest$n")
            val r = runBlocking { tools.approve.approve(listId, made.id, j.hex, j.code, "Guest$n", world.c.hosts) }
            assertTrue("approval $n", r is app.grocerylist.sync.Approve.Made.Ok)
        }
        val ninth = world.joiner(made.link, "Zoe")
        show()
        rule.waitDb { rule.count(rule.activity.resources.getQuantityString(R.plurals.share_members_count, 8, 8, 8)) > 0 }
        rule.shown(f(R.string.share_full, 8))
        rule.shown(s(R.string.share_requests_full))
        rule.waitDb { rule.count("Zoe") > 0 }
        rule.field(s(R.string.share_code_label)).performTextInput(ninth.code)
        rule.awaitNode(hasContentDescription(f(R.string.share_approve_for, "Zoe"))).performScrollTo().performClick()
        rule.onAllNodes(hasText(s(R.string.share_approve)) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitDb { rule.count(s(R.string.share_r_full)) > 0 }
        assertEquals(7, runBlocking { creator.store.read(listId)!!.adds.size })
    }

    @Test
    fun `a list near its size limit warns, then asks to delete, then says it cannot upload`() {
        show()
        local { it.copy(lastSize = 40_000) }
        rule.waitDb { rule.count(f(R.string.share_size_warn, 66)) > 0 }
        local { it.copy(lastSize = 50_000) }
        rule.waitDb { rule.count(f(R.string.share_size_refuse, 83)) > 0 }
        local { it.copy(lastSize = 61_000) }
        rule.waitDb { rule.count(s(R.string.share_size_over)) > 0 }
        local { it.copy(lastSize = 1_000) }
        rule.waitDb { rule.count(s(R.string.share_size_over)) == 0 }
    }

    @Test
    fun `a relay that refuses with words about the date makes the clock notice, other refusals do not`() {
        show()
        val url = app.grocerylist.relay.RelayAddress.url(world.c.hosts[0])!!
        local { it.copy(relayReport = JSONObject(mapOf(url to "REFUSED blocked: test")).toString()) }
        rule.waitForIdle()
        assertEquals(0, rule.count(s(R.string.share_clock)))
        local { it.copy(relayReport = JSONObject(mapOf(url to "REFUSED invalid: created_at too far in the future")).toString()) }
        rule.waitDb { rule.count(s(R.string.share_clock)) > 0 }
    }

    @Test
    fun `the clock guess reads only the words of a refusal`() {
        assertTrue(clockLooksWrong(listOf("invalid: event creation date is too far off")))
        assertTrue(clockLooksWrong(listOf("blocked: x", "invalid: created_at too far in the future")))
        assertFalse(clockLooksWrong(listOf("blocked: test", "rate-limited: slow down")))
        assertFalse(clockLooksWrong(emptyList()))
    }

    @Test
    fun `a phone that is not in the new member list says so, shows no invitation or members, and can delete the copy`() {
        local { it.copy(notInList = true) }
        show()
        rule.shown(s(R.string.share_not_in_list))
        rule.shown(s(R.string.share_delete_copy))
        assertEquals(0, rule.count(s(R.string.share_invitation_title)))
        assertEquals(0, rule.count(s(R.string.share_members_title)))
        assertEquals(0, rule.count(s(R.string.share_new_invitation)))
    }
}
