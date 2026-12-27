package app.grocerylist.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.grocerylist.R
import app.grocerylist.ui.tour.TourPart
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** At every stop the page scrolls so that the part is on screen and the card does not cover it. */
@RunWith(RobolectricTestRunner::class)
class TourScrollTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var world: ShareWorld
    private fun s(id: Int) = rule.activity.getString(id)

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
    }

    private fun inCard(text: String) = hasText(text) and hasAnyAncestor(hasTestTag("tour-card"))

    private fun walk() {
        rule.awaitNode(hasContentDescription(s(R.string.help_open))).performScrollTo().performClick()
        rule.waitForIdle()
        val bad = ArrayList<String>()
        var step = 0
        while (true) {
            rule.waitForIdle()
            step++
            val part = rule.onNodeWithTag("tour-spotlight").fetchSemanticsNode().config[TourPart]
            val card = rule.onNodeWithTag("tour-card").fetchSemanticsNode().boundsInRoot
            val height = rule.onRoot().fetchSemanticsNode().size.height
            // The part's free side of the card: above a card at the bottom, below a card at the top.
            val bottomCard = card.center.y > height / 2
            val from = if (bottomCard) 0f else card.bottom
            val to = if (bottomCard) card.top else height.toFloat()
            val fits = part.height <= to - from
            val ok = part.top >= from - 1 && (if (fits) part.bottom <= to + 1 else part.top < to)
            if (!ok) bad += "step $step: part ${part.top}..${part.bottom}, free $from..$to"
            val done = rule.onAllNodes(inCard(s(R.string.tour_done))).fetchSemanticsNodes().isNotEmpty()
            rule.onNode(inCard(s(if (done) R.string.tour_done else R.string.tour_next))).performClick()
            if (done) break
        }
        assertEquals(emptyList<String>(), bad)
        assertEquals(22, step)
    }

    private fun sharePage(scale: Float) {
        world.fullCreatorPage(rule, scale) { rule.activity }
        walk()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `every part of the Share page is free of the card at 411 dp`() = sharePage(1f)

    @Test
    @Config(qualifiers = "it-w360dp-h640dp")
    fun `every part of the Share page is free of the card at 360 dp and large text`() = sharePage(1.3f)
}
