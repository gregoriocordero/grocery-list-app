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
import app.grocerylist.crypto.Crockford
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The code field: what it keeps, when a code is complete, the paste button. Invented codes only. */
@RunWith(RobolectricTestRunner::class)
class CodeFieldTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val code = "K7QM-2XB9-4HNC-6T5W"

    @Test fun keepsLettersDigitsSpacesAndHyphensOnly() {
        assertEquals("k7qm-2xb9 4hnc", filterCode("k7qm-2xb9 4hnc"))
        assertEquals("K7QM2XB94HNC", filterCode("K7/QM.2XB9#4HNCé"))
        assertEquals("A".repeat(24), filterCode("A".repeat(40)))
    }

    @Test fun aCodeIsCompleteInAnyCaseWithSpacesOrHyphens() {
        assertTrue(codeIsComplete(code))
        assertTrue(codeIsComplete("k7qm 2xb9 4hnc 6t5w"))
        assertTrue(codeIsComplete("k7qm2xb94hnc6t5w"))
        assertFalse(codeIsComplete("K7QM-2XB9-4HNC-6T5"))
        assertFalse(codeIsComplete(""))
    }

    @Test fun confusableCharactersReadAsInTheSharingFile() {
        val plain = "1Z0A-2B3C-4D5E-6F7G"
        val typed = "IZOA-2B3C-4D5E-6F7G"
        assertTrue(codeIsComplete(typed))
        assertArrayEquals(Crockford.decode80(plain), Crockford.decode80(typed))
        assertNotNull(Crockford.decode80("LLOO2B3C4D5E6F7G"))
        assertNull(Crockford.decode80("U" + "A".repeat(15)))
    }

    @Test fun typingKeepsOnlyTheAllowedCharacters() {
        var value by mutableStateOf("")
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        rule.onNode(hasSetTextAction()).performTextInput("k7/qm 2x.b")
        rule.waitForIdle()
        assertEquals("k7qm 2xb", value)
    }

    @Test fun pasteFillsTheFieldWithTheClipboardText() {
        var value by mutableStateOf("")
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("", code))
        rule.setContent { MaterialTheme { CodeField(value = value, onValueChange = { value = it }, label = "Code") } }
        rule.onNodeWithText(context.getString(app.grocerylist.R.string.code_paste)).performClick()
        rule.waitForIdle()
        assertEquals(code, value)
    }
}
