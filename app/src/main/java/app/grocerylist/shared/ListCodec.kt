package app.grocerylist.shared

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets.UTF_8

private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
private const val LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
private val HOST = Regex("(?:$LABEL\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?")

/** Lowercase hex of exactly [length] characters: member keys (64), signatures (128). */
fun isHex(s: String, length: Int): Boolean = s.length == length && s.all { it in '0'..'9' || it in 'a'..'f' }

/** 22 base64url characters; 16 bytes end in 2 data bits and 4 zero bits, so the last is A, Q, g or w. */
fun isToken(s: String): Boolean = s.length == 22 && s.all { it in BASE64URL } && s.last() in "AQgw"

/** A relay host name: lowercase labels, at most 253 characters, the last label starts with a letter. */
fun isRelayHost(s: String): Boolean = s.length <= 253 && HOST.matches(s)

sealed interface Decoded {
    data class Ok(val state: ListState) : Decoded
    /** A counter, hi, tally, count or buy number above 2^53, or a number that does not fit a Long. */
    data object ImpossibleCounter : Decoded
    data class Malformed(val reason: String) : Decoded
    /** Format version above 1. Nothing else is read; the app says "update the app". */
    data class NewerVersion(val version: Long) : Decoded
}

/**
 * Canonical compact UTF-8 JSON of the shared data, format version 1.
 *
 * Field: [counter,"memberKeyHex",value]; value: string, true, false, decimal integer or null.
 * Count record: [counter,"memberKeyHex",value,seen] or null when absent; seen: tallies.
 * Tallies: [["memberKeyHex",added,used],...], sorted. Other maps and sets are sorted by the unsigned
 * bytes of their keys (adds: of their text). Strings escape only `"`, `\` and characters below 0x20,
 * as \u00xx with lowercase hex; everything else is written as UTF-8.
 * List object, keys in this order:
 *   v       format version (1)
 *   id      list id, 22 base64url characters
 *   hi      highest counter
 *   name    field
 *   cn      creator name field, value null until the creator types one
 *   cats    {categoryId: {n: name, p: position, d: deleted}}, each value a field
 *   items   {itemId: {n: name, u: unit, b: to buy, q: buy number, c: category id, p: position,
 *            t: tallies, k: count record or null}}, each value except t and k a field
 *   dead    [itemId, ...] deleted items
 *   adds    [[member, name, approver, signature, invitationId], ...]
 *   inv     {invitationId: {s: secret, t: creation time in seconds, c: closed, o: one person only}}
 *   relays  ["host", ...]
 * Decoding: a nesting deeper than 8 is Malformed, checked before parsing. Integers must be Int or Long
 * (org.json gives Double for overflow and for 1e400, which is ImpossibleCounter when positive and
 * Malformed when negative). Unknown keys are Malformed in version 1. A version above 1 gives
 * NewerVersion. The input must equal the encoding of the decoded state byte for byte, else Malformed.
 * Invitation: the map key is the id; the id field is not written.
 * Not checked here, by design: `closed` only goes from false to true (the merge keeps the true);
 * the caps of 8 members and 8 relays are checked where something is added, because two phones can add at once;
 * `hi` must not be below a counter, and an item cannot be live and deleted at once (both Malformed):
 * honest phones never write either, and merge(a, a) == a needs both.
 * Adds are sorted by their serialised JSON. encode throws IllegalArgumentException on a lone surrogate.
 * Every integer follows the 2^53 rule: counters, hi, tallies, count values, buy numbers and times.
 */
object ListCodec {
    private const val VERSION = 1L
    private const val MAX_INTEGER = 9007199254740992L
    private const val MAX_DEPTH = 8
    private const val HEX = "0123456789abcdef"
    private val ORDER = Comparator<String> { a, b -> compareUnsigned(a.toByteArray(UTF_8), b.toByteArray(UTF_8)) }

    /** Larger stamp wins; equal stamps: the larger serialised record. */
    fun compareFields(a: Field<*>, b: Field<*>): Int =
        a.stamp.compareTo(b.stamp).takeIf { it != 0 }
            ?: compareUnsigned(fieldJson(a).toByteArray(UTF_8), fieldJson(b).toByteArray(UTF_8))

    /** Same rule as [compareFields], for count records. */
    fun compareCounts(a: CountRecord, b: CountRecord): Int =
        a.stamp.compareTo(b.stamp).takeIf { it != 0 }
            ?: compareUnsigned(countJson(a).toByteArray(UTF_8), countJson(b).toByteArray(UTF_8))

    /** Unsigned byte order; a shorter prefix is smaller. */
    fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    fun fieldJson(f: Field<*>): String = "[${f.stamp.counter},${str(f.stamp.key)},${value(f.value)}]"

    fun countJson(c: CountRecord?): String =
        if (c == null) "null"
        else "[${c.stamp.counter},${str(c.stamp.key)},${c.value},${talliesJson(c.seen)}]"

    fun encode(state: ListState): ByteArray = encodeList(state).toByteArray(UTF_8)

    fun decode(bytes: ByteArray): Decoded = try {
        val text = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        if (tooDeep(text)) bad("nested too deeply")
        val state = readList(JSONObject(text))
        if (!encode(state).contentEquals(bytes)) bad("not canonical")
        Decoded.Ok(state)
    } catch (r: Reject) {
        r.result
    } catch (e: JSONException) {
        // org.json refuses 1e400 as an object value ("Forbidden numeric value: Infinity"): an impossible counter.
        val message = e.message.orEmpty()
        when {
            message == "Forbidden numeric value: Infinity" -> Decoded.ImpossibleCounter
            message.startsWith("Forbidden numeric value") -> Decoded.Malformed("forbidden number")
            else -> Decoded.Malformed("not JSON")
        }
    } catch (e: CharacterCodingException) {
        Decoded.Malformed("not UTF-8")
    } catch (e: RuntimeException) {
        Decoded.Malformed("unreadable")
    }

    // ---- encoding

    private fun encodeList(s: ListState): String = buildString {
        append("{\"v\":1,\"id\":").append(str(s.id))
        append(",\"hi\":").append(s.hi)
        append(",\"name\":").append(fieldJson(s.name))
        append(",\"cn\":").append(fieldJson(s.creatorName))
        append(",\"cats\":").append(objectJson(s.categories) { categoryJson(it) })
        append(",\"items\":").append(objectJson(s.items) { itemJson(it) })
        append(",\"dead\":").append(s.deletedItems.sortedWith(ORDER).joinToString(",", "[", "]") { str(it) })
        append(",\"adds\":").append(s.adds.map { addJson(it) }.sortedWith(ORDER).joinToString(",", "[", "]"))
        append(",\"inv\":").append(objectJson(s.invitations) { invitationJson(it) })
        append(",\"relays\":").append(s.relays.sortedWith(ORDER).joinToString(",", "[", "]") { str(it) })
        append("}")
    }

    private fun <T> objectJson(m: Map<String, T>, render: (T) -> String): String =
        m.keys.sortedWith(ORDER).joinToString(",", "{", "}") { str(it) + ":" + render(m.getValue(it)) }

    private fun talliesJson(m: Map<String, Tally>): String =
        m.keys.sortedWith(ORDER).joinToString(",", "[", "]") { k ->
            val t = m.getValue(k)
            "[${str(k)},${t.added},${t.used}]"
        }

    private fun categoryJson(c: CategoryRecord) =
        "{\"n\":${fieldJson(c.name)},\"p\":${fieldJson(c.position)},\"d\":${fieldJson(c.deleted)}}"

    private fun itemJson(i: ItemRecord) =
        "{\"n\":${fieldJson(i.name)},\"u\":${fieldJson(i.unit)},\"b\":${fieldJson(i.toBuy)}," +
            "\"q\":${fieldJson(i.buyQty)},\"c\":${fieldJson(i.categoryId)},\"p\":${fieldJson(i.position)}," +
            "\"t\":${talliesJson(i.tallies)},\"k\":${countJson(i.count)}}"

    private fun addJson(a: AddRecord) =
        "[${str(a.member)},${str(a.name)},${str(a.approver)},${str(a.signature)},${str(a.invitation)}]"

    private fun invitationJson(i: Invitation) = "{\"s\":${str(i.secret)},\"t\":${i.created},\"c\":${i.closed},\"o\":${i.single}}"

    private fun value(v: Any?): String = when (v) {
        null -> "null"
        is String -> str(v)
        else -> v.toString()
    }

    private fun str(s: String): String {
        require(String(s.toByteArray(UTF_8), UTF_8) == s) { "lone surrogate" }
        return buildString(s.length + 2) {
            append('"')
            for (c in s) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
                else -> append(c)
            }
            append('"')
        }
    }

    // ---- decoding

    /** Leaves decode through this; never escapes [decode]. */
    private class Reject(val result: Decoded) : RuntimeException(null, null, false, false)

    private fun bad(reason: String): Nothing = throw Reject(Decoded.Malformed(reason))

    private fun tooBig(): Nothing = throw Reject(Decoded.ImpossibleCounter)

    private fun tooDeep(text: String): Boolean {
        var depth = 0
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '[', '{' -> if (++depth > MAX_DEPTH) return true
                ']', '}' -> depth--
            }
            i++
        }
        return false
    }

    private fun readList(root: JSONObject): ListState {
        val version = integer(root.opt("v"))
        if (version < 1) bad("version")
        if (version > VERSION) throw Reject(Decoded.NewerVersion(version))
        root.only("v", "id", "hi", "name", "cn", "cats", "items", "dead", "adds", "inv", "relays")
        return ListState(
            id = token(root.get("id")),
            hi = integer(root.get("hi")),
            name = field(root.get("name"), ::text),
            creatorName = field(root.get("cn")) { nullable(it, ::text) },
            categories = idMap(root.get("cats")) { _, x -> category(x) },
            items = idMap(root.get("items")) { _, x -> item(x) },
            deletedItems = array(root.get("dead"), ::id).toSet(),
            adds = array(root.get("adds")) { add(it) }.toSet(),
            invitations = idMap(root.get("inv")) { k, x -> invitation(k, x) },
            // No limit on relays here: two phones may each add one at once and merge to more than 8.
            relays = array(root.get("relays"), ::host).toSet(),
        ).also { s ->
            if (s.hi < counters(s)) bad("hi below a counter")
            if (s.items.keys.any { it in s.deletedItems }) bad("item both live and deleted")
        }
    }

    private fun category(x: Any?): CategoryRecord {
        val o = obj(x, "n", "p", "d")
        return CategoryRecord(field(o.get("n"), ::text), field(o.get("p"), ::position), field(o.get("d"), ::flag))
    }

    private fun item(x: Any?): ItemRecord {
        val o = obj(x, "n", "u", "b", "q", "c", "p", "t", "k")
        return ItemRecord(
            name = field(o.get("n"), ::text),
            unit = field(o.get("u")) { nullable(it, ::text) },
            toBuy = field(o.get("b"), ::flag),
            buyQty = field(o.get("q")) { nullable(it, ::integer) },
            categoryId = field(o.get("c"), ::id),
            position = field(o.get("p"), ::position),
            tallies = tallies(o.get("t")),
            count = count(o.get("k")),
        )
    }

    private fun invitation(id: String, x: Any?): Invitation {
        val o = obj(x, "s", "t", "c", "o")
        return Invitation(id, token(o.get("s")), integer(o.get("t")), flag(o.get("c")), flag(o.get("o")))
    }

    private fun add(x: Any?): AddRecord {
        val a = row(x, 5)
        return AddRecord(hex(a.get(0), 64), text(a.get(1)), hex(a.get(2), 64), hex(a.get(3), 128), id(a.get(4)))
    }

    private fun count(x: Any?): CountRecord? {
        if (x == JSONObject.NULL) return null
        val a = row(x, 4)
        return CountRecord(Stamp(integer(a.get(0)), hex(a.get(1), 64)), integer(a.get(2)), tallies(a.get(3)))
    }

    private fun tallies(x: Any?): Map<String, Tally> {
        val a = x as? JSONArray ?: bad("tallies")
        return List(a.length()) { i ->
            val t = row(a.get(i), 3)
            hex(t.get(0), 64) to Tally(integer(t.get(1)), integer(t.get(2)))
        }.toMap()
    }

    private fun <T> field(x: Any?, read: (Any?) -> T): Field<T> {
        val a = row(x, 3)
        return Field(Stamp(integer(a.get(0)), hex(a.get(1), 64)), read(a.get(2)))
    }

    private fun <T> array(x: Any?, read: (Any?) -> T): List<T> {
        val a = x as? JSONArray ?: bad("array")
        return List(a.length()) { read(a.get(it)) }
    }

    private fun <T> idMap(x: Any?, read: (String, Any?) -> T): Map<String, T> {
        val o = x as? JSONObject ?: bad("map")
        return o.keys().asSequence().associate { k -> id(k) to read(k, o.get(k)) }
    }

    private fun obj(x: Any?, vararg names: String): JSONObject =
        (x as? JSONObject)?.only(*names) ?: bad("object")

    private fun JSONObject.only(vararg names: String): JSONObject {
        if (length() != names.size || keys().asSequence().any { it !in names }) bad("keys")
        return this
    }

    private fun row(x: Any?, size: Int): JSONArray =
        (x as? JSONArray)?.takeIf { it.length() == size } ?: bad("shape")

    private fun <T> nullable(x: Any?, read: (Any?) -> T): T? = if (x == JSONObject.NULL) null else read(x)

    private fun flag(x: Any?): Boolean = x as? Boolean ?: bad("flag")

    /** Integer from org.json: Int or Long in 0..2^53. Above 2^53: ImpossibleCounter. */
    private fun integer(x: Any?): Long = when (x) {
        is Int -> nonNegative(x.toLong())
        is Long -> nonNegative(x)
        is Double -> if (x > 0 && x > MAX_INTEGER) tooBig() else bad("not an integer")
        else -> bad("not an integer")
    }

    private fun nonNegative(x: Long): Long {
        if (x < 0) bad("negative")
        if (x > MAX_INTEGER) tooBig()
        return x
    }

    private fun text(x: Any?): String {
        if (x !is String) bad("string")
        if (String(x.toByteArray(UTF_8), UTF_8) != x) bad("lone surrogate")
        return x
    }

    private fun hex(x: Any?, length: Int): String {
        val s = text(x)
        if (!isHex(s, length)) bad("hex")
        return s
    }

    private fun token(x: Any?): String {
        val s = text(x)
        if (!isToken(s)) bad("token")
        return s
    }

    private fun id(x: Any?): String {
        val s = text(x)
        if (!Ids.isId(s)) bad("id")
        return s
    }

    private fun position(x: Any?): String {
        val s = text(x)
        if (s.isEmpty() || s.last() == 'a' || s.any { it !in 'a'..'z' }) bad("position")
        return s
    }

    private fun host(x: Any?): String {
        val s = text(x)
        if (!isRelayHost(s)) bad("host")
        return s
    }
}
