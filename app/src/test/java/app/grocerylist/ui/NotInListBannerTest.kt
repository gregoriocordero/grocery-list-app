package app.grocerylist.ui

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.CreateResult
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A phone that was removed from a list (local.notInList) says so on the List page; the list stays editable and the banner opens the Share page. */
@RunWith(RobolectricTestRunner::class)
class NotInListBannerTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var file: ByteArray? = null

    private fun lists(): Lists {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        return Lists(ListStore(db), KeyFile(read = { file }, write = { file = it }))
    }

    private fun show(l: Lists, id: String, opened: MutableList<Page>) {
        val settings = PhoneSettings(context).also { it.inventoryOn = false }
        rule.setContent { AppTheme { ListPage(id, l, settings, onBack = {}, onNavigate = { opened += it }) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun banner() = context.getString(R.string.list_not_in_list)

    @Test
    fun `a removed phone sees the banner, the list stays editable and a tap opens the Share page`() {
        val l = lists()
        val id = runBlocking {
            (l.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId.also { l.store.changeLocal(it) { x -> x.copy(notInList = true) } }
        }
        val opened = mutableListOf<Page>()
        show(l, id, opened)
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText(banner()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithText("Add item").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText(banner()).performClick()
        assertEquals(listOf<Page>(Page.Share(id)), opened)
    }

    @Test
    fun `a member sees no banner`() {
        val l = lists()
        val id = runBlocking { (l.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId }
        show(l, id, mutableListOf())
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText(banner()).fetchSemanticsNodes().size)
    }

    @Test
    fun `the Lists page says that this phone is no longer in the list`() {
        val l = lists()
        runBlocking {
            (l.create("Weekend shop", listOf("Dairy")) as CreateResult.Created).listId.also { l.store.changeLocal(it) { x -> x.copy(notInList = true) } }
        }
        val settings = PhoneSettings(context).also { it.firstStartDone = true }
        rule.setContent { AppTheme { ListsPage(l, settings, onNavigate = {}) } }
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodesWithText("You are no longer in this list").fetchSemanticsNodes().isNotEmpty() }
    }
}
