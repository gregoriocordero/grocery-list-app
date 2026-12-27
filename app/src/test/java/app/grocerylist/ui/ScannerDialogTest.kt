package app.grocerylist.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.ui.components.QrCodes
import app.grocerylist.ui.components.QrCodes.read
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer

/** The QR scanner dialog without a camera (Robolectric has none): typing, cancel, help, and the frame reader. Invented text only. */
@RunWith(RobolectricTestRunner::class)
class ScannerDialogTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun text(id: Int) = context.getString(id)

    @Test fun typedTextIsReturnedOnce() {
        val results = mutableListOf<String>()
        rule.setContent { AppTheme { ScannerDialog(onResult = { results += it }, onCancel = {}) } }
        rule.onNode(hasSetTextAction()).performTextInput("Ab 12")
        rule.onNodeWithText(text(R.string.scanner_use_text)).performClick()
        rule.onNodeWithText(text(R.string.scanner_use_text)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("Ab 12"), results)
    }

    @Test fun withoutTypingThereIsNoTextFieldAndTheNoticeSaysSo() {
        rule.setContent { AppTheme { ScannerDialog(onResult = {}, onCancel = {}, allowTyping = false) } }
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.onNodeWithText(text(R.string.scanner_type_instead)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.scanner_camera_off_no_typing)).assertExists()
    }

    @Test fun withTypingTheCameraNoticeAndTheFieldAreThere() {
        rule.setContent { AppTheme { ScannerDialog(onResult = {}, onCancel = {}) } }
        rule.onNodeWithText(text(R.string.scanner_camera_off)).assertExists()
        rule.onNode(hasSetTextAction()).assertExists()
    }

    @Test fun cancelOnlyCancels() {
        var cancelled = 0
        val results = mutableListOf<String>()
        rule.setContent { AppTheme { ScannerDialog(onResult = { results += it }, onCancel = { cancelled++ }) } }
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(emptyList<String>(), results)
    }

    @Test fun theHelpButtonStartsTheTour() {
        rule.setContent { AppTheme { ScannerDialog(onResult = {}, onCancel = {}) } }
        rule.onNodeWithContentDescription(text(R.string.help_open)).performClick()
        rule.onNodeWithText(text(R.string.tour_scanner_help)).assertExists()
    }

    @Test fun thePlanesRowPaddingIsRemovedBeforeReading() {
        val text = "K7QM-2XB9-4HNC-6T5W"
        val m = QrCodes.matrix(text)
        val scale = 3
        val side = m.width * scale
        val stride = side + 11
        val buffer = ByteBuffer.allocate(stride * side)
        for (y in 0 until side) for (x in 0 until side) {
            buffer.put(y * stride + x, if (m.get(x / scale, y / scale)) 0 else -1)
        }
        val packed = packRows(buffer, stride, side, side)
        assertEquals(text, read(packed, side, side))
    }
}
