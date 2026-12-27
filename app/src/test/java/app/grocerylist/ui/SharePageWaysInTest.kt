package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Share in the List menu, the sync icon, the sync line of the Lists page, Delete list of a shared list. */
@RunWith(RobolectricTestRunner::class)
class SharePageWaysInTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private var opened: Page? = null
    private var backs = 0
    private fun s(id: Int) = rule.activity.getString(id)
    private fun f(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private val listId get() = world.c.listId

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        PhoneSettings(rule.activity).inventoryOn = false
    }

    private fun showList(phoneIndex: Int = 0, id: String = listId, phone: app.grocerylist.sync.Phone = world.c.phones[phoneIndex]) {
        val lists = Lists(phone.store, phone.keys)
        val tools = world.tools(phone)
        rule.setContent { AppTheme { ListPage(id, lists, PhoneSettings(rule.activity), onBack = { backs++ }, onNavigate = { opened = it }, shares = tools) } }
        rule.waitForIdle()
    }

    private fun dialogButton(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).let { it[it.fetchSemanticsNodes().size - 1] }

    @Test
    fun `the List menu has Share and it opens the Share page`() {
        val p = world.c.freshPhone(tmp.root, world.relays, 91)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        showList(id = id, phone = p)
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.list_menu))).performClick()
        rule.awaitNode(hasText(s(R.string.list_share))).performClick()
        assertEquals(Page.Share(id), opened)
    }

    @Test
    fun `a list that is not shared has no sync icon`() {
        val p = world.c.freshPhone(tmp.root, world.relays, 92)
        val id = p.createLocalList("Weekend shop", world.c.rnd)
        showList(id = id, phone = p)
        assertEquals(0, rule.onAllNodes(hasContentDescription(s(R.string.list_sync_icon))).fetchSemanticsNodes().size)
    }

    @Test
    fun `a shared list shows the sync icon, amber under two relays, and it opens the Share page`() {
        runBlocking { world.c.creatorPhone.store.changeLocal(listId) { it.copy(acceptedRelays = 1) } }
        showList()
        rule.waitDb { rule.onAllNodes(hasContentDescription(f(R.string.list_sync_amber, 1, 3))).fetchSemanticsNodes().isNotEmpty() }
        rule.awaitNode(hasContentDescription(f(R.string.list_sync_amber, 1, 3))).performClick()
        assertEquals(Page.Share(listId), opened)
    }

    @Test
    fun `with two relays or more the sync icon is not amber`() {
        runBlocking { world.c.creatorPhone.store.changeLocal(listId) { it.copy(acceptedRelays = 3) } }
        showList()
        rule.waitDb { rule.onAllNodes(hasContentDescription(s(R.string.list_sync_icon))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `with exactly two relays the sync icon is not amber`() {
        runBlocking { world.c.creatorPhone.store.changeLocal(listId) { it.copy(acceptedRelays = 2) } }
        showList()
        rule.waitDb { rule.onAllNodes(hasContentDescription(s(R.string.list_sync_icon))).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `Delete list of a shared list warns the creator that nobody can remove people afterwards`() {
        showList()
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.list_menu))).performClick()
        rule.awaitNode(hasText(s(R.string.list_delete))).performClick()
        rule.waitDb { rule.count(f(R.string.list_delete_shared_title, "Weekly")) > 0 }
        rule.waitDb { rule.count(s(R.string.list_delete_shared_creator), substring = true) > 0 }
        dialogButton(s(R.string.list_delete_confirm)).performClick()
        rule.waitDb { backs > 0 }
        assertNull(runBlocking { world.c.creatorPhone.store.local(listId) })
        assertTrue(listId !in (world.c.creatorPhone.keys.load() as app.grocerylist.messages.KeyFile.Load.Ok).data.lists)
    }

    @Test
    fun `Delete list of a shared list for a member has no creator warning, and the others keep their copies`() {
        showList(phoneIndex = 1)
        rule.awaitNode(androidx.compose.ui.test.hasContentDescription(s(R.string.list_menu))).performClick()
        rule.awaitNode(hasText(s(R.string.list_delete))).performClick()
        rule.waitDb { rule.count(f(R.string.list_delete_shared_title, "Weekly")) > 0 }
        assertEquals(0, rule.count(s(R.string.list_delete_shared_creator), substring = true))
        dialogButton(s(R.string.list_delete_confirm)).performClick()
        rule.waitDb { backs > 0 }
        assertNull(runBlocking { world.c.phones[1].store.local(listId) })
        assertTrue(runBlocking { world.c.creatorPhone.store.local(listId) } != null)
    }

    @Test
    fun `the Lists page shows a shared list with its sync line, amber under two relays`() {
        val p = world.c.creatorPhone
        runBlocking { p.store.changeLocal(listId) { it.copy(acceptedRelays = 1) } }
        val lists = Lists(p.store, p.keys)
        rule.setContent { AppTheme { ListsPage(lists, PhoneSettings(rule.activity), onNavigate = {}) } }
        rule.waitDb { rule.count(f(R.string.lists_shared_amber, 1, 3)) > 0 }
        runBlocking { p.store.changeLocal(listId) { it.copy(acceptedRelays = 3) } }
        rule.waitDb { rule.count(s(R.string.lists_shared)) > 0 }
    }
}
