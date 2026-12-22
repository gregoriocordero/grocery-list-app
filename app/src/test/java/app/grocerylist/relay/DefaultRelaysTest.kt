package app.grocerylist.relay

import app.grocerylist.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultRelaysTest {
    @Test fun releaseHostsAreTheFourOfSpec() {
        assertEquals(listOf("relay.damus.io", "nos.lol", "relay.primal.net", "nostr.bitcoiner.social"), DefaultRelays.hosts(debug = false))
    }

    @Test fun debugHostsAreInventedAndEndInInvalid() {
        val debug = DefaultRelays.hosts(debug = true)
        assertEquals(4, debug.size)
        for (h in debug) {
            assertTrue(h, h.endsWith(".invalid"))
            assertNotNull(h, RelayAddress.url(h, debug = false))
        }
    }

    @Test fun theDebugBuildHasNoRealAddress() {
        assertTrue(BuildConfig.DEBUG)
        val real = DefaultRelays.hosts(debug = false).toSet()
        for (h in DefaultRelays.hosts()) {
            assertTrue(h, h.endsWith(".invalid"))
            assertTrue(h, h !in real)
        }
    }
}
