package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class SettingsPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var settings: PhoneSettings
    private var opened: Page? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = PhoneSettings(context)
        settings.inventoryOn = true
        opened = null
    }

    @After
    fun tearDown() {
        settings.inventoryOn = true
    }

    private fun showPage(fontScale: Float = 1f) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                AppTheme { SettingsPage(settings, onBack = {}, onNavigate = { opened = it }, onShowTour = {}) }
            }
        }
    }

    @Test
    fun `the inventory switch turns inventory off and keeps the phone setting`() {
        showPage()
        rule.onNodeWithText("When off, the Inventory page is hidden. Stock numbers are kept and show again when you turn it on.").assertIsDisplayed()
        rule.onNodeWithText("Inventory").performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { !(settings.inventoryOn) }
        assertFalse(settings.inventoryOn)
        rule.onNodeWithText("Inventory").performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { (settings.inventoryOn) }
        assertTrue(settings.inventoryOn)
    }

    @Test
    fun `the Template row opens the Template page`() {
        showPage()
        rule.onNodeWithText("Template").performClick()
        assertEquals(Page.Template, opened)
    }

    @Test
    fun `the language note says the app follows the phone`() {
        showPage()
        rule.onNodeWithText("The app uses the language of this phone.").assertIsDisplayed()
    }

    @Test
    fun `the privacy note says what leaves the phone and what does not`() {
        showPage()
        rule.onNodeWithText("Privacy").performScrollTo()
        rule.onNodeWithText(
            "No account, no ads, no analytics and no crash reporter. The app has one permission, internet, used only to check for updates: " +
                "when you tap Check for updates, or once a day if you turn on the automatic check. The request goes to GitHub, " +
                "which sees your internet address and that the app is looking for a new version. Your lists stay on this phone. " +
                "Exported and backup files are not encrypted. They go where you send them, and anyone who has one can read your lists. " +
                "Android's own backup and phone transfer skip the app's data.",
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the licence dialog shows the GPL, the libraries and the Bouncy Castle copyright`() {
        showPage()
        openLicences()
        rule.onNodeWithText("This app is licensed under the GNU General Public License, version 3 only (GPL-3.0-only). The full text is below.")
            .assertIsDisplayed()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("org.bouncycastle:bcprov-jdk18on 1.87", substring = true))
        rule.onNodeWithText("org.bouncycastle:bcprov-jdk18on 1.87", substring = true).assertIsDisplayed()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc.", substring = true))
        rule.onNodeWithText("Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the Apache licence text is in the dialog`() {
        showPage()
        openLicences()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Version 2.0, January 2004", substring = true))
        rule.onNodeWithText("Version 2.0, January 2004", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the licence dialog closes with Back`() {
        showPage()
        openLicences()
        rule.onAllNodes(hasContentDescription("Back")).onLast().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("This app is licensed under the GNU General Public License, version 3 only (GPL-3.0-only). The full text is below.")).assertCountEquals(0)
    }

    @Test
    fun `font scale 2 keeps the switch and the rows on the screen`() {
        showPage(fontScale = 2f)
        rule.onNodeWithText("Inventory").assertIsDisplayed()
        rule.onNodeWithText("Template").assertIsDisplayed()
        rule.onNodeWithText("Language").assertIsDisplayed()
    }

    @Test
    fun `the licences cover the Settings page, which is not in the tree while they are open, and Back returns to it`() {
        showPage()
        rule.onNodeWithText("Privacy").performScrollTo()
        openLicences()
        rule.onAllNodesWithText("Privacy").assertCountEquals(0)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { rule.onAllNodesWithText("Privacy").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Privacy").assertIsDisplayed()
    }

    @Test
    fun `the licences page has its own tour of help and text`() {
        showPage()
        openLicences()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        rule.onNodeWithText("Tap this button at any time to see what this page does.").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        rule.onNodeWithText("Shows the licence of this app and of the libraries it uses, with their copyright lines.").assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        rule.onAllNodesWithText("Step 2 of 2").assertCountEquals(0)
    }

    private fun openLicences() {
        rule.onNodeWithText("Open-source licences").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(hasText("This app is licensed", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `every tappable part is at least 48 dp`() {
        showPage()
        val minimum = 48f * rule.density.density
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val nodes = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter {
            val b = it.boundsInRoot
            b.height > 0 && b.top >= root.top && b.bottom <= root.bottom
        }
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            assertTrue("too small: ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `the tour shows every stop whose part is on screen`() {
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 10").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 10").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "it-h640dp")
class SettingsPageItalianTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the Italian page shows the Italian labels and the Italian licence title`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        rule.setContent {
            AppTheme { SettingsPage(PhoneSettings(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
        }
        rule.onNodeWithText("Impostazioni").assertIsDisplayed()
        rule.onNodeWithText("Inventario").assertIsDisplayed()
        rule.onNodeWithText("Licenze open source").performScrollTo().performClick()
        rule.onNodeWithText("Questa app è distribuita con la GNU General Public License, versione 3 soltanto (GPL-3.0-only). Il testo completo è qui sotto.")
            .assertIsDisplayed()
    }
}
