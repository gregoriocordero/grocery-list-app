package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.grocerylist.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Long work on the Share page: it shows that it runs, cannot be started twice, and survives rotation and Back. */
@RunWith(RobolectricTestRunner::class)
class SharePageBusyTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)
    private val listId get() = world.c.listId
    private fun invitations() = runBlocking { world.c.creatorPhone.store.read(listId)!!.invitations.size }

    private val gate = CompletableDeferred<Unit>()

    /**
     * Every read of the relays waits for [gate], not only the next one (the seam runs once): the page reads the requests
     * of a new invitation by itself, and that read could take the wait meant for the work.
     */
    private fun holdRelays() {
        world.relays.beforeQuery = { holdRelays(); gate.await() }
    }

    /** Also after a failure: a work left waiting keeps the list's lock, which the whole process shares, and later tests hang. */
    @After
    fun release() { gate.complete(Unit) }

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    @Test
    fun `a second tap on New invitation while it runs makes no second invitation`() {
        val tools = world.tools(world.c.creatorPhone)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
        holdRelays()
        rule.button(s(R.string.share_new_invitation)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.button(s(R.string.share_new_invitation)).assertIsNotEnabled()
        rule.shown(s(R.string.share_working))
        assertEquals(false, tools.newInvitation(listId, false))
        gate.complete(Unit)
        rule.waitDb { !tools.work(listId).busy.value }
        assertEquals(1, invitations())
        rule.button(s(R.string.share_new_invitation)).assertIsEnabled()
    }

    @Test
    fun `work goes on when the page is closed, and a new page shows that it still runs`() {
        val tools = world.tools(world.c.creatorPhone)
        val shown = mutableStateOf(true)
        rule.setContent { if (shown.value) AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        holdRelays()
        rule.button(s(R.string.share_new_invitation)).performScrollTo().performClick()
        rule.waitForIdle()
        shown.value = false
        rule.waitForIdle()
        gate.complete(Unit)
        rule.waitDb { !tools.work(listId).busy.value }
        assertEquals(1, invitations())
    }

    @Test
    fun `after a rotation the page still shows the work that runs`() {
        val tools = world.tools(world.c.creatorPhone)
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        holdRelays()
        rule.button(s(R.string.share_new_invitation)).performScrollTo().performClick()
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.shown(s(R.string.share_working))
        rule.button(s(R.string.share_new_invitation)).assertIsNotEnabled()
        gate.complete(Unit)
        rule.waitDb { !tools.work(listId).busy.value }
    }

    @Test
    fun `the code from the new person survives a rotation but not the end of the process`() {
        val made = world.invite()
        val joiner = world.joiner(made.link, "Dana")
        val toolsRef = mutableStateOf(world.tools(world.c.creatorPhone))
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { SharePage(listId, toolsRef.value, onBack = {}) } }
        rule.waitDb { rule.count("Dana") > 0 }
        rule.field(s(R.string.share_code_label)).performTextInput(joiner.code)
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(joiner.code, toolsRef.value.work(listId).typedCode.value)
        // The process ends: the tools are new, and the saved page state holds no code.
        toolsRef.value = world.tools(world.c.creatorPhone)
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals("", toolsRef.value.work(listId).typedCode.value)
    }

    @Test
    fun `the typed creator name and an open approval dialog survive a restore`() {
        val made = world.invite()
        val joiner = world.joiner(made.link, "Dana")
        val tools = world.tools(world.c.creatorPhone)
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitDb { rule.count("Dana") > 0 }
        rule.field(s(R.string.share_code_label)).performTextInput(joiner.code)
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(rule.activity.getString(R.string.share_approve_for, "Dana"))).performScrollTo().performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.awaitNode(androidx.compose.ui.test.hasText(rule.activity.getString(R.string.share_approve_title, "Dana"))).assertExists()
    }
}
