package app.grocerylist.ui

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.messages.InviteLink
import app.grocerylist.sync.Invitations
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
import org.robolectric.Shadows.shadowOf

/** The invitation (QR code, link, expiry, New invitation, Close invitation). */
@RunWith(RobolectricTestRunner::class)
class SharePageInvitationTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun show(phoneIndex: Int = 0): ShareTools {
        val tools = world.tools(world.c.phones[phoneIndex])
        rule.setContent { AppTheme { SharePage(world.c.listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        return tools
    }

    private fun qrCount() = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(s(R.string.share_qr_description))).fetchSemanticsNodes().size

    @Test
    fun `without an invitation the page says so and offers New invitation, no QR code`() {
        show()
        rule.shown(s(R.string.share_no_invitation))
        rule.button(s(R.string.share_new_invitation)).assertIsEnabled()
        assertEquals(0, qrCount())
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText(s(R.string.share_close)) and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `New invitation makes the QR code, the list code and the expiry`() {
        show()
        rule.button(s(R.string.share_new_invitation)).performScrollTo().performClick()
        rule.waitDb { qrCount() > 0 }
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.share_qr_description))).assertExists()
        rule.shown(rule.activity.getString(R.string.share_list_code, world.listCode()))
        val inv = runBlocking { world.c.creatorPhone.store.read(world.c.listId)!!.invitations.values.single() }
        assertFalse(inv.single)
        assertEquals(world.clock[0], inv.created)
    }

    @Test
    fun `the switch For one person only makes a one-person invitation`() {
        show()
        rule.awaitNode(androidx.compose.ui.test.hasText(s(R.string.share_single))).performScrollTo().performClick()
        rule.button(s(R.string.share_new_invitation)).performScrollTo().performClick()
        rule.waitDb { qrCount() > 0 }
        assertTrue(runBlocking { world.c.creatorPhone.store.read(world.c.listId)!!.invitations.values.single().single })
        rule.shown(s(R.string.share_single_note))
    }

    @Test
    fun `the link of the QR code is the link that Invitations made`() {
        val made = world.invite()
        val tools = show()
        rule.waitDb { qrCount() > 0 }
        val inv = runBlocking { world.c.creatorPhone.store.read(world.c.listId)!!.invitations.getValue(made.id) }
        assertEquals(made.link, runBlocking { tools.linkOf(world.c.listId, inv) })
        assertNotNull(InviteLink.parse(made.link, world.clock[0]))
    }

    @Test
    fun `Send link opens the share sheet with text only`() {
        val made = world.invite()
        show()
        rule.waitDb { qrCount() > 0 }
        rule.button(s(R.string.share_send_link)).performScrollTo().performClick()
        val chooser = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("text/plain", send.type)
        assertEquals(rule.activity.getString(R.string.share_send_text, made.link), send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(null, send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
    }

    @Test
    fun `the creator can close the invitation and the QR code goes`() {
        world.invite()
        val tools = show()
        rule.waitDb { qrCount() > 0 }
        rule.button(s(R.string.share_close)).performScrollTo().performClick()
        rule.onAllNodes(androidx.compose.ui.test.hasText(s(R.string.share_close_title))).fetchSemanticsNodes().also { assertEquals(1, it.size) }
        rule.onAllNodes(androidx.compose.ui.test.hasText(s(R.string.share_close)) and androidx.compose.ui.test.hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        rule.waitDb { qrCount() == 0 }
        // The QR code goes before the work ends, and the closing notice then scrolls the page to itself.
        rule.waitDb { !tools.work(world.c.listId).busy.value }
        assertTrue(runBlocking { world.c.creatorPhone.store.read(world.c.listId)!!.invitations.values.single().closed })
        rule.shown(s(R.string.share_no_invitation))
    }

    @Test
    fun `a member who is not the creator sees that only the creator closes, and no Close button`() {
        world.invite()
        runBlocking { world.c.phones[1].sync.round(world.c.listId, world.c.hosts) }
        show(phoneIndex = 1)
        rule.waitDb { qrCount() > 0 }
        rule.shown(s(R.string.share_only_creator_closes))
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText(s(R.string.share_close)) and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().size)
    }

    @Test
    fun `an expired invitation shows no QR code`() {
        world.invite()
        show()
        rule.waitDb { qrCount() > 0 }
        world.clock[0] += Invitations.EXPIRY_S + 1
        rule.mainClock.advanceTimeBy(40_000)
        rule.waitForIdle()
        assertEquals(0, qrCount())
        rule.shown(s(R.string.share_no_invitation))
    }

    @Test
    fun `a one-person invitation that was approved shows no old QR code`() {
        val made = world.invite(single = true)
        val tools = show()
        rule.waitDb { qrCount() > 0 }
        val j = world.joiner(made.link, "Dana")
        tools.work(world.c.listId).typedCode.value = j.code
        tools.approve(world.c.listId, made.id, j.hex, "Dana")
        rule.waitDb { qrCount() == 0 }
        rule.shown(s(R.string.share_no_invitation))
    }

    @Test
    fun `after a removal no old QR code stays`() {
        world.invite()
        val tools = show()
        rule.waitDb { qrCount() > 0 }
        val member = world.c.phones[1].hex
        tools.remove(world.c.listId, member, emptySet(), emptySet())
        rule.waitDb { qrCount() == 0 }
        rule.shown(s(R.string.share_no_invitation))
    }
}
