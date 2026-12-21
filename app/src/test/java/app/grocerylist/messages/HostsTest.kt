package app.grocerylist.messages

import app.grocerylist.shared.Field
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

@RunWith(RobolectricTestRunner::class)
class HostsTest {
    /** Test oracle only: the rule as written in ListCodec (its private HOST line), to compare with the app's reading of it. */
    private val oracle = Regex("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?")

    @Test
    fun relayHosts() {
        for (h in listOf("nos.lol", "relay.damus.io", "a-b.example.co", "x1.y2.example")) assertTrue(h, Hosts.isRelayHost(h))
        for (h in listOf(
            "https://nos.lol", "nos.lol:443", "nos.lol/x", "user@nos.lol", "1.2.3.4", "2001:db8::1", "[::1]",
            "nos", "Nos.lol", "nos..lol", "-nos.lol", "nos-.lol", "nos.lo_l", "nos.lol.", "", "a".repeat(64) + ".lol",
            "nos.lol?x", "nos.lol#x", " nos.lol", "nos.lol ",
        )) assertFalse(h, Hosts.isRelayHost(h))
    }

    @Test
    fun relayRuleAgreesWithListCodecOnTwoHundredHosts() {
        val rnd = Random(7)
        val pieces = listOf("nos", "lol", "relay", "damus", "io", "a", "Z", "0", "-", "_", "x".repeat(63), "x".repeat(64), "1", "2.3", ":", "/", "@", "é", "\"", "\\", " ", "")
        val hosts = ArrayList<String>()
        hosts += listOf("nos.lol", "1.2.3.4", "a".repeat(253), "a".repeat(63) + ".lol", "nos.lol\n", "\u0000.lol")
        while (hosts.size < 200) {
            val n = 1 + rnd.nextInt(4)
            hosts += (0 until n).joinToString(if (rnd.nextInt(5) == 0) "" else ".") { pieces[rnd.nextInt(pieces.size)] }
        }
        assertEquals(200, hosts.size)
        for (h in hosts) {
            val inCodec = listCodecAccepts(h)
            assertEquals("oracle <$h>", h.length <= 253 && oracle.matches(h), inCodec)
            assertEquals("app <$h>", inCodec, Hosts.isRelayHost(h))
        }
    }

    /** A state with only this host, decoded by ListCodec. */
    private fun listCodecAccepts(h: String): Boolean = try {
        val zero = "0".repeat(64)
        val st = ListState(
            id = "AAAAAAAAAAAAAAAAAAAAAA", hi = 0, name = Field(Stamp(0, zero), "x"), creatorName = Field(Stamp(0, zero), null),
            categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = emptySet(), invitations = emptyMap(),
            relays = setOf(h),
        )
        ListCodec.decode(ListCodec.encode(st)).let { it is app.grocerylist.shared.Decoded.Ok }
    } catch (e: RuntimeException) {
        false
    }

    @Test
    fun linkHostsFollowJoinPage() {
        assertTrue(Hosts.isLinkHost("Relay.Damus.IO"))
        assertTrue(Hosts.isLinkHost("xn--bcher-kva.example"))
        assertTrue(Hosts.isLinkHost("-a.example.com"))
        assertFalse(Hosts.isLinkHost("1.2.3.4"))
        assertFalse(Hosts.isLinkHost("nos.lol_x"))
    }
}
