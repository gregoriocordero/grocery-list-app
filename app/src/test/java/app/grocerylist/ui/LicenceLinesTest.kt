package app.grocerylist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LicenceLinesTest {
    @Test
    fun `a line that starts with a non-space character joins the line before it`() {
        assertEquals("Use the work freely", unwrapLines("Use the work\nfreely"))
    }

    @Test
    fun `blank lines and indented lines stay as they are`() {
        assertEquals("one\n\ntwo", unwrapLines("one\n\ntwo"))
        assertEquals("one\n   indented", unwrapLines("one\n   indented"))
    }

    @Test
    fun `a joined line can join again, and an indented line is joined to the line after it`() {
        assertEquals("one two\n   indented three", unwrapLines("one\ntwo\n   indented\nthree"))
    }

    @Test
    fun `a blank line before a text is not joined to it`() {
        assertEquals("\nfoo", unwrapLines("\nfoo"))
    }
}
