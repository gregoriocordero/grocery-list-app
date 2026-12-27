package app.grocerylist.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.grocerylist.ui.components.ButtonRow
import app.grocerylist.ui.components.PillButton
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Save of a new item and Next of the first tour step stand alone in their row: at the end, as with a button before them. */
@RunWith(RobolectricTestRunner::class)
class ButtonRowEndTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a single button with its own width stands at the end`() {
        rule.setContent { AppTheme { ButtonRow(Modifier.fillMaxWidth(), equal = false) { PillButton("Save", onClick = {}) } } }
        assertEquals(rule.onRoot().getBoundsInRoot().right.value, rule.onNodeWithText("Save").getBoundsInRoot().right.value, 1f)
    }
}
