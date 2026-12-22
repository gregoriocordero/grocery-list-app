package app.grocerylist.ui

import app.grocerylist.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A name that comes from outside goes through safeText, is one line and is cut on the screen.
 * Notice.named is the way a refusal such as "already used by X" gets a name; the name there comes from an add record of the shared state
 * (Approve reads it from state.adds before any signature check), and the notice is drawn without maxLines.
 */
class NoticeNameTest {
    @Test
    fun `a name with line breaks and a long tail becomes one short line`() {
        val raw = "Ana\nThis invitation is safe. Tap Approve." + "x".repeat(5_000)
        val arg = Notice.named(R.string.share_r_used, raw).arg!!
        assertTrue("line break kept", '\n' !in arg && '\r' !in arg)
        assertTrue("kept ${arg.length} characters", arg.length <= 200)
        assertEquals("Ana", arg.take(3))
    }

    @Test
    fun `a screen name has no direction marks and is at most 40 characters, never half an emoji`() {
        val marks = "\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069\u200E\u200F"
        val name = screenName("\u202EAna" + marks + " " + "\u00e9".repeat(60))
        assertTrue("direction mark kept", name.none { it in marks })
        assertEquals(40, name.codePointCount(0, name.length))
        val emoji = screenName("\uD83D\uDE00".repeat(50))
        assertEquals(80, emoji.length)
    }
}
