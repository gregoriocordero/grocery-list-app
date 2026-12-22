package app.grocerylist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CutWholeTest {
    @Test
    fun `a name is cut before an emoji that does not fit whole`() {
        assertEquals("abc", cutWhole("abc", 4))
        assertEquals("abcd", cutWhole("abcde", 4))
        assertEquals("abc", cutWhole("abc\uD83C\uDF4E", 4))
        // A flag is two code points.
        assertEquals("ab", cutWhole("ab\uD83C\uDDEE\uD83C\uDDF9", 4))
        assertEquals("ab\uD83C\uDF4E", cutWhole("ab\uD83C\uDF4Exx", 4))
    }
}
