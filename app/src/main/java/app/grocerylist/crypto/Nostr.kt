package app.grocerylist.crypto

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.SecureRandom

/** Nostr kind of every grocery event (addressable range). Not in the NIPs kinds registry or any NIP on 2026-12-20. */
const val GROCERY_KIND = 33217

/** A NIP-01 event as received. [Nostr.verify] decides whether the id and signature are right. */
data class NostrEvent(
    val id: String,
    val pubkey: String,
    val createdAt: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val sig: String,
)

object Nostr {
    private const val MAX_JSON = 262_144
    private const val MAX_DEPTH = 3
    private const val MAX_TIME = 9_007_199_254_740_992L
    private const val HEX = "0123456789abcdef"
    private val KEYS = listOf("id", "pubkey", "created_at", "kind", "tags", "content", "sig")

    /**
     * NIP-01 serialisation: the input of the id. Escapes only \" \\ \n \r \t \b \f, as NIP-01 lists them,
     * and other control characters as \u00xx, as JSON.stringify does. No space, no escape for any other character.
     * ListCodec escapes every control character as \u00xx, so the two codecs differ on \n, \r, \t, \b and \f.
     */
    fun serialize(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): String {
        val sb = StringBuilder()
        sb.append("[0,").append(jsonString(pubkey)).append(',').append(createdAt).append(',').append(kind).append(",[")
        for ((i, tag) in tags.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[')
            for ((j, value) in tag.withIndex()) {
                if (j > 0) sb.append(',')
                sb.append(jsonString(value))
            }
            sb.append(']')
        }
        sb.append("],").append(jsonString(content)).append(']')
        return sb.toString()
    }

    fun id(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): ByteArray =
        Hashing.sha256(serialize(pubkey, createdAt, kind, tags, content).toByteArray(Charsets.UTF_8))

    /** A signed event. The pubkey comes from [secret]. */
    fun sign(
        secret: SecretKey,
        createdAt: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String,
        random: SecureRandom = SecureRandom(),
    ): NostrEvent {
        val pubkey = Hex.encode(Schnorr.publicKey(secret))
        val id = id(pubkey, createdAt, kind, tags, content)
        return NostrEvent(
            id = Hex.encode(id),
            pubkey = pubkey,
            createdAt = createdAt,
            kind = kind,
            tags = tags,
            content = content,
            sig = Hex.encode(Schnorr.sign(id, secret, random)),
        )
    }

    /** True only if the id is the hash of the fields and the signature is valid for the pubkey. Never throws. */
    fun verify(e: NostrEvent): Boolean = try {
        if (e.createdAt !in 0..MAX_TIME || e.kind !in 0..65535) {
            false
        } else {
            val pub = Hex.decode(e.pubkey)
            val sig = Hex.decode(e.sig)
            val id = id(e.pubkey, e.createdAt, e.kind, e.tags, e.content)
            pub != null && sig != null && e.id == Hex.encode(id) && Schnorr.verify(id, pub, sig)
        }
    } catch (ex: Exception) {
        false
    }

    fun toJson(e: NostrEvent): String = JSONObject()
        .put("id", e.id)
        .put("pubkey", e.pubkey)
        .put("created_at", e.createdAt)
        .put("kind", e.kind)
        .put("tags", JSONArray(e.tags.map { JSONArray(it) }))
        .put("content", e.content)
        .put("sig", e.sig)
        .toString()

    /**
     * Strict parse: the seven fields must be present with typed values and hex of the right length.
     * Other keys are ignored: the signature covers only the seven. Null for anything else; never throws.
     */
    fun fromJson(text: String): NostrEvent? = try {
        if (text.length > MAX_JSON || tooDeep(text, MAX_DEPTH)) {
            null
        } else {
            val tokener = JSONTokener(text)
            val value = tokener.nextValue()
            // org.json stops at the end of the first value; anything but white space after it is refused
            if (value !is JSONObject || tokener.nextClean() != '\u0000') null else fromJsonObject(value)
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The event object already parsed, e.g. the third item of ["EVENT", sub, {...}]. The caller checks the
     * text size and [tooDeep] (depth 4 for that frame) first. Null for anything else; never throws.
     */
    fun fromJsonObject(o: JSONObject): NostrEvent? = try {
        parse(o)
    } catch (e: Exception) {
        null
    }

    private fun parse(o: JSONObject): NostrEvent? {
        if (KEYS.any { !o.has(it) }) return null
        val tagsJson = o.opt("tags") as? JSONArray ?: return null
        val tags = ArrayList<List<String>>(tagsJson.length())
        for (i in 0 until tagsJson.length()) {
            val tagJson = tagsJson.opt(i) as? JSONArray ?: return null
            val tag = ArrayList<String>(tagJson.length())
            for (j in 0 until tagJson.length()) tag.add(tagJson.opt(j) as? String ?: return null)
            tags.add(tag)
        }
        val createdAt = integer(o.opt("created_at")) ?: return null
        val kind = integer(o.opt("kind")) ?: return null
        if (createdAt !in 0..MAX_TIME || kind !in 0..65535) return null
        return NostrEvent(
            id = hex(o.opt("id"), 64) ?: return null,
            pubkey = hex(o.opt("pubkey"), 64) ?: return null,
            createdAt = createdAt,
            kind = kind.toInt(),
            tags = tags,
            content = o.opt("content") as? String ?: return null,
            sig = hex(o.opt("sig"), 128) ?: return null,
        )
    }

    private fun integer(v: Any?): Long? = when (v) {
        is Int -> v.toLong()
        is Long -> v
        else -> null
    }

    private fun hex(v: Any?, length: Int): String? =
        (v as? String)?.takeIf { it.length == length && Hex.decode(it) != null }

    /** Nesting deeper than [maxDepth] is refused before org.json recurses. An event is depth 3, a relay frame ["EVENT", sub, {...}] is 4. */
    fun tooDeep(text: String, maxDepth: Int): Boolean {
        var depth = 0
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '[', '{' -> if (++depth > maxDepth) return true
                    ']', '}' -> depth--
                }
            }
            i++
        }
        return false
    }

    private fun jsonString(s: String): String {
        require(String(s.toByteArray(Charsets.UTF_8), Charsets.UTF_8) == s) { "lone surrogate" }
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') {
                    sb.append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.append('"').toString()
    }
}
