package app.grocerylist.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The "one person only" flag of an invitation (spec B2.7): codec form, merge rule. */
@RunWith(RobolectricTestRunner::class)
class InvitationFlagTest {
    private fun empty() = Lists.empty()
    private val secret = "Zz9_-aB0cD1eF2gH3iJ4kA"

    private fun with(inv: Invitation) = empty().copy(invitations = mapOf(inv.id to inv))

    @Test
    fun codecWritesTheFlagAsLastKeyOfTheInvitation() {
        val text = String(ListCodec.encode(with(Invitation("NVT00001", secret, 1798000000L, false, true))), Charsets.UTF_8)
        assertTrue(text.contains("\"inv\":{\"NVT00001\":{\"s\":\"$secret\",\"t\":1798000000,\"c\":false,\"o\":true}}"))
    }

    @Test
    fun codecRoundTripKeepsTheFlag() {
        val state = with(Invitation("NVT00001", secret, 1798000000L, true, true))
        val d = ListCodec.decode(ListCodec.encode(state))
        val decoded = (d as? Decoded.Ok)?.state ?: throw AssertionError(d.toString())
        assertEquals(state, decoded)
    }

    @Test
    fun mergeTakesTrueWhenTwoRecordsDiffer() {
        val off = with(Invitation("NVT00001", secret, 1798000000L, false, false))
        val on = with(Invitation("NVT00001", secret, 1798000000L, false, true))
        assertEquals(on.invitations, merge(off, on).invitations)
        assertEquals(on.invitations, merge(on, off).invitations)
    }
}
