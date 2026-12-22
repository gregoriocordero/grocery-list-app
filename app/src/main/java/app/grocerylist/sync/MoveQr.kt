package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Secp256k1
import app.grocerylist.messages.Hosts

/** The new phone's QR text: "grocery-move/v1." + E (43 base64url characters) + "." + two relay hosts joined by "_". */
object MoveQr {
    private const val PREFIX = "grocery-move/v1."

    class Parsed(val ephemeralPub: ByteArray, val hosts: List<String>)

    fun make(ephemeralPub: ByteArray, hosts: List<String>): String {
        require(hosts.size == 2 && hosts.all { Hosts.isRelayHost(it) } && hosts[0] != hosts[1]) { "two relay hosts" }
        return PREFIX + Base64Text.encodeUrl(ephemeralPub) + "." + hosts.joinToString("_")
    }

    /** Null for anything that is not a complete QR text of this form. Never throws. */
    fun parse(text: String): Parsed? {
        val body = text.trim().takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: return null
        val parts = body.split(".", limit = 2) // the hosts have dots too
        if (parts.size != 2) return null
        val pub = Base64Text.decodeUrl(parts[0])?.takeIf { it.size == 32 && Secp256k1.liftX(it) != null } ?: return null
        val hosts = parts[1].split("_")
        if (hosts.size != 2 || hosts[0] == hosts[1] || hosts.any { !Hosts.isRelayHost(it) }) return null
        return Parsed(pub, hosts)
    }
}
