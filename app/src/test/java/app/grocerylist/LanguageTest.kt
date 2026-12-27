package app.grocerylist

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.Language.Choice
import app.grocerylist.data.PhoneSettings
import app.grocerylist.ui.UI_WAIT_MS
import app.grocerylist.update.WhatsNew
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

/** The language choice. The path below Android 13 runs on the Android 16 image with [Language.systemKeeps] off. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w360dp-h740dp")
class LanguageTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Context>() as GroceryApp
    private val locales = LocaleList.getDefault()

    @After
    fun tearDown() {
        Language.systemKeeps = true
        LocaleList.setDefault(locales)
    }

    private fun older() { Language.systemKeeps = false }
    private fun choose(choice: Choice) = runBlocking { assertTrue(Language.set(app, choice)) }
    private fun await(text: String) = rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun tap(text: String, scroll: Boolean = false) {
        await(text)
        rule.onNode(hasText(text)).apply { if (scroll) performScrollTo() }.performClick()
        rule.waitForIdle()
    }

    private fun launch(): ActivityScenario<MainActivity> {
        PhoneSettings(app).apply { firstStartDone = true; autoUpdateOn = false }
        return ActivityScenario.launch(MainActivity::class.java)
    }

    private fun openSettings(label: String) {
        rule.waitUntil(UI_WAIT_MS) { rule.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasContentDescription(label)).performClick()
        rule.waitForIdle()
    }

    @Test
    fun `below 13 the choice in Settings shows at once, and the phone language comes back`() {
        older()
        launch().use {
            openSettings("Settings")
            tap("Language", scroll = true)
            tap("English")
            await("English")
            tap("Language", scroll = true)
            tap("Italiano")
            await("Lingua")
            assertEquals("it", Locale.getDefault().language)
            tap("Lingua", scroll = true)
            tap("Lingua del telefono")
            await("Language")
            await("Phone language")
            assertEquals("en", Locale.getDefault().language)
            assertEquals(Choice.PHONE, Language.get(app))
        }
    }

    @Test
    fun `below 13 a stored choice is there at the start, for pages, app texts, What's new and the manual`() {
        older()
        choose(Choice.ITALIAN)
        launch().use {
            openSettings("Impostazioni")
            tap("Manuale d’uso", scroll = true)
            assertTrue(shadowOf(app).nextStartedActivity.dataString!!.endsWith("/how-to-it.pdf"))
        }
        assertEquals("Impostazioni", app.getString(R.string.lists_settings))
        assertEquals(app.resources.getStringArray(R.array.template_names).toList(), PhoneSettings(app).defaultTemplate())
        assertTrue(PhoneSettings(app).defaultTemplate().any { "FRUTTA" in it })
        assertEquals("it", app.resources.configuration.locales[0].language)
        assertTrue(whatsNew().startsWith("Corretto: nella pagina Liste"))
        choose(Choice.PHONE)
        assertEquals("Settings", app.getString(R.string.lists_settings))
    }

    private fun whatsNew(): String {
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).run { firstInstallTime = 1; lastUpdateTime = 2 }
        app.getSharedPreferences("whats_new", Context.MODE_PRIVATE).edit().putLong("versionCode", 300).commit()
        return WhatsNew.atStart(app, welcomed = true).first().text
    }

    @Test
    @Config(qualifiers = "de")
    fun `a phone in a third language gets English`() {
        older()
        assertEquals("Settings", app.getString(R.string.lists_settings))
        launch().use { openSettings("Settings") }
    }

    @Test
    fun `a list made before keeps its names`() {
        older()
        PhoneSettings(app).firstStartDone = true
        runBlocking { app.lists.create("Invented weekend", PhoneSettings(app).defaultTemplate()) }
        choose(Choice.ITALIAN)
        launch().use {
            await("Liste")
            await("Invented weekend")
        }
    }

    @Test
    fun `from 13 on the system keeps each choice`() {
        val system = app.getSystemService(LocaleManager::class.java)
        for (choice in listOf(Choice.ITALIAN, Choice.ENGLISH, Choice.PHONE)) {
            choose(choice)
            assertEquals(choice.tag, system.applicationLocales.toLanguageTags())
            assertEquals(choice, Language.get(app))
        }
        assertTrue(app.getSharedPreferences("language", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `a choice from before the update to 13 goes to the system once`() {
        older()
        choose(Choice.ITALIAN)
        Language.systemKeeps = true
        app.onCreate() // the start of the app after the update
        assertEquals(Choice.ITALIAN, Language.get(app))
        assertTrue(app.getSharedPreferences("language", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `a newer choice in the phone's settings wins over the one from before the update`() {
        older()
        choose(Choice.ITALIAN)
        Language.systemKeeps = true
        choose(Choice.ENGLISH)
        Language.handOver(app)
        assertEquals(Choice.ENGLISH, Language.get(app))
        assertTrue(app.getSharedPreferences("language", Context.MODE_PRIVATE).all.isEmpty())
    }
}
