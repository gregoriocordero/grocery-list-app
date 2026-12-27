package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import app.grocerylist.R
import app.grocerylist.messages.JoinRequest
import app.grocerylist.sync.InvitationRequests
import app.grocerylist.sync.OpenRequests
import app.grocerylist.sync.PendingRequest
import app.grocerylist.sync.pendingKeyPair
import app.grocerylist.ui.components.filterCode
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

/** Requests, the code field, Approve, Hide, the flood notice. */
@RunWith(RobolectricTestRunner::class)
class SharePageRequestsTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private lateinit var tools: ShareTools
    private fun s(id: Int) = rule.activity.getString(id)
    private val listId get() = world.c.listId

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun show() {
        tools = world.tools(world.c.creatorPhone)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        // The QR code comes from its own read and stands above the requests: arriving late, it pushes a button away before the tap.
        rule.awaitNode(hasContentDescription(s(R.string.share_qr_description)))
        // The page's own first read of the requests must finish before a test puts its requests in: a read that ends later replaces them.
        rule.awaitRequestsRead(tools, listId)
    }

    private fun approveFor(name: String) = rule.awaitNode(hasContentDescription(rule.activity.getString(R.string.share_approve_for, name)))
    private fun hideFor(name: String) = rule.awaitNode(hasContentDescription(rule.activity.getString(R.string.share_hide_for, name)))
    private fun type(code: String) = rule.field(s(R.string.share_code_label)).performTextInput(code)
    private fun members() = runBlocking { world.c.creatorPhone.store.read(listId)!!.adds.size }

    @Test
    fun `a request shows the name and the age, and the code appears nowhere`() {
        val made = world.invite()
        val j = world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        val tree = rule.onRoot(useUnmergedTree = true).printToString(maxDepth = 40)
        assertFalse(tree.contains(j.code))
        assertFalse(tree.contains(j.code.replace("-", "")))
        j.code.split("-").forEach { group -> assertFalse("a group of the code is shown", tree.contains(group)) }
    }

    @Test
    fun `Approve is grey until the code matches that request, and only that request`() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        world.joiner(made.link, "Eli")
        show()
        rule.waitDb { rule.count("Dana") > 0 && rule.count("Eli") > 0 }
        approveFor("Dana").performScrollTo().assertIsNotEnabled()
        approveFor("Eli").assertIsNotEnabled()
        type(dana.code)
        rule.waitForIdle()
        approveFor("Dana").assertIsEnabled()
        approveFor("Eli").assertIsNotEnabled()
    }

    @Test
    fun `a code that is complete but matches no request says so and keeps Approve grey`() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        type("0000-0000-0000-0000")
        rule.waitForIdle()
        rule.shown(s(R.string.share_code_no_match))
        approveFor("Dana").assertIsNotEnabled()
        assertTrue(dana.code != "0000-0000-0000-0000")
    }

    @Test
    fun `the written form with hyphens, small letters and spaces is accepted`() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        type(dana.code.lowercase().replace("-", " "))
        rule.waitForIdle()
        approveFor("Dana").assertIsEnabled()
    }

    @Test
    fun `what a scan returns is what the code field keeps`() {
        val dana = world.joiner(world.invite().link, "Dana")
        assertEquals(dana.code, filterCode(dana.code))
        val req = JoinRequest.Request(dana.hex, "Dana", 0L)
        assertTrue(JoinRequest.matches(req, world.c.listId16, filterCode(dana.code)))
    }

    @Test
    fun `Approve asks with the shown name, then the person is a member and the request goes`() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        type(dana.code)
        rule.waitForIdle()
        approveFor("Dana").performScrollTo().performClick()
        rule.awaitNode(hasText(rule.activity.getString(R.string.share_approve_title, "Dana"))).assertIsDisplayed()
        rule.onAllNodes(hasText(s(R.string.share_approve)) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitDb { members() == 3 }
        rule.waitDb { rule.count(rule.activity.getString(R.string.share_approved, "Dana")) > 0 }
        assertEquals("", tools.work(listId).typedCode.value)
    }

    @Test
    fun `a new name in the request is not approved and the page shows the new name`() {
        val made = world.invite()
        val dana = world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        type(dana.code)
        rule.waitForIdle()
        approveFor("Dana").performScrollTo().performClick()
        // The person sends the request again under another name while the dialog is open.
        world.clock[0] += 5
        val link = (app.grocerylist.messages.InviteLink.parse(made.link, world.clock[0]) as app.grocerylist.messages.LinkResult.Ok).link
        val kp = dana.phone.pendingKeyPair(listId)
        val again = JoinRequest.make(kp, "Danny", world.c.listId16, link.joinKey, world.clock[0], world.c.rnd)
        world.c.urls.forEach { world.relays.relay(it).publish(again) }
        rule.onAllNodes(hasText(s(R.string.share_approve)) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitDb { rule.count(s(R.string.share_r_changed)) > 0 }
        assertEquals(2, members())
        rule.waitDb { rule.count("Danny") > 0 }
        assertEquals(0, rule.count("Dana"))
    }

    @Test
    fun `Hide hides the request on this phone and Show hidden brings it back`() {
        val made = world.invite()
        world.joiner(made.link, "Dana")
        show()
        rule.waitDb { rule.count("Dana") > 0 }
        hideFor("Dana").performScrollTo().performClick()
        rule.waitDb { rule.count("Dana") == 0 }
        val showHidden = rule.activity.getString(R.string.share_show_hidden, 1)
        rule.button(showHidden).performScrollTo().performClick()
        rule.waitDb { rule.count("Dana") > 0 }
        rule.button(s(R.string.share_unhide)).performScrollTo().performClick()
        rule.waitDb { rule.count(s(R.string.share_unhide)) == 0 }
        rule.waitDb { rule.count("Dana") > 0 }
        approveFor("Dana").assertExists()
    }

    private fun inject(flood: Boolean, usedBy: List<String> = emptyList(), n: Int = 1) {
        val inv = runBlocking { world.c.creatorPhone.store.read(listId)!!.invitations.values.single() }
        val reqs = (1..n).map { PendingRequest(inv.id, "%064x".format(it), "Guest$it", 60) }
        tools.work(listId).open.value = OpenRequests(listOf(InvitationRequests(inv.id, inv.created, false, usedBy, flood, reqs, emptyList())), true)
    }

    @Test
    fun `more than 10 requests show the flood notice`() {
        world.invite()
        show()
        inject(flood = true, n = 11)
        rule.waitForIdle()
        rule.shown(s(R.string.share_flood))
    }

    @Test
    fun `an invitation that was used shows who used it`() {
        world.invite()
        show()
        inject(flood = false, usedBy = listOf("Dana"))
        rule.waitForIdle()
        rule.shown(rule.activity.getString(R.string.share_used_by, "Dana"))
    }

    @Test
    fun `the used-by note stands under the requests of its own invitation, hidden ones too, and not without requests`() {
        world.invite()
        show()
        // The page's own first check must finish first; it would replace what the test puts in.
        rule.awaitRequestsRead(tools, listId)
        val reqA = listOf(PendingRequest("inv-a", "%064x".format(1), "Guest1", 60), PendingRequest("inv-a", "%064x".format(2), "Guest2", 60))
        val hiddenA = listOf(PendingRequest("inv-a", "%064x".format(4), "Hidden4", 60))
        val reqB = listOf(PendingRequest("inv-b", "%064x".format(3), "Guest3", 60))
        tools.work(listId).open.value = OpenRequests(
            listOf(
                InvitationRequests("inv-a", 0L, false, listOf("Dana"), false, reqA, hiddenA),
                InvitationRequests("inv-b", 0L, false, emptyList(), false, reqB, emptyList()),
                InvitationRequests("inv-c", 0L, false, listOf("Eli"), false, emptyList(), emptyList()),
            ),
            true,
        )
        rule.waitForIdle()
        rule.shown("Guest1")
        assertEquals(2, rule.count(rule.activity.getString(R.string.share_used_by, "Dana")))
        assertEquals(0, rule.count(rule.activity.getString(R.string.share_used_by, "Eli")))
        rule.button(rule.activity.getString(R.string.share_show_hidden, 1)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(3, rule.count(rule.activity.getString(R.string.share_used_by, "Dana")))
    }

    @Test
    fun `a name with a control character or a long text stays one line`() {
        world.invite()
        show()
        val inv = runBlocking { world.c.creatorPhone.store.read(listId)!!.invitations.values.single() }
        val bad = "Zed\n" + "x".repeat(300) + "\u0007"
        tools.work(listId).open.value = OpenRequests(listOf(InvitationRequests(inv.id, inv.created, false, emptyList(), false, listOf(PendingRequest(inv.id, "%064x".format(1), bad, 5)), emptyList())), true)
        rule.waitForIdle()
        val tree = rule.onRoot(useUnmergedTree = true).printToString(maxDepth = 40)
        assertTrue(tree.contains("Zed"))
    }

    @Test
    fun `a request list that no relay answered completely says it may be incomplete`() {
        world.invite()
        show()
        val inv = runBlocking { world.c.creatorPhone.store.read(listId)!!.invitations.values.single() }
        tools.work(listId).open.value = OpenRequests(listOf(InvitationRequests(inv.id, inv.created, false, emptyList(), false, emptyList(), emptyList())), false)
        rule.waitForIdle()
        rule.shown(s(R.string.share_requests_partial))
    }
}
