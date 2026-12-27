package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.Phone
import app.grocerylist.sync.freshPhone
import app.grocerylist.sync.pendingKeyPair
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Where the app is after a join and after "Delete this copy". */
@RunWith(RobolectricTestRunner::class)
class AppNavEndsTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private var ms = 0L
    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun runs(p: Phone) = JoinRuns(Join(p.store, p.keys, p.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { ms })

    private fun show(p: Phone, joins: JoinRuns) {
        val settings = PhoneSettings(rule.activity).apply { firstStartDone = true; autoUpdateOn = false }
        val moves = MoveTools(MoveOut(p.store, p.keys, p.sync, { world.clock[0] }), MoveIn(p.store, p.keys, p.sync, clock = { world.clock[0] }), p.keys) { block -> runBlocking { block() } }
        rule.setContent { AppTheme { AppNav(Lists(p.store, p.keys), settings, joins, moves, world.tools(p)) } }
        rule.waitForIdle()
    }

    @Test
    fun `an invitation that led into its list is forgotten`() {
        val id = world.c.listId
        val phone = world.c.freshPhone(tmp.newFolder("joiner"), world.relays, 70)
        val joins = runs(phone)
        show(phone, joins)
        val made = world.invite()
        joins.arrive(made.link)
        joins.start(made.link, "Dana")
        rule.waitDb { joins.results.value[id] is JoinState.Waiting }
        val pub = phone.pendingKeyPair(id).publicKey
        runBlocking { world.tools(world.c.creatorPhone).approve.approve(id, made.id, Hex.encode(pub), Derive.checkCode(world.c.listId16, pub), "Dana", world.c.hosts) }
        ms += JoinRuns.MIN_CHECK_MS
        joins.check(id)
        rule.waitDb { joins.incoming.value == null }
    }

    @Test
    fun `Delete this copy goes back to the Lists page`() {
        val p = world.c.phones[1]
        runBlocking { p.store.changeLocal(world.c.listId) { it.copy(notInList = true) } }
        val name = runBlocking { p.store.read(world.c.listId)!!.name.value }
        show(p, runs(p))
        rule.awaitNode(hasText(name) and hasClickAction()).performClick()
        rule.awaitNode(hasText(s(R.string.list_not_in_list))).performClick()
        rule.awaitNode(hasText(s(R.string.share_delete_copy)) and hasClickAction()).performScrollTo().performClick()
        rule.awaitNode(hasText(s(R.string.share_delete_copy_confirm)) and hasClickAction()).performClick()
        rule.waitDb { runBlocking { p.store.local(world.c.listId) } == null }
        rule.waitForIdle()
        rule.awaitNode(hasText(s(R.string.lists_new)) and hasClickAction()).assertExists()
    }
}
