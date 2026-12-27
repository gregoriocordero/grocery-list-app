package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.addRelay
import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A shared list is deleted only through the shared way.
 * When the list becomes shared while the plain "Delete list" question is open, the person is asked again with the
 * shared warnings; nothing is deleted and no "cannot be deleted here" text exists.
 */
@RunWith(RobolectricTestRunner::class)
class ListDeleteOnlyBySharePathTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private var backs = 0
    private fun s(id: Int) = rule.activity.getString(id)
    private fun f(id: Int, vararg a: Any) = rule.activity.getString(id, *a)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        PhoneSettings(rule.activity).inventoryOn = false
    }

    private fun dialogButton(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }

    @Test
    fun `a list that becomes shared under an open delete question asks again with the shared warning`() {
        val p = world.c.freshPhone(tmp.root, world.relays, 93)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        val lists = Lists(p.store, p.keys)
        val tools = world.tools(p)
        rule.setContent { AppTheme { ListPage(id, lists, PhoneSettings(rule.activity), onBack = { backs++ }, onNavigate = {}, shares = tools) } }
        // The menu appears when the page has read the list's access on a background thread.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithContentDescription(s(R.string.list_menu)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(s(R.string.list_menu)).performClick()
        rule.onNode(hasText(s(R.string.list_delete))).performClick()
        rule.waitDb { rule.count(f(R.string.list_delete_title, "Weekend shop")) > 0 }
        // Another part of the app shares the list now.
        runBlocking { lists.edit(id) { st, key -> addRelay(st, key, "relay.example") } }
        // The page follows the list: the shared question with the creator warning replaces the plain one.
        rule.waitDb { rule.count(f(R.string.list_delete_shared_title, "Weekend shop")) > 0 }
        rule.waitDb { rule.count(s(R.string.list_delete_shared_creator), substring = true) > 0 }
        assertEquals(0, backs)
        assertNotNull(runBlocking { p.store.local(id) })
        dialogButton(s(R.string.list_delete_confirm)).performClick()
        rule.waitDb { backs > 0 }
        assertNull(runBlocking { p.store.local(id) })
    }

    @Test
    fun `a shared list on a page without the shared way closes the delete question and deletes nothing`() {
        val p = world.c.freshPhone(tmp.root, world.relays, 94)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        val lists = Lists(p.store, p.keys)
        // No share tools on this page: the shared way is not there, so the page must not delete, loop or show a dead end.
        rule.setContent { AppTheme { ListPage(id, lists, PhoneSettings(rule.activity), onBack = { backs++ }, onNavigate = {}) } }
        // The menu appears when the page has read the list's access on a background thread.
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithContentDescription(s(R.string.list_menu)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(s(R.string.list_menu)).performClick()
        rule.onNode(hasText(s(R.string.list_delete))).performClick()
        rule.waitDb { rule.count(f(R.string.list_delete_title, "Weekend shop")) > 0 }
        runBlocking { lists.edit(id) { st, key -> addRelay(st, key, "relay.example") } }
        rule.waitDb { rule.count(f(R.string.list_delete_title, "Weekend shop")) == 0 }
        assertEquals(0, backs)
        assertNotNull(runBlocking { p.store.local(id) })
    }
}
