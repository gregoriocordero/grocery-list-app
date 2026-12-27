package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.grocerylist.R
import app.grocerylist.data.CreateResult
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.addRelay
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The long press menu of a shared list: the creator is warned, and Delete goes the shared way. */
@RunWith(RobolectricTestRunner::class)
class ListsRowMenuSharedTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)
    private fun await(text: String) = rule.waitDb { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    @Test
    fun `a list that became shared before Delete was tapped gets the shared question and stays`() {
        val p = world.c.freshPhone(tmp.newFolder("phone"), world.relays, 70)
        val lists = Lists(p.store, p.keys)
        val id = runBlocking { (lists.create("Weekend", emptyList()) as CreateResult.Created).listId }
        val settings = PhoneSettings(rule.activity).apply { firstStartDone = true }
        rule.setContent { AppTheme { ListsPage(lists, settings, onNavigate = {}, shares = world.tools(p)) } }
        await("Weekend")
        rule.onNodeWithText("Weekend").performTouchInput { longClick() }
        await(s(R.string.list_delete))
        rule.onNodeWithText(s(R.string.list_delete)).performClick()
        await(s(R.string.list_delete_text))
        // The button of the unshared question, as it was before the page saw the change.
        val delete = rule.onNodeWithText(s(R.string.list_delete_confirm)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        runBlocking { lists.edit(id) { state, key -> addRelay(state, key, "relay.example.org") } }
        rule.runOnUiThread { delete() }
        await(s(R.string.list_delete_shared_text))
        assertNotNull(runBlocking { p.store.read(id) })
    }

    @Test
    fun `a delete found shared asks about its own list, also after another list was held`() {
        val p = world.c.freshPhone(tmp.newFolder("phone"), world.relays, 70)
        val lists = Lists(p.store, p.keys)
        val (a, b) = runBlocking { listOf("Alpha", "Beta").map { (lists.create(it, emptyList()) as CreateResult.Created).listId } }
        val settings = PhoneSettings(rule.activity).apply { firstStartDone = true }
        rule.setContent { AppTheme { ListsPage(lists, settings, onNavigate = {}, shares = world.tools(p)) } }
        await("Alpha")
        rule.onNodeWithText("Alpha").performTouchInput { longClick() }
        await(s(R.string.list_delete))
        rule.onNodeWithText(s(R.string.list_delete)).performClick()
        await(s(R.string.list_delete_text))
        val delete = rule.onNodeWithText(s(R.string.list_delete_confirm)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // The answer comes late: meanwhile the other list is held and its menu closed again.
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        rule.onNodeWithText("Beta").performTouchInput { longClick() }
        await(s(R.string.list_share))
        rule.onNodeWithText(s(R.string.list_share)).performClick()
        rule.waitForIdle()
        runBlocking { lists.edit(a) { state, key -> addRelay(state, key, "relay.example.org") } }
        rule.runOnUiThread { delete() }
        await(s(R.string.list_delete_shared_text))
        rule.onNodeWithText(rule.activity.getString(R.string.list_delete_shared_title, "Alpha")).assertIsDisplayed()
        assertNotNull(runBlocking { p.store.read(a) })
        assertNotNull(runBlocking { p.store.read(b) })
    }

    @Test
    fun `the creator is warned, and delete removes the shared list from this phone`() {
        val p = world.c.creatorPhone
        val id = world.c.listId
        val name = runBlocking { p.store.read(id)!!.name.value }
        val settings = PhoneSettings(rule.activity).apply { firstStartDone = true }
        rule.setContent { AppTheme { ListsPage(Lists(p.store, p.keys), settings, onNavigate = {}, shares = world.tools(p)) } }
        await(name)
        rule.onNodeWithText(name).performTouchInput { longClick() }
        await(s(R.string.list_delete))
        rule.onNodeWithText(s(R.string.list_delete)).performClick()
        await(s(R.string.list_delete_shared_creator))
        rule.onNodeWithText(s(R.string.list_delete_confirm)).performClick()
        rule.waitDb { runBlocking { p.store.read(id) } == null }
        assertNull(runBlocking { p.store.local(id) })
    }
}
