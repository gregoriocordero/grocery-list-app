package app.grocerylist.relay

import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Runs test relays alone, for the emulators (ws://10.0.2.2:PORT). Skipped unless the Gradle property relay.serve is set:
 *   ./gradlew testDebugUnitTest --tests 'app.grocerylist.relay.RelayServeTest' -Prelay.serve=9001,9002,9003,9004 -Prelay.control=/some/folder
 * One port or a comma list (four relays for relay-a.invalid to relay-d.invalid, see RelayAddress). Each relay is stopped alone
 * by creating the file `stop-PORT` in the control folder, and comes back (empty, as a relay that lost its data) when the file is deleted.
 * Stop everything with Ctrl-C. Nothing else in the build runs it.
 */
@RunWith(RobolectricTestRunner::class)
class RelayServeTest {
    @Test fun serve() {
        val ports = ports(System.getProperty("relay.serve"))
        Assume.assumeTrue("set -Prelay.serve=PORT[,PORT...]", ports.isNotEmpty())
        val control = File(System.getProperty("relay.control").orEmpty().ifBlank { System.getProperty("java.io.tmpdir") + "/relay-serve" }).apply { mkdirs() }
        val running = HashMap<Int, TestRelay>()
        for (p in ports) running[p] = TestRelay().start(p)
        println("test relays on ${ports.joinToString { "ws://10.0.2.2:$it/" }}; stop one: touch ${control.path}/stop-PORT")
        while (true) {
            for (p in ports) {
                val stopped = File(control, "stop-$p").exists()
                if (stopped && p in running) { running.remove(p)!!.close(); println("stopped $p") }
                if (!stopped && p !in running) { running[p] = TestRelay().start(p); println("started $p (empty)") }
            }
            Thread.sleep(300)
        }
    }

    companion object {
        /** The ports of a property value: "9001" or "9001,9002". Anything that is no port number is ignored. */
        fun ports(value: String?): List<Int> = value.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..65535 }
    }
}
