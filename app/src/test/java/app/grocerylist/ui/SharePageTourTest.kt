package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tour of the Share page: every stop points to a part that is on the screen, in both languages. */
@RunWith(RobolectricTestRunner::class)
class SharePageTourTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    /** Walks the tour from the help button to Done and returns the titles it showed, in order. */
    private fun walk(titles: List<Int>): List<String> {
        rule.awaitShareLoaded(s(R.string.share_loading))
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.help_open))).performScrollTo().performClick()
        // The counter counts the parts on screen, and the requests and members arrive after the page: wait for every part.
        rule.awaitNode(hasText(rule.activity.getString(R.string.tour_step, 1, titles.size)) and hasAnyAncestor(hasTestTag("tour-card")))
        rule.waitForIdle()
        val seen = ArrayList<String>()
        for ((i, res) in titles.withIndex()) {
            val title = s(res)
            val inCard = hasText(title) and hasAnyAncestor(hasTestTag("tour-card"))
            rule.awaitNode(inCard).assertExists("step ${i + 1} should show '$title'")
            rule.awaitNode(hasText(rule.activity.getString(R.string.tour_step, i + 1, titles.size)) and hasAnyAncestor(hasTestTag("tour-card"))).assertExists()
            seen += title
            val last = i == titles.lastIndex
            rule.awaitNode(hasText(s(if (last) R.string.tour_done else R.string.tour_next)) and hasAnyAncestor(hasTestTag("tour-card"))).performClick()
            rule.waitForIdle()
        }
        return seen
    }

    private val fullCreator = listOf(
        R.string.tour_share_help_title, R.string.tour_share_qr_title, R.string.tour_share_send_title, R.string.tour_share_expiry_title,
        R.string.tour_share_single_title, R.string.tour_share_new_title, R.string.tour_share_listcode_title, R.string.tour_share_code_title,
        R.string.tour_share_scan_title, R.string.tour_share_why_title, R.string.tour_share_approve_title, R.string.tour_share_hide_title,
        R.string.tour_share_hidden_title, R.string.tour_share_flood_title, R.string.tour_share_close_title, R.string.tour_share_members_title,
        R.string.tour_share_memberrow_title, R.string.tour_share_notswitched_title, R.string.tour_share_remove_title,
        R.string.tour_share_relayline_title, R.string.tour_share_relays_title, R.string.tour_share_stop_title,
    )

    @Test
    fun `the creator's tour reaches every part of the page`() {
        world.fullCreatorPage(rule) { rule.activity }
        walk(fullCreator)
    }

    @Test
    @Config(qualifiers = "it")
    fun `the same tour in Italian`() {
        world.fullCreatorPage(rule) { rule.activity }
        walk(fullCreator)
    }

    @Test
    fun `the tour of the first share has the name, the lost phone sentence and Share`() {
        val p = world.c.freshPhone(tmp.root, world.relays, 93)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        val tools = world.tools(p)
        rule.setContent { AppTheme { SharePage(id, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        walk(listOf(R.string.tour_share_help_title, R.string.tour_share_creator_title, R.string.tour_share_lost_title, R.string.tour_share_start_title))
    }

    @Test
    fun `a member's tour has Leave and no Remove or Close`() {
        val tools = world.tools(world.c.phones[1])
        world.invite()
        runBlocking { world.c.phones[1].sync.round(world.c.listId, world.c.hosts) }
        rule.setContent { AppTheme { SharePage(world.c.listId, tools, onBack = {}) } }
        rule.waitDb { rule.count(s(R.string.share_only_creator_closes)) > 0 }
        val titles = walk(
            listOf(
                R.string.tour_share_help_title, R.string.tour_share_qr_title, R.string.tour_share_send_title, R.string.tour_share_expiry_title,
                R.string.tour_share_single_title, R.string.tour_share_new_title, R.string.tour_share_listcode_title, R.string.tour_share_code_title,
                R.string.tour_share_scan_title, R.string.tour_share_why_title, R.string.tour_share_close_title, R.string.tour_share_members_title,
                R.string.tour_share_memberrow_title, R.string.tour_share_leave_title, R.string.tour_share_relayline_title, R.string.tour_share_relays_title,
            ),
        )
        assertEquals(16, titles.size)
    }

    @Test
    fun `without an open invitation no stop speaks of a date that is not there`() {
        val tools = world.tools(world.c.creatorPhone)
        rule.setContent { AppTheme { SharePage(world.c.listId, tools, onBack = {}) } }
        rule.waitDb { rule.count(s(R.string.share_no_invitation)) > 0 && rule.count(s(R.string.share_members_title)) > 0 }
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.help_open))).performScrollTo().performClick()
        rule.awaitNode(hasText(s(R.string.tour_next)) and hasAnyAncestor(hasTestTag("tour-card"))).performClick()
        rule.waitForIdle()
        assertEquals(0, rule.count(s(R.string.tour_share_expiry_title)))
        rule.onNode(hasText(s(R.string.tour_share_single_title)) and hasAnyAncestor(hasTestTag("tour-card"))).assertExists()
    }

    @Test
    fun `a read-only copy has the Delete this copy stop`() {
        runBlocking { world.tools(world.c.phones[1]).leave.leave(world.c.listId) }
        val tools = world.tools(world.c.phones[1])
        rule.setContent { AppTheme { SharePage(world.c.listId, tools, onBack = {}) } }
        rule.waitDb { rule.count(s(R.string.share_delete_copy)) > 0 }
        walk(listOf(R.string.tour_share_help_title, R.string.tour_share_deletecopy_title))
    }
}
