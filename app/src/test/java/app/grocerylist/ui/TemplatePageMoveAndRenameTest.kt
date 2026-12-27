package app.grocerylist.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Template page: quick moves of two rows, and the rename dialog keeps its typed name after Delete and Cancel. */
@RunWith(RobolectricTestRunner::class)
class TemplatePageMoveAndRenameTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var settings: PhoneSettings

    @Before
    fun setUp() {
        settings = PhoneSettings(ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        settings.resetTemplate()
    }

    private fun showPage() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
                AppTheme { TemplatePage(settings, onBack = {}) }
            }
        }
    }

    /** Runs the TalkBack action [label] of the row with [name]. */
    private fun talkBack(name: String, label: String) {
        val action = rule.onNode(hasAnyDescendant(hasText(name)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnIdle { action.action() }
    }

    @Test
    fun `two moves on two different rows in a row both happen`() {
        showPage()
        rule.onNodeWithText("Reorder").performClick()
        talkBack("Toiletries", "Move down")
        talkBack("Cereals and bakery", "Move down")
        rule.waitDb { settings.template().take(5) == listOf("Frozen food", "Toiletries", "Canned food and condiments", "Cereals and bakery", "Dairy") }
        val t = settings.template()
        assertEquals("Frozen food", t[0])
        assertEquals("Toiletries", t[1])
        assertEquals("Canned food and condiments", t[2])
        assertEquals("Cereals and bakery", t[3])
        assertEquals("Dairy", t[4])
    }

    @Test
    fun `Delete then Cancel in the rename dialog keeps the typed name`() {
        showPage()
        rule.onNode(hasText("Toiletries") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("Zeta")
        rule.waitForIdle()
        rule.onAllNodes(hasText("Delete") and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        val shown = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        assertEquals("Zeta", shown)
    }
}
