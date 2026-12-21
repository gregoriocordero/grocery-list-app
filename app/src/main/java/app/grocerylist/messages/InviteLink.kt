package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Crockford
import app.grocerylist.shared.isRelayHost

/** A parsed invitation link (B2.1). [joinKey] is the secret J: never printed. */
class Link(val listId16: ByteArray, val joinKey: ByteArray, val expiry: Long, val hosts: List<String>) {
    override fun toString(): String = "InviteLink(redacted)"
}

sealed interface LinkResult {
    data class Ok(val link: Link) : LinkResult
    data object Expired : LinkResult
    data class NewerVersion(val version: Long) : LinkResult
    data object Broken : LinkResult
}

object InviteLink {
    const val PREFIX = "https://gregoriocordero.github.io/join#"
    private const val BODY_MAX = 200
    private const val EXPIRY_BITS = 36
    private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val BODY = Regex("v(\\d{1,9})\\.([A-Za-z0-9_-]{22})\\.([A-Za-z0-9_-]{22})\\.([A-Za-z0-9_-]{6})\\.(.+)")
    private val VERSION = Regex("^v(\\d{1,9})\\.")

    /** The link text. Hosts: one or two relay hosts; one is written twice. Expiry in seconds since 1970. */
    fun make(listId16: ByteArray, joinKey: ByteArray, expiry: Long, hosts: List<String>): String {
        require(listId16.size == 16 && joinKey.size == 16)
        require(expiry in 0 until (1L shl EXPIRY_BITS))
        require(hosts.size in 1..2 && hosts.all { isRelayHost(it) })
        // always two hosts, as join.html requires: one relay is written twice
        val two = if (hosts.size == 1) listOf(hosts[0], hosts[0]) else hosts
        val body = "v1." + Base64Text.encodeUrl(listId16) + "." + Base64Text.encodeUrl(joinKey) + "." +
            base64Six(expiry) + "." + two.joinToString("_")
        return PREFIX + body
    }

    /** The list code: first 8 Crockford characters of the list id, shown to people. */
    fun listCode(listId16: ByteArray): String {
        require(listId16.size == 16)
        return Crockford.encode80(listId16.copyOf(10)).substring(0, 8)
    }

    /** Reads a link as join.html does: https prefix, shape, exactly two hosts (duplicates removed). Never throws. */
    fun parse(text: String, nowSeconds: Long): LinkResult {
        if (!text.startsWith(PREFIX)) return LinkResult.Broken
        val body = text.substring(PREFIX.length)
        if (body.length > BODY_MAX) return LinkResult.Broken
        val head = VERSION.find(body) ?: return LinkResult.Broken
        val version = head.groupValues[1].toLongOrNull() ?: return LinkResult.Broken
        if (version == 0L) return LinkResult.Broken
        if (version > 1L) return LinkResult.NewerVersion(version)
        val m = BODY.matchEntire(body) ?: return LinkResult.Broken
        val listId16 = Wire.token16(m.groupValues[2]) ?: return LinkResult.Broken
        val joinKey = Wire.token16(m.groupValues[3]) ?: return LinkResult.Broken
        val expiry = base64Value(m.groupValues[4]) ?: return LinkResult.Broken
        val parts = m.groupValues[5].split('_')
        if (parts.size != 2 || !parts.all { Hosts.isLinkHost(it) }) return LinkResult.Broken
        val hosts = parts.map { it.lowercase() }.distinct()
        if (nowSeconds >= expiry) return LinkResult.Expired
        return LinkResult.Ok(Link(listId16, joinKey, expiry, hosts))
    }

    private fun base64Six(value: Long): String = String(CharArray(6) { BASE64URL[((value shr (30 - 6 * it)) and 63L).toInt()] })

    private fun base64Value(s: String): Long? {
        var v = 0L
        for (c in s) {
            val i = BASE64URL.indexOf(c)
            if (i < 0) return null
            v = (v shl 6) or i.toLong()
        }
        return v
    }
}
