package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Crockford
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class InviteLinkTest {
    private val listId = Fixture.listId(Fixture.key(1))
    private val j = Fixture.joinKey(3)
    private val expiry = Fixture.NOW + 48 * 3600
    private val hosts = listOf("relay.damus.io", "nos.lol")

    private fun ok(text: String, now: Long = Fixture.NOW): Link =
        (InviteLink.parse(text, now) as LinkResult.Ok).link

    @Test
    fun roundTrip() {
        val text = InviteLink.make(listId, j, expiry, hosts)
        val link = ok(text)
        assertArrayEquals(listId, link.listId16)
        assertArrayEquals(j, link.joinKey)
        assertEquals(expiry, link.expiry)
        assertEquals(hosts, link.hosts)
    }

    @Test
    fun oneHostIsWrittenTwiceAndReadOnce() {
        val text = InviteLink.make(listId, j, expiry, listOf("nos.lol"))
        assertTrue(text.endsWith(".nos.lol_nos.lol"))
        assertEquals(listOf("nos.lol"), ok(text).hosts)
    }

    @Test
    fun aSingleHostWithoutTheSeparatorIsBroken() {
        val good = InviteLink.make(listId, j, expiry, hosts)
        assertEquals(LinkResult.Broken, InviteLink.parse(good.replace("relay.damus.io_nos.lol", "relay.damus.io"), Fixture.NOW))
    }

    @Test
    fun expiryEdges() {
        val text = InviteLink.make(listId, j, expiry, hosts)
        assertTrue(InviteLink.parse(text, expiry - 1) is LinkResult.Ok)
        assertEquals(LinkResult.Expired, InviteLink.parse(text, expiry))
        assertEquals(LinkResult.Expired, InviteLink.parse(text, expiry + 1))
    }

    @Test
    fun linkLengthWithTwoHosts() {
        // B2.1: 117 bytes with two relay hosts, the https prefix included
        assertEquals(117, InviteLink.make(listId, j, expiry, listOf("relay.damus.io", "nos.lol")).length)
    }

    @Test
    fun listCodeIsFirstEightCharacters() {
        val code = InviteLink.listCode(listId)
        assertEquals(8, code.length)
        assertEquals(Crockford.encode80(listId.copyOf(10)).substring(0, 8), code)
    }

    @Test
    fun newerVersionIsSaid() {
        val text = InviteLink.make(listId, j, expiry, hosts).replace("#v1.", "#v2.")
        assertEquals(LinkResult.NewerVersion(2), InviteLink.parse(text, Fixture.NOW))
    }

    @Test
    fun brokenLinks() {
        val good = InviteLink.make(listId, j, expiry, hosts)
        val bad = listOf(
            good.replace("https://", "http://"),
            good.replace("gregoriocordero.github.io/join", "example.com/join"),
            good.replace("nos.lol", "nos.lol!"),
            good.replace("nos.lol", "nos.lol_a.example.com_b.example.com"),
            good.replace("relay.damus.io_nos.lol", "relay.damus.io"),
            good.replace("nos.lol", "1.2.3.4"),
            good.replace("nos.lol", "nos.lol_relay.example.com_x.example.org"),
            good.replace("nos.lol", "nos.lol:443"),
            good.replace("nos.lol", "nos.lol/path"),
            good.replace("nos.lol", "user@nos.lol"),
            good.replace("nos.lol", "localhost"),
            good.replace("v1.", "v0."),
            good.replace(".", "_").replace("#v1_", "#v1."),
            "https://gregoriocordero.github.io/join#",
            "https://gregoriocordero.github.io/join#v1.short.short.AAAAAA.nos.lol",
            // last character of the list id must end in A, Q, g or w
            good.replaceFirst(Regex("v1\\.([A-Za-z0-9_-]{21})."), "v1.$1B"),
        )
        for (text in bad) assertEquals(text, LinkResult.Broken, InviteLink.parse(text, Fixture.NOW))
    }

    @Test
    fun hostsAreLowerCased() {
        val text = InviteLink.make(listId, j, expiry, hosts).replace("relay.damus.io", "Relay.Damus.IO")
        assertEquals(listOf("relay.damus.io", "nos.lol"), ok(text).hosts)
    }

    @Test
    fun toStringDoesNotShowTheSecret() {
        val s = ok(InviteLink.make(listId, j, expiry, hosts)).toString()
        assertFalse(s.contains(Base64Text.encodeUrl(j)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun makeRefusesThreeHosts() {
        InviteLink.make(listId, j, expiry, listOf("a.example.com", "b.example.com", "c.example.com"))
    }
}
