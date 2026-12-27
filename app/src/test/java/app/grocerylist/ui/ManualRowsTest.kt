package app.grocerylist.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class ManualRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun opens(row: String, file: String) {
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        rule.onNodeWithText(row).performScrollTo().performClick()
        rule.waitForIdle()
        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals("https://github.com/gregoriocordero/grocery-list-app/blob/v$version/docs/$file", started.dataString)
    }

    private fun show() = rule.setContent {
        AppTheme { SettingsPage(PhoneSettings(context), emptyLists(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
    }

    @Test
    fun `the two rows open the PDFs of the installed version`() {
        show()
        opens("User manual", "how-to.pdf")
        opens("App documentation", "app-documentation.pdf")
    }

    @Test
    @Config(qualifiers = "it-h640dp")
    fun `an Italian phone gets the Italian manual`() {
        show()
        opens("Manuale d’uso", "how-to-it.pdf")
        opens("Documentazione dell’app", "app-documentation.pdf")
    }
}
