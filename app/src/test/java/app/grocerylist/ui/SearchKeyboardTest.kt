package app.grocerylist.ui

import android.view.WindowManager.LayoutParams
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SearchKeyboardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `while the search is open the keyboard resizes the window, and the mode is put back after`() {
        var open by mutableStateOf(true)
        rule.setContent { AppTheme { if (open) SearchBar("", onChange = {}, onClose = {}) } }
        fun mode() = rule.activity.window.attributes.softInputMode
        rule.waitForIdle()
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_RESIZE, mode() and LayoutParams.SOFT_INPUT_MASK_ADJUST)
        open = false
        rule.waitForIdle()
        // "Unspecified" would not do: Android then keeps the mode of the open search.
        assertEquals(LayoutParams.SOFT_INPUT_ADJUST_PAN, mode() and LayoutParams.SOFT_INPUT_MASK_ADJUST)
    }
}
