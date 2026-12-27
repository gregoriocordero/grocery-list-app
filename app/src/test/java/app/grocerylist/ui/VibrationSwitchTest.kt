package app.grocerylist.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.PhoneSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-h640dp")
class VibrationSwitchTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = PhoneSettings(context)
    private var vibrations = 0

    @After
    fun tearDown() {
        context.getSharedPreferences("phone", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `on by default, and the switch in Settings stops the vibration of the buttons at once`() {
        assertTrue(settings.tapHapticsOn)
        val count = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { vibrations++ }
        }
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides count) {
                AppTheme { SettingsPage(settings, emptyLists(context), onBack = {}, onNavigate = {}, onShowTour = {}) }
            }
        }
        rule.onNodeWithText("Template").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, vibrations)
        rule.onNodeWithText("Button vibration").performScrollTo().performClick()
        rule.waitForIdle()
        rule.waitUntil(UI_WAIT_MS) { !settings.tapHapticsOn }
        val after = vibrations
        rule.onNodeWithText("Template").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(after, vibrations)
    }
}
