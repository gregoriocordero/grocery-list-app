package app.grocerylist.relay

import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Runs the test relay alone, for the emulators (ws://10.0.2.2:PORT). Skipped unless the Gradle property relay.serve is set:
 *   ./gradlew testDebugUnitTest --tests 'app.grocerylist.relay.RelayServeTest' -Prelay.serve=9000
 * Stop with Ctrl-C. Prints the URL. Nothing else in the build runs it.
 */
@RunWith(RobolectricTestRunner::class)
class RelayServeTest {
    @Test fun serve() {
        val port = System.getProperty("relay.serve")
        Assume.assumeTrue("set -Prelay.serve=PORT", !port.isNullOrBlank())
        val relay = TestRelay().start(port!!.toInt())
        println("test relay on ${relay.url} (emulators: ws://10.0.2.2:${relay.port}/)")
        Thread.sleep(Long.MAX_VALUE)
    }
}
