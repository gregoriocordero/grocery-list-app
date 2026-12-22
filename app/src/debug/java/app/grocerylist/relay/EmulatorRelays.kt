package app.grocerylist.relay

/**
 * Debug build only (the release APK has an empty twin in src/release): the emulator host, and the four default names of the debug build
 * that lead to the test relays on this computer (two emulators, see RelayServeTest). Only the connection knows this: lists, links and reports keep the relay name.
 */
internal object EmulatorRelays {
    /** Hosts that may be reached with ws:// and any port. */
    val cleartextHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")
    /** The four default names of the debug build; they lead to the test relays through [httpUrl]. */
    val defaultHosts = listOf("relay-a.invalid", "relay-b.invalid", "relay-c.invalid", "relay-d.invalid")
    private val ports = defaultHosts.zip(listOf(9001, 9002, 9003, 9004)).toMap()

    fun httpUrl(name: String): String? = ports[name]?.let { "http://10.0.2.2:$it/" }
}
