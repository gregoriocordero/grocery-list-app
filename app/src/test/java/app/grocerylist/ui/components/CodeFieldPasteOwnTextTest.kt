package app.grocerylist.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import app.grocerylist.crypto.Crockford
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * the text that "Send my code" shares is "My join code: <code>". The approver copies that message and taps Paste
 * (or pastes by hand into the field). The field must end with a complete code; today filterCode keeps the words and cuts at 24 characters.
 */
@RunWith(RobolectricTestRunner::class)
class CodeFieldPasteOwnTextTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val code = "K7QM-2XB9-4HNC-6T5W"

    private fun pasteButton() = rule.onNodeWithText(context.getString(R.string.code_paste))

    private fun pasteOwnMessage(): String {
        var value by mutableStateOf("")
        val message = context.getString(R.string.join_send_text, code)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", message))
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        pasteButton().performClick()
        rule.waitForIdle()
        return value
    }

    @Test fun `Paste of the message the join page shares gives a complete code`() {
        val value = pasteOwnMessage()
        assertTrue("field holds: ${value.length} characters, complete=${codeIsComplete(value)}", codeIsComplete(value))
    }

    @Config(qualifiers = "it")
    @Test fun `Paste of the Italian message the join page shares gives a complete code`() {
        val value = pasteOwnMessage()
        assertTrue("field holds: ${value.length} characters, complete=${codeIsComplete(value)}", codeIsComplete(value))
    }

    @Test fun `Paste of a move code with its label gives the complete code`() {
        val moveCode = Crockford.group(Crockford.encode80(ByteArray(10) { (it * 37 + 5).toByte() }))
        var value by mutableStateOf("")
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "Move code: $moveCode"))
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        pasteButton().performClick()
        rule.waitForIdle()
        assertEquals("field holds: $value", moveCode, value)
    }

    @Test fun `Paste of two messages gives the first complete code`() {
        val first = "K7QM-2XB9-4HNC-6T5W"
        val second = "9RFT-8HWY-2JDK-5VNP"
        var value by mutableStateOf("")
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "My join code: $first\nMy join code: $second"))
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        pasteButton().performClick()
        rule.waitForIdle()
        assertEquals(first, value)
    }

    @Test fun `typing or pasting the message by hand into the field gives a complete code`() {
        var value by mutableStateOf("")
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        rule.onNode(hasSetTextAction()).performTextInput(context.getString(R.string.join_send_text, code))
        rule.waitForIdle()
        assertTrue("field holds: ${value.length} characters, complete=${codeIsComplete(value)}", codeIsComplete(value))
    }
}
