package app.grocerylist.relay

import app.grocerylist.BuildConfig
import java.util.Locale

/**
 * The URL a relay is reached at. Release builds only build wss:// to a DNS name on port 443.
 * Debug builds also build ws:// to the emulator host and loopback, with any port (cleartext is allowed for those hosts only).
 */
object RelayAddress {
    private val DNS_NAME = Regex("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

    /** Null when the host or port is not allowed. [debug] is a parameter so that tests can check the release rule. */
    fun url(host: String, port: Int = 443, debug: Boolean = BuildConfig.DEBUG): String? {
        val h = host.lowercase(Locale.ROOT)
        return when {
            debug && h in EmulatorRelays.cleartextHosts && port != 443 && port in 1..65535 -> "ws://$h:$port/"
            port == 443 && DNS_NAME.matches(h) -> "wss://$h/"
            else -> null
        }
    }

    /** True only for a URL that [url] builds unchanged from its own host and port. */
    fun accepts(wsUrl: String, debug: Boolean = BuildConfig.DEBUG): Boolean {
        val m = WS_URL.matchEntire(wsUrl) ?: return false
        val port = m.groupValues[2].ifEmpty { "443" }.toIntOrNull() ?: return false
        return url(m.groupValues[1], port, debug) == wsUrl
    }

    private val WS_URL = Regex("^wss?://([^/:]+)(?::(\\d{1,5}))?/$")

    /** OkHttp takes http(s) URLs for WebSockets: the scheme is only renamed, the host and port stay (but see [EmulatorRelays], debug builds only). */
    internal fun httpUrl(wsUrl: String, debug: Boolean = BuildConfig.DEBUG): String =
        (if (debug) EmulatorRelays.httpUrl(wsUrl.removePrefix("wss://").removeSuffix("/")) else null) ?: wsUrl.replaceFirst("ws", "http")
}
