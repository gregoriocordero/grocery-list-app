package app.grocerylist.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.grocerylist.R
import app.grocerylist.sync.createLocalList
import app.grocerylist.sync.freshPhone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The first share asks for the creator's name, says what a lost creator phone means, and shares. */
@RunWith(RobolectricTestRunner::class)
class SharePageFirstShareTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private lateinit var listId: String
    private lateinit var phone: app.grocerylist.sync.Phone

    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        phone = world.c.freshPhone(tmp.root, world.relays, 90)
        listId = phone.createLocalList("Weekend shop", world.c.rnd)
    }

    private fun show(own: List<String> = world.c.hosts) {
        val tools = world.tools(phone, own)
        rule.setContent { AppTheme { SharePage(listId, tools, onBack = {}) } }
        rule.waitForIdle()
        rule.awaitShareLoaded(rule.activity.getString(R.string.share_loading))
    }

    @Test
    fun `an unshared list shows the name field, the lost phone sentence and Share`() {
        show()
        rule.field(s(R.string.share_creator_name)).assertExists()
        rule.shown(s(R.string.share_lost_phone))
        rule.button(s(R.string.share_start)).assertIsEnabled()
    }

    @Test
    fun `Share with a name makes the list shared with that creator name and the relays`() {
        show()
        rule.field(s(R.string.share_creator_name)).performTextInput("Pilar")
        rule.button(s(R.string.share_start)).performClick()
        rule.waitDb { runBlocking { phone.store.read(listId)!!.relays.isNotEmpty() } }
        val st = runBlocking { phone.store.read(listId)!! }
        assertEquals("Pilar", st.creatorName.value)
        assertEquals(world.c.hosts.toSet(), st.relays)
        rule.waitForIdle()
        rule.shown(s(R.string.share_invitation_title))
    }

    @Test
    fun `Share with an empty name is allowed`() {
        show()
        rule.button(s(R.string.share_start)).performClick()
        rule.waitDb { runBlocking { phone.store.read(listId)!!.relays.isNotEmpty() } }
        assertEquals(null, runBlocking { phone.store.read(listId)!!.creatorName.value })
    }

    @Test
    fun `a share that is refused leaves the list unshared and says so`() {
        show(own = emptyList())
        rule.button(s(R.string.share_start)).performClick()
        rule.waitDb { rule.count(s(R.string.share_r_bad_relays)) > 0 }
        rule.shown(s(R.string.share_r_bad_relays))
        assertTrue(runBlocking { phone.store.read(listId)!!.relays.isEmpty() })
        rule.button(s(R.string.share_start)).assertIsEnabled()
    }

    @Test
    fun `a name that is too long is refused with its own text`() {
        show()
        rule.field(s(R.string.share_creator_name)).performTextInput("x".repeat(41))
        rule.button(s(R.string.share_start)).performClick()
        rule.waitDb { rule.count(s(R.string.share_r_bad_name)) > 0 }
        assertTrue(runBlocking { phone.store.read(listId)!!.relays.isEmpty() })
    }

    @Test
    fun `the window is secured while the Share page is open`() {
        show()
        assertTrue(rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
}

