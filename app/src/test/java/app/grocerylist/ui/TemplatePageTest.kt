package app.grocerylist.ui

import android.content.Context
import android.content.res.Configuration
import app.grocerylist.R
import java.util.Locale
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class TemplatePageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var settings: PhoneSettings

    private val originals = listOf(
        "Toiletries", "Frozen food", "Cereals and bakery", "Canned food and condiments", "Dairy", "Cleaning",
        "Fruit and vegetables", "Fresh food", "Plants", "Drinks", "Household items", "Cat",
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = PhoneSettings(context)
    }

    @After
    fun tearDown() {
        settings.resetTemplate()
    }

    private fun showPage(fontScale: Float = 1f, onBack: () -> Unit = {}) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { TemplatePage(settings, onBack = onBack) }
            }
        }
    }

    private fun reorderOn() = rule.onNodeWithText("Reorder").performClick()

    /** The row with [name]: it has TalkBack actions in Reorder mode. */
    private fun rowOf(name: String) = rule.onNode(hasAnyDescendant(hasText(name)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    private fun actionOf(name: String, label: String) =
        rowOf(name).fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }

    private fun actionLabels(name: String): List<String> =
        rowOf(name).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

    private fun scrollTo(matcher: SemanticsMatcher) = rule.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)

    @Test
    fun `the page shows the twelve original names in order, with the note`() {
        showPage()
        originals.forEach { scrollTo(hasText(it)); rule.onNodeWithText(it).assertIsDisplayed() }
        rule.onNodeWithText("Later changes do not touch existing lists.").assertIsDisplayed()
        assertEquals(originals, settings.template())
    }

    @Test
    fun `renaming a category saves the trimmed name`() {
        showPage()
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("  Milk  ")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()[4]) == ("Milk") }
        assertEquals("Milk", settings.template()[4])
        rule.onNodeWithText("Milk").assertIsDisplayed()
    }

    @Test
    fun `an empty name is refused and nothing changes`() {
        showPage()
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("   ")
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Enter a name.").assertIsDisplayed()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals) }
        assertEquals(originals, settings.template())
    }

    @Test
    fun `a name of 101 characters is refused and 100 is kept`() {
        showPage()
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("a".repeat(101))
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Use at most 100 characters.").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextReplacement("a".repeat(100))
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()[4]) == ("a".repeat(100)) }
        assertEquals("a".repeat(100), settings.template()[4])
    }

    @Test
    fun `delete asks first, and Cancel keeps the category`() {
        showPage()
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete this category?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals) }
        assertEquals(originals, settings.template())
    }

    @Test
    fun `delete removes the category after the confirmation`() {
        showPage()
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals - "Dairy") }
        assertEquals(originals - "Dairy", settings.template())
    }

    @Test
    fun `add puts a new category at the end`() {
        showPage()
        rule.onNodeWithText("Add category").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Pet food")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals + "Pet food") }
        assertEquals(originals + "Pet food", settings.template())
    }

    @Test
    fun `two equal names are allowed and both rows show`() {
        showPage()
        rule.onNodeWithText("Add category").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Dairy")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals + "Dairy") }
        assertEquals(originals + "Dairy", settings.template())
        rule.onAllNodes(hasText("Dairy")).onFirst().assertIsDisplayed()
    }

    @Test
    fun `reorder shows a grip on each row and no move buttons, and the first row has no Move up`() {
        showPage()
        reorderOn()
        rule.onAllNodesWithContentDescription("Drag to move").onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("Move down").assertCountEquals(0)
        assertEquals(listOf("Move down"), actionLabels("Toiletries"))
        assertEquals(listOf("Move up", "Move down", "Move to top"), actionLabels("Frozen food"))
    }

    @Test
    fun `move down swaps two categories`() {
        showPage()
        reorderOn()
        actionOf("Toiletries", "Move down").action()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()[0]) == ("Frozen food") }
        assertEquals("Frozen food", settings.template()[0])
        assertEquals("Toiletries", settings.template()[1])
    }

    @Test
    fun `TalkBack Move to top puts the category first`() {
        showPage()
        reorderOn()
        val action = actionOf("Frozen food", "Move to top")
        rule.runOnIdle { action.action() }
        rule.waitDb { settings.template().first() == "Frozen food" }
        rule.waitForIdle()
        assertEquals("Toiletries", settings.template()[1])
    }

    @Test
    fun `TalkBack Move up moves a category before the one above it`() {
        showPage()
        reorderOn()
        scrollTo(hasText("Dairy"))
        val action = actionOf("Dairy", "Move up")
        rule.runOnIdle { action.action() }
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()[3]) == ("Dairy") }
        assertEquals("Dairy", settings.template()[3])
        assertEquals("Canned food and condiments", settings.template()[4])
    }

    @Test
    fun `two quick Move down actions on the same row move the category two places`() {
        showPage()
        reorderOn()
        val action = actionOf("Toiletries", "Move down")
        rule.runOnIdle {
            action.action()
            action.action()
        }
        rule.waitDb { settings.template().take(3) == listOf("Frozen food", "Cereals and bakery", "Toiletries") }
        assertEquals("Frozen food", settings.template()[0])
        assertEquals("Cereals and bakery", settings.template()[1])
        assertEquals("Toiletries", settings.template()[2])
    }

    @Test
    fun `names show in sentence case, and the rename dialog keeps the stored name`() {
        settings.saveTemplate(listOf("DAIRY AND EGGS"))
        showPage()
        rule.onNodeWithText("Dairy and eggs").assertIsDisplayed()
        rule.onNode(hasText("Dairy and eggs") and hasClickAction()).performClick()
        rule.waitForIdle()
        val shown = rule.onNode(hasSetTextAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        assertEquals("DAIRY AND EGGS", shown)
    }

    @Test
    fun `Reset with Keep keeps the own categories after the twelve`() {
        settings.saveTemplate(originals + "Pet food")
        showPage()
        rule.onNodeWithText("Reset to the 12 original names").performClick()
        rule.onNodeWithText("Keep my categories").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals + "Pet food") }
        assertEquals(originals + "Pet food", settings.template())
    }

    @Test
    fun `Reset with Remove drops the own categories`() {
        settings.saveTemplate(listOf("Pet food", "Dairy"))
        showPage()
        rule.onNodeWithText("Reset to the 12 original names").performClick()
        rule.onNodeWithText("Remove my categories").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (originals) }
        assertEquals(originals, settings.template())
    }

    @Test
    fun `Reset with Cancel changes nothing`() {
        settings.saveTemplate(listOf("Pet food"))
        showPage()
        rule.onNodeWithText("Reset to the 12 original names").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (listOf("Pet food")) }
        assertEquals(listOf("Pet food"), settings.template())
    }

    @Test
    fun `an empty template shows its one line and is kept`() {
        settings.saveTemplate(emptyList())
        showPage()
        rule.onNodeWithText("The template has no categories. A new list made from it is empty.").assertIsDisplayed()
        assertEquals(emptyList<String>(), settings.template())
    }

    @Test
    fun `an open rename dialog and its typed name survive a restore`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { AppTheme { TemplatePage(settings, onBack = {}) } }
        rule.onNode(hasText("Dairy") and hasClickAction()).performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Milk")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Rename category").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun `font scale 2 keeps the buttons on the screen`() {
        showPage(fontScale = 2f)
        rule.onNodeWithText("Add category").assertIsDisplayed()
        rule.onNodeWithText("Reorder").assertIsDisplayed()
        rule.onNodeWithText("Reset to the 12 original names").assertIsDisplayed()
    }

    @Test
    fun `every tappable part is at least 48 dp`() {
        showPage()
        val minimum = 48f * rule.density.density
        fun check(name: String, box: androidx.compose.ui.geometry.Rect) =
            assertTrue("too small: $name ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        // Each row is scrolled into view first, so a row cut by the edge of the list is not measured.
        originals.forEach { name ->
            scrollTo(hasText(name))
            check(name, rule.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot)
        }
        listOf("Add category", "Reorder", "Reset to the 12 original names").forEach { name ->
            check(name, rule.onNodeWithText(name).fetchSemanticsNode().boundsInRoot)
        }
    }

    @Test
    fun `the back button leaves the page`() {
        var back = false
        showPage(onBack = { back = true })
        rule.onNodeWithContentDescription("Back").performClick()
        assertTrue(back)
    }

    @Test
    fun `the tour shows every stop whose part is on screen`() {
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 7").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 7").assertIsDisplayed()
    }

    @Test
    fun `the tour skips the category stop when there are none`() {
        settings.saveTemplate(emptyList())
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 6").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-h640dp")
class TemplatePageItalianTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the Italian page shows the Italian names and labels`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val settings = PhoneSettings(context)
        settings.resetTemplate()
        rule.setContent { AppTheme { TemplatePage(settings, onBack = {}) } }
        rule.onNodeWithText("Modello").assertIsDisplayed()
        rule.onNodeWithText("Profumeria").assertIsDisplayed()
        rule.onNodeWithText("Reimposta i 12 nomi originali").assertIsDisplayed()
        settings.resetTemplate()
    }

    @Test
    fun `reset removes own categories, and English names are not own in Italian`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val settings = PhoneSettings(context)
        settings.saveTemplate(listOf("Toiletries", "Pet food"))
        rule.setContent { AppTheme { TemplatePage(settings, onBack = {}) } }
        rule.onNodeWithText("Reimposta i 12 nomi originali").performClick()
        rule.onNodeWithText("Togli le mie categorie").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.template()) == (italianNames(context)) }
        assertEquals(italianNames(context), settings.template())
        settings.resetTemplate()
    }
}

/** The twelve names in Italian, read from the resources (the test file holds no copy of them). */
private fun italianNames(context: Context): List<String> {
    val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("it")) }
    return context.createConfigurationContext(config).resources.getStringArray(R.array.template_names).toList()
}
