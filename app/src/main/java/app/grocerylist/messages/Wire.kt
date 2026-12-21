package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nostr
import org.json.JSONArray
import org.json.JSONObject

/** Strict readers for the JSON inside encrypted messages. Every reader returns null, never throws. */
internal object Wire {
    /** A stranger can send 10,000 levels: nesting above this is refused before org.json recurses (StackOverflowError). */
    private const val MAX_DEPTH = 6

    fun parse(text: String, keys: Set<String>): JSONObject? {
        if (Nostr.tooDeep(text, MAX_DEPTH)) return null
        return try {
            JSONObject(text).takeIf { exactKeys(it, keys) }
        } catch (e: Exception) {
            null
        }
    }

    fun parseArray(text: String): JSONArray? {
        if (Nostr.tooDeep(text, MAX_DEPTH)) return null
        return try {
            JSONArray(text)
        } catch (e: Exception) {
            null
        }
    }

    fun exactKeys(o: JSONObject, keys: Set<String>): Boolean =
        o.length() == keys.size && o.keys().asSequence().all { it in keys }

    /** A 32-byte key in lower-case hex. */
    fun key(o: JSONObject, name: String): ByteArray? = hex(o.opt(name), 64)

    fun hex(v: Any?, chars: Int): ByteArray? =
        (v as? String)?.takeIf { it.length == chars }?.let { Hex.decode(it) }

    fun text(o: JSONObject, name: String): String? = o.opt(name) as? String

    /** A 32-byte value in base64url without padding (43 characters), canonical. */
    fun key43(o: JSONObject, name: String): ByteArray? =
        text(o, name)?.takeIf { it.length == 43 }?.let { Base64Text.decodeUrl(it) }?.takeIf { it.size == 32 }

    /** A whole number from 0 to 2^53, as org.json gives it (Int or Long). */
    fun number(o: JSONObject, name: String): Long? = when (val v = o.opt(name)) {
        is Int -> v.toLong().takeIf { it >= 0 }
        is Long -> v.takeIf { it in 0..Limits.MAX_INTEGER }
        else -> null
    }

    fun array(o: JSONObject, name: String): JSONArray? = o.opt(name) as? JSONArray

    /** Row i of an array, or null: no getJSONArray, which throws a checked JSONException. */
    fun row(a: JSONArray, i: Int): JSONArray? = a.opt(i) as? JSONArray

    fun strings(a: JSONArray): List<String>? {
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) out.add(a.opt(i) as? String ?: return null)
        return out
    }

    /** 22 base64url characters for 16 bytes, canonical. */
    fun token16(s: String?): ByteArray? = s?.takeIf { it.length == 22 }?.let { Base64Text.decodeUrl(it) }?.takeIf { it.size == 16 }
}
