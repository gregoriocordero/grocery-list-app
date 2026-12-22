package app.grocerylist.relay

import app.grocerylist.BuildConfig

/** The relay hosts a phone starts with. The debug build uses only reserved .invalid names, never a real relay. */
object DefaultRelays {
    private val RELEASE = listOf("relay.damus.io", "nos.lol", "relay.primal.net", "nostr.bitcoiner.social")

    fun hosts(debug: Boolean = BuildConfig.DEBUG): List<String> = if (debug) EmulatorRelays.defaultHosts else RELEASE
}
