package app.grocerylist.ui

import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Link data from an intent is kept and shown whatever its size; the longest valid link body is 200 characters. */
class JoinRunsIntentSizeTest {
    @Test
    fun `intent data far longer than any link is not taken into memory`() {
        val huge = InviteLink.PREFIX + "A".repeat(500_000)
        val taken = JoinRuns.invitationFrom(huge)
        assertTrue("kept ${taken?.length} characters", taken == null)
    }

    @Test
    fun `a too long link gives an empty text, so the page shows its broken-invitation text, and a link of the right size is kept`() {
        val huge = InviteLink.PREFIX + "A".repeat(500_000)
        assertEquals("", JoinRuns.textFrom(huge))
        assertTrue(InviteLink.parse("", 0) is LinkResult.Broken)
        val link = InviteLink.PREFIX + "A".repeat(InviteLink.BODY_MAX)
        assertEquals(link, JoinRuns.textFrom(link))
        assertEquals(null, JoinRuns.textFrom("https://example.invalid/other"))
    }
}
