package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.grocerylist.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Share page for TalkBack, a large font, the dark theme and Italian. */
@RunWith(RobolectricTestRunner::class)
class SharePageLooksTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    @Test
    fun `the section titles are headings for TalkBack`() {
        world.fullCreatorPage(rule) { rule.activity }
        for (title in listOf(R.string.share_invitation_title, R.string.share_requests_title, R.string.share_members_title, R.string.share_relays_title)) {
            val node = rule.awaitNode(hasText(s(title))).fetchSemanticsNode()
            assertTrue(s(title), node.config.contains(SemanticsProperties.Heading))
        }
    }

    @Test
    fun `every button is at least 48 dp tall and the QR code has a spoken label`() {
        world.fullCreatorPage(rule) { rule.activity }
        val minimum = 48f * rule.density.density
        val small = rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().filter { it.size.height < minimum }
        assertEquals("small targets: " + small.map { it.size.toString() + (it.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "") }, 0, small.size)
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(s(R.string.share_qr_description))).fetchSemanticsNodes().size)
    }

    // Robolectric measures text as one pixel per character, so cut-off text cannot be seen here. What a test can check at
    // font scale 2 is that every target keeps 48 dp and that the parts are still there (the screens are looked at later).
    @Test
    fun `at font scale 2 every target is still 48 dp and the page is whole`() {
        world.fullCreatorPage(rule, fontScale = 2f) { rule.activity }
        val minimum = 48f * rule.density.density
        val small = rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().filter { it.size.height < minimum }
        assertEquals(0, small.size)
        rule.shown(s(R.string.share_members_title))
        rule.shown(s(R.string.share_relays_hide))
    }

    @Test
    @Config(qualifiers = "it")
    fun `in Italian at font scale 2 the page is whole and speaks Italian`() {
        world.fullCreatorPage(rule, fontScale = 2f) { rule.activity }
        rule.shown(s(R.string.share_members_title))
        assertEquals("Membri", s(R.string.share_members_title))
    }

    @Test
    @Config(qualifiers = "night")
    fun `the dark theme shows the page and its amber lines`() {
        world.fullCreatorPage(rule) { rule.activity }
        rule.shown(s(R.string.share_relay_amber))
        rule.shown(s(R.string.share_flood))
    }
}
