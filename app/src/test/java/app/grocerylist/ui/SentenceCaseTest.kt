package app.grocerylist.ui

import app.grocerylist.ui.components.sentenceCase
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class SentenceCaseTest {
    @Test
    fun `a name in capital letters becomes a sentence`() {
        assertEquals("Cereali e derivati", sentenceCase("CEREALI E DERIVATI", Locale.ITALIAN))
        assertEquals("Dairy and eggs", sentenceCase("DAIRY AND EGGS", Locale.ENGLISH))
        assertEquals("Già pronto", sentenceCase("GIÀ PRONTO", Locale.ITALIAN))
    }

    @Test
    fun `a name with lower case letters stays as typed`() {
        assertEquals("USB cables", sentenceCase("USB cables", Locale.ENGLISH))
        assertEquals("iPhone case", sentenceCase("iPhone case", Locale.ENGLISH))
        assertEquals("Frozen food", sentenceCase("Frozen food", Locale.ENGLISH))
        assertEquals("pet food", sentenceCase("pet food", Locale.ENGLISH))
    }

    @Test
    fun `digits and empty text stay`() {
        assertEquals("2024", sentenceCase("2024", Locale.ENGLISH))
        assertEquals("", sentenceCase("", Locale.ENGLISH))
    }
}
