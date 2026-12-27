package app.grocerylist.ui

import android.content.Context
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
                AppTheme { SettingsPage(settings, emptyLists(context), onBack = {}, onNavigate = { opened = it }, onShowTour = {}) }
            }
        }
    }

    @Test
    fun `the inventory switch turns inventory off and keeps the phone setting`() {
        showPage()
        rule.onNodeWithText("When off, the Inventory page is hidden. Stock numbers are kept and show again when you turn it on.").assertIsDisplayed()
        rule.onNodeWithText("Inventory").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { !(settings.inventoryOn) }
        assertFalse(settings.inventoryOn)
        rule.onNodeWithText("Inventory").performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { (settings.inventoryOn) }
        assertTrue(settings.inventoryOn)
    }

    @Test
    fun `the Template row opens the Template page`() {
        showPage()
        rule.onNodeWithText("Template").performClick()
        assertEquals(Page.Template, opened)
    }

    @Test
    fun `the language row shows the choice and offers three`() {
        showPage()
        rule.onNodeWithText("Phone language").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Language").performClick()
        rule.onNodeWithText("English").assertIsDisplayed()
        rule.onNodeWithText("Italiano").assertIsDisplayed()
        rule.onAllNodesWithText("Phone language").assertCountEquals(2)
    }

    @Test
    fun `the privacy note states what a relay can see and when sync runs, without promising deletion`() {
        showPage()
        rule.onNodeWithText("Privacy").performScrollTo()
        openPrivacyPage()
        rule.onNodeWithText(
            "No account, no ads, no analytics and no crash reporter. The app uses the internet to check for updates and to share lists. " +
                "It checks for updates when you tap Check for updates, or once a day if you turn on the automatic check. The request goes to GitHub, " +
                "which sees your internet address and that the app is looking for a new version. Your lists stay on this phone unless you share them or save a backup somewhere else. " +
                "A shared list is sent encrypted through free relays run by strangers. " +
                "A relay sees your internet address, when you sync, the size of the list, the number of members, " +
                "and one random-looking name per member and list. " +
                "Anyone who asks a relay for the stored messages can learn the same, except your internet address. " +
                "They can also see when the creator last changed the list key, how often that happened, and about how many people are in the list. " +
                "Someone who holds an invitation link can also read the names of people who ask to join with that link. Opening a valid invitation link already asks the relays named in it and the relays in your settings whether it is still valid, so they see your internet address then, before you ask to join. " +
                "Apart from that, nobody outside the list can read the list name, the item names, the numbers or the member names. " +
                "A relay can delete, hold back or refuse data, but it cannot change data without it being noticed. " +
                "Relays copy from each other, and a request to delete cannot reach every copy, " +
                "so encrypted data can stay on relays after you delete a list. " +
                "The app syncs in the background only while a list is shared. " +
                "Exported and backup files are not encrypted. They go where you send or save them, and anyone who has one can read your lists. " +
                "Android's own backup and phone transfer skip the app's data.",
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `privacy text and tour say the same things in both languages`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val it = ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.ITALIAN) })
        for ((c, words) in listOf(
            ctx to listOf("when the creator last changed the list key", "how often that happened", "about how many people", "names of people who ask to join"),
            it to listOf("quando chi ha creato la lista ha cambiato l'ultima volta la chiave", "quante volte è successo", "circa quante persone", "i nomi di chi chiede di entrare"),
        )) {
            val text = c.getString(app.grocerylist.R.string.settings_privacy)
            words.forEach { w -> org.junit.Assert.assertTrue("missing: $w", text.contains(w)) }
            // The people who read a relay see the key change, the count and the size; only a link holder reads the names.
            org.junit.Assert.assertTrue(text.indexOf(words[0]) < text.indexOf(words[3]))
            val tour = c.getString(app.grocerylist.R.string.tour_settings_privacy)
            org.junit.Assert.assertTrue(tour.contains(if (c === ctx) "invitation link" else "link di invito"))
            org.junit.Assert.assertTrue(tour.contains(if (c === ctx) "when the list key changed" else "quando la chiave"))
            org.junit.Assert.assertTrue(!text.contains("peer-to-peer") && !text.contains("\u2014") && !text.contains("\u2013"))
        }
    }

    @Test
    fun `the privacy note says what leaves the phone and what does not`() {
        showPage()
        rule.onNodeWithText("Privacy").performScrollTo()
        openPrivacyPage()
        rule.onNodeWithText("to check for updates and to share lists", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Exported and backup files are not encrypted. They go where you send or save them, and anyone who has one can read your lists. " +
                "Android's own backup and phone transfer skip the app's data.",
            substring = true,
        ).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the Settings page shows the short privacy text and a row to the full text, not the full text`() {
        showPage()
        rule.onNodeWithText(
            "No account, ads or analytics. Lists stay on this phone unless you share, export or back them up. " +
                "Shared lists go encrypted through relays, which see your internet address. Exports and backups are not encrypted.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Full privacy text").performScrollTo().assertIsDisplayed()
        rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).assertCountEquals(0)
    }

    @Test
    fun `the row opens the full privacy text, and Back returns to Settings`() {
        showPage()
        rule.onNodeWithText("Full privacy text").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
            rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { rule.onAllNodesWithText("Full privacy text").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Full privacy text").assertIsDisplayed()
        rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).assertCountEquals(0)
    }

    @Test
    fun `the system back gesture closes the full privacy text and returns to Settings`() {
        var owner: OnBackPressedDispatcherOwner? = null
        rule.setContent {
            owner = LocalOnBackPressedDispatcherOwner.current
            AppTheme { SettingsPage(settings, emptyLists(context), onBack = {}, onNavigate = { opened = it }, onShowTour = {}) }
        }
        rule.onNodeWithText("Full privacy text").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
            rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnUiThread { owner!!.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { rule.onAllNodesWithText("Full privacy text").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).assertCountEquals(0)
    }

    @Test
    fun `the privacy page has its own tour of help and text`() {
        showPage()
        openPrivacyPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        rule.onNodeWithText("Tap this button at any time to see what this page does.").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        rule.onNodeWithText("This text says what the relays can see", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        rule.onAllNodesWithText("Step 2 of 2").assertCountEquals(0)
    }

    @Test
    fun `the privacy page stays open after the activity is recreated`() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            AppTheme { SettingsPage(settings, emptyLists(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
        }
        rule.onNodeWithText("Full privacy text").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
            rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Exported and backup files are not encrypted", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the short privacy text has no banned words and at most 215 characters in English and 265 in Italian`() {
        val english: Context = ApplicationProvider.getApplicationContext()
        val italian = english.createConfigurationContext(android.content.res.Configuration(english.resources.configuration).apply { setLocale(java.util.Locale.ITALIAN) })
        for ((c, limit) in listOf(english to 215, italian to 265)) {
            val text = c.getString(app.grocerylist.R.string.settings_privacy_short)
            assertTrue("too long: ${text.length} characters", text.length <= limit)
            assertTrue(!text.contains("peer-to-peer") && !text.contains("\u2014") && !text.contains("\u2013"))
        }
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp")
    fun `at 320 dp and font scale 2 the full privacy row is at least 48 dp high and the full text scrolls`() {
        showPage(fontScale = 2f)
        rule.onNode(hasClickAction().and(hasText("Full privacy text"))).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Full privacy text").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
            rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Exported and backup files are not encrypted", substring = true).performScrollTo().assertIsDisplayed()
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
        rule.onNodeWithText("Language").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the licences cover the Settings page, which is not in the tree while they are open, and Back returns to it`() {
        showPage()
        rule.onNodeWithText("Privacy").performScrollTo()
        openLicences()
        rule.onAllNodesWithText("Privacy").assertCountEquals(0)
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) { rule.onAllNodesWithText("Privacy").fetchSemanticsNodes().isNotEmpty() }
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

    @Test
    fun `the Settings tour shows the short privacy text at the privacy stop`() {
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        repeat(18) {
            rule.onNodeWithText("Next").performClick()
            rule.waitForIdle()
        }
        rule.onNodeWithText("Step 19 of 19").assertIsDisplayed()
        rule.onNodeWithText("This is the short version. Tap Full privacy text to read what relays can see, what someone with an invitation link can read, and what is not encrypted.")
            .assertIsDisplayed()
    }

    @Test
    fun `the short privacy tour text names the row label and has no banned words, in both languages`() {
        val english: Context = ApplicationProvider.getApplicationContext()
        val italian = english.createConfigurationContext(android.content.res.Configuration(english.resources.configuration).apply { setLocale(java.util.Locale.ITALIAN) })
        for (c in listOf(english, italian)) {
            val label = c.getString(app.grocerylist.R.string.settings_privacy_full)
            val tour = c.getString(app.grocerylist.R.string.tour_settings_privacy_short)
            assertTrue("label not in tour: $label", tour.contains(label))
            assertTrue(!tour.contains("peer-to-peer") && !tour.contains("\u2014") && !tour.contains("\u2013"))
        }
    }

    private fun openPrivacyPage() {
        rule.onNodeWithText("Full privacy text").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
            rule.onAllNodes(hasText("Exported and backup files are not encrypted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openLicences() {
        rule.onNodeWithText("Open-source licences").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MS) {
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
            b.height > 0 && b.top >= root.top && b.bottom < root.bottom
        }
        assertTrue("no tappable parts found", nodes.isNotEmpty())
        nodes.forEach { node ->
            val box = node.boundsInRoot
            assertTrue("too small: ${box.width} x ${box.height}", box.width >= minimum && box.height >= minimum)
        }
    }

    @Test
    fun `the groups are ordered as in the accounting app`() {
        showPage()
        val order = listOf("Back up all lists", "Automatic backup", "App", "Button vibration", "Language", "Help", "Show the tour", "User manual", "App documentation", "About")
        val tops = order.map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(order, order.zip(tops).sortedBy { it.second }.map { it.first })
    }

    @Test
    fun `the tour shows every stop whose part is on screen`() {
        showPage()
        rule.onNodeWithContentDescription("Show help").performClick()
        rule.onNodeWithText("Step 1 of 19").assertIsDisplayed()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Step 2 of 19").assertIsDisplayed()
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
            AppTheme { SettingsPage(PhoneSettings(context), emptyLists(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
        }
        rule.onNodeWithText("Impostazioni").assertIsDisplayed()
        rule.onNodeWithText("Inventario").assertIsDisplayed()
        rule.onNodeWithText("Licenze open source").performScrollTo().performClick()
        rule.onNodeWithText("Questa app è distribuita con la GNU General Public License, versione 3 soltanto (GPL-3.0-only). Il testo completo è qui sotto.")
            .assertIsDisplayed()
    }
}
