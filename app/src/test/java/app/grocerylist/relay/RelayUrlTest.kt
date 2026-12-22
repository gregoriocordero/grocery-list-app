package app.grocerylist.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RelayUrlTest {
    @Test fun releaseBuildOnlyBuildsWss() {
        assertEquals("wss://relay.damus.io/", RelayAddress.url("relay.damus.io", debug = false))
        assertEquals("wss://nos.lol/", RelayAddress.url("NOS.LOL", debug = false))
        for (host in listOf("10.0.2.2", "127.0.0.1", "localhost", "8.8.8.8", "[::1]", "a.example.com/path", "u@a.example.com", "a.example.com:8080", "", "a_b.example.com")) {
            assertNull(host, RelayAddress.url(host, debug = false))
        }
        assertNull(RelayAddress.url("10.0.2.2", port = 10000, debug = false))
        assertNull(RelayAddress.url("a.example.com", port = 8080, debug = false))
    }

    @Test fun debugBuildAllowsWsOnlyToTheLocalHosts() {
        assertEquals("ws://10.0.2.2:9000/", RelayAddress.url("10.0.2.2", port = 9000, debug = true))
        assertEquals("ws://127.0.0.1:9000/", RelayAddress.url("127.0.0.1", port = 9000, debug = true))
        assertEquals("ws://localhost:9000/", RelayAddress.url("localhost", port = 9000, debug = true))
        assertNull(RelayAddress.url("192.168.1.10", port = 9000, debug = true))
        assertNull(RelayAddress.url("example.com", port = 9000, debug = true))
        assertEquals("wss://relay.damus.io/", RelayAddress.url("relay.damus.io", debug = true))
        assertNull(RelayAddress.url("10.0.2.2", port = 443, debug = true))
    }

    @Test fun debugConnectionsToTheFourInvalidNamesGoToTheEmulatorRelays() {
        listOf("relay-a.invalid", "relay-b.invalid", "relay-c.invalid", "relay-d.invalid").forEachIndexed { i, n ->
            val url = RelayAddress.url(n, debug = true)!!
            assertEquals("the name stays in lists, links and reports", "wss://$n/", url)
            assertEquals("http://10.0.2.2:${9001 + i}/", RelayAddress.httpUrl(url, debug = true))
        }
        assertEquals("https://relay-e.invalid/", RelayAddress.httpUrl("wss://relay-e.invalid/", debug = true))
    }

    @Test fun releaseBuildDoesNotKnowTheEmulatorRelays() {
        for (n in listOf("relay-a.invalid", "relay-b.invalid", "relay-c.invalid", "relay-d.invalid")) {
            assertEquals("https://$n/", RelayAddress.httpUrl("wss://$n/", debug = false))
        }
        for (port in 9001..9004) assertFalse(RelayAddress.accepts("ws://10.0.2.2:$port/", debug = false))
        assertNull(RelayAddress.url("10.0.2.2", port = 9001, debug = false))
    }

    @Test fun parseFrameShapes() {
        assertEquals(Frame.Ok("ab", true, ""), parseFrame("[\"OK\",\"ab\",true,\"\"]"))
        assertEquals(Frame.Eose("s"), parseFrame("[\"EOSE\",\"s\"]"))
        assertEquals(Frame.Closed("s", "x: y"), parseFrame("[\"CLOSED\",\"s\",\"x: y\"]"))
        assertEquals(Frame.Notice("hi"), parseFrame("[\"NOTICE\",\"hi\"]"))
        assertEquals(Frame.Other, parseFrame("[\"AUTH\",\"challenge\"]"))
        assertEquals(Frame.Broken, parseFrame("[\"OK\",\"ab\",\"yes\"]"))
        assertEquals(Frame.Broken, parseFrame("[\"EOSE\"]"))
        assertEquals(Frame.Broken, parseFrame("[\"EVENT\",\"s\",[]]"))
        assertEquals(Frame.Broken, parseFrame("[\"EOSE\",\"s\"] junk"))
        assertEquals(Frame.Broken, parseFrame("not json"))
        assertEquals(Frame.Broken, parseFrame("[".repeat(100_000)))
        assertEquals(Frame.Event("s", null), parseFrame("[\"EVENT\",\"s\",{}]"))
        assertTrue(parseFrame("[\"EVENT\",\"s\",{\"id\":1}]") is Frame.Event)
    }

    @Test fun acceptsOnlyAUrlThatTheBuilderMakesUnchanged() {
        assertTrue(RelayAddress.accepts("wss://relay.damus.io/", debug = false))
        assertFalse(RelayAddress.accepts("wss://relay.damus.io:443/", debug = false))
        assertFalse(RelayAddress.accepts("wss://relay.damus.io/path", debug = false))
        assertFalse(RelayAddress.accepts("ws://relay.damus.io/", debug = false))
        assertFalse(RelayAddress.accepts("https://relay.damus.io/", debug = false))
        assertFalse(RelayAddress.accepts("wss://8.8.8.8/", debug = false))
        assertTrue(RelayAddress.accepts("ws://127.0.0.1:9000/", debug = true))
        assertFalse(RelayAddress.accepts("ws://127.0.0.1:443/", debug = true))
        assertFalse(RelayAddress.accepts("ws://[::1]:9000/", debug = true))
    }

    @Test fun safeTextIsShortAndPlain() {
        val s = safeText("bad\nthing\u0007" + "x".repeat(500))
        assertEquals(200, s.length)
        assertTrue(s.none { it < ' ' })
    }
}
