package app.grocerylist.crypto

import java.util.Base64

/** Lower-case hex only. [decode] gives null for anything else. */
object Hex {
    private const val DIGITS = "0123456789abcdef"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            out.append(DIGITS[v shr 4]).append(DIGITS[v and 15])
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            val hi = DIGITS.indexOf(text[2 * i])
            val lo = DIGITS.indexOf(text[2 * i + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}

/** Base64 that is accepted only in its canonical form: decode, encode again, compare. */
object Base64Text {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /** Standard alphabet, with padding. */
    fun decode(text: String): ByteArray? = strict(text, Base64.getDecoder()) { encode(it) }

    /** URL-safe alphabet, no padding. */
    fun encodeUrl(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decodeUrl(text: String): ByteArray? = strict(text, Base64.getUrlDecoder()) { encodeUrl(it) }

    private fun strict(text: String, decoder: Base64.Decoder, canonical: (ByteArray) -> String): ByteArray? =
        try {
            val bytes = decoder.decode(text)
            if (canonical(bytes) == text) bytes else null
        } catch (e: IllegalArgumentException) {
            null
        }
}

/** Crockford base32 of 80 bits: 16 characters, in four groups of four when shown. */
object Crockford {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun encode80(bytes: ByteArray): String {
        require(bytes.size == 10)
        val out = StringBuilder(16)
        var acc = 0
        var bits = 0
        for (b in bytes) {
            acc = (acc shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.append(ALPHABET[(acc shr bits) and 31])
            }
            acc = acc and ((1 shl bits) - 1)
        }
        return out.toString()
    }

    /** Typed input: case does not matter, spaces and hyphens are dropped, O reads 0, I and L read 1. Null if not a code. */
    fun decode80(typed: String): ByteArray? {
        val text = typed.uppercase().filter { it != ' ' && it != '-' }.map {
            when (it) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> it
            }
        }.joinToString("")
        if (text.length != 16 || text.any { ALPHABET.indexOf(it) < 0 }) return null
        val out = ByteArray(10)
        var acc = 0
        var bits = 0
        var n = 0
        for (c in text) {
            acc = (acc shl 5) or ALPHABET.indexOf(c)
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out[n++] = (acc shr bits).toByte()
                acc = acc and ((1 shl bits) - 1)
            }
        }
        return out
    }

    /** "XXXX-XXXX-XXXX-XXXX" */
    fun group(code16: String): String = code16.chunked(4).joinToString("-")
}
