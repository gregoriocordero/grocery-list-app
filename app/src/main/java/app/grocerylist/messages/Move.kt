package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Crockford
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hashing
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.MoveList
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.Secp256k1
import app.grocerylist.crypto.SecretKey
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom

/**
 * Moving to a new phone. The old phone sends its lists in one or more events, each encrypted from its own
 * Throwaway key to the new phone's ephemeral key E. Keys inside the payload are base64url.
 * An event is closed when it would pass Limits.MOVE_LISTS_PER_EVENT lists or Limits.RELAY_BYTES bytes.
 */
object Move {
    /** One list of the move. The member key is secret: never printed. */
    class Entry(val listId16: ByteArray, val member: SecretKey, val key: ByteArray, val epoch: Long, val creatorPub: ByteArray, val nonce16: ByteArray) {
        override fun toString(): String = "Move.Entry(redacted)"
    }

    /** [fits] is false when an event is over the relay limit: such a move must not be sent. [signers]: the secret of each event's key. */
    class Made(val events: List<NostrEvent>, val code: String, val sizes: List<Int>, val signers: List<ByteArray>) {
        override fun toString(): String = "Made(events=${events.size}, redacted)"

        val fits: Boolean get() = sizes.all { it <= Limits.RELAY_BYTES }
    }

    enum class Reason {
        Malformed, BadSignature, WrongKind, WrongD, RepeatedAuthor, Undecryptable, PartsMismatch,
        BadRelays, BadList, DuplicateList, CodeMismatch,
        /** An emptied event: the old phone cancelled or finished the move. */
        Cancelled,
    }

    sealed interface Opened {
        class Ok(val relays: List<String>, val entries: List<Entry>) : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /** MovedAck: the first 8 bytes of SHA-256(E). */
    fun ack(ephemeralPub: ByteArray): ByteArray = Hashing.sha256(ephemeralPub).copyOf(8)

    /** The move code over E and every list, 16 characters. */
    fun code(ephemeralPub: ByteArray, entries: List<Entry>): String =
        Derive.moveCode(ephemeralPub, entries.map { MoveList(it.listId16, Schnorr.publicKey(it.member)) })

    /**
     * The events for the old phone. Lists are packed in order; a new event starts when the next list would take the
     * event past the count or past the relay limit, measured on the event itself. Each event has a throwaway key from [random].
     */
    fun make(
        ephemeralPub: ByteArray,
        relays: List<String>,
        entries: List<Entry>,
        createdAt: Long,
        random: SecureRandom = SecureRandom(),
    ): Made {
        require(entries.isNotEmpty() && relays.size in 1..Limits.MAX_RELAYS && relays.all { Hosts.isRelayHost(it) })
        require(entries.map { Base64Text.encodeUrl(it.listId16) }.toSet().size == entries.size) { "duplicate list" }
        // Sizes are measured with the largest count and part number (3 digits): a real event is never longer.
        val groups = ArrayList<Pair<KeyPair, List<Entry>>>()
        var key = Schnorr.generate(random)
        var cur: List<Entry> = emptyList()
        for (e in entries) {
            val candidate = cur + e
            val fitsNow = candidate.size <= Limits.MOVE_LISTS_PER_EVENT &&
                Nostr.toJson(eventOf(key, ephemeralPub, relays, candidate, 999, 999, createdAt, random)).toByteArray(UTF_8).size <= Limits.RELAY_BYTES
            if (fitsNow || cur.isEmpty()) {
                cur = candidate
            } else {
                groups.add(key to cur)
                key = Schnorr.generate(random)
                cur = arrayListOf(e)
            }
        }
        groups.add(key to cur)
        val events = groups.mapIndexed { i, (k, part) ->
            eventOf(k, ephemeralPub, relays, part, i + 1, groups.size, createdAt, random)
        }
        val sizes = events.map { Nostr.toJson(it).toByteArray(UTF_8).size }
        return Made(events, code(ephemeralPub, entries), sizes, groups.map { it.first.secret.bytes() })
    }

    /** The empty event that replaces a move event: same author, kind and d tag, newer created_at, no content. */
    fun emptied(signer: ByteArray, ephemeralPub: ByteArray, createdAt: Long, random: SecureRandom): NostrEvent =
        Nostr.sign(
            SecretKey.fromBytes(signer) ?: throw IllegalArgumentException("signer"),
            createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dMove(ephemeralPub))), "", random,
        )

    private fun eventOf(
        s: KeyPair,
        ephemeralPub: ByteArray,
        relays: List<String>,
        part: List<Entry>,
        index: Int,
        count: Int,
        createdAt: Long,
        random: SecureRandom,
    ): NostrEvent {
        val lists = JSONArray(part.map { e ->
            JSONObject()
                .put("listId", Derive.listIdToken(e.listId16))
                .put("member", b64(e.member.bytes()))
                .put("key", b64(e.key))
                .put("epoch", e.epoch)
                .put("creatorPub", b64(e.creatorPub))
                .put("nonce", Base64Text.encodeUrl(e.nonce16))
        })
        val plain = JSONObject()
            .put("purpose", "move").put("part", index).put("parts", count)
            .put("relays", JSONArray(relays)).put("lists", lists)
            .toString().toByteArray(UTF_8)
        val conv = Nip44.conversationKey(s.secret, ephemeralPub) ?: throw IllegalArgumentException("ephemeral key")
        return Nostr.sign(
            s.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dMove(ephemeralPub))),
            Nip44.encrypt(plain, conv, random), random,
        )
    }

    private fun b64(bytes: ByteArray): String = Base64Text.encodeUrl(bytes)

    /** One event read with the new phone's secret: its part number and the JSON of the part. */
    private class Read(val event: NostrEvent, val part: JSONObject?, val reason: Reason?)

    /**
     * The new phone's side: every check that needs no relay. Each event is read on its own; an event of one part
     * That matches the code counts alone, so a forged event is skipped. Only when no one-part event matches,
     * the events of several parts are checked together: all of them, as one move. The caller checks non-creator lists
     * against the roster.
     */
    fun open(events: List<NostrEvent>, ephemeral: SecretKey, ephemeralPub: ByteArray, typedCode: String): Opened {
        if (events.isEmpty()) return Opened.Ignored(Reason.Malformed)
        val tag = Derive.dMove(ephemeralPub)
        val reads = events.map { readEvent(it, ephemeral, tag) }
        val good = reads.filter { it.reason == null }
        if (good.isEmpty()) return Opened.Ignored(reads.first().reason ?: Reason.Malformed)
        var last: Opened = Opened.Ignored(Reason.CodeMismatch)
        for (r in good.filter { Wire.number(it.part!!, "parts") == 1L }) {
            val o = assemble(listOf(r), ephemeralPub, typedCode)
            if (o is Opened.Ok) return o
            last = o
        }
        val several = good.filter { Wire.number(it.part!!, "parts")!! > 1L }
        if (several.isNotEmpty()) {
            val o = assemble(several, ephemeralPub, typedCode)
            if (o is Opened.Ok) return o
            last = o
        }
        return last
    }

    private fun readEvent(e: NostrEvent, ephemeral: SecretKey, tag: String): Read {
        if (e.content.isEmpty()) return Read(e, null, Reason.Cancelled)
        if (!Nostr.verify(e)) return Read(e, null, Reason.BadSignature)
        if (e.kind != GROCERY_KIND) return Read(e, null, Reason.WrongKind)
        val d = e.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != tag) return Read(e, null, Reason.WrongD)
        val authorKey = Hex.decode(e.pubkey) ?: return Read(e, null, Reason.Malformed)
        val conv = Nip44.conversationKey(ephemeral, authorKey) ?: return Read(e, null, Reason.Undecryptable)
        val plain = Nip44.decrypt(e.content, conv) ?: return Read(e, null, Reason.Undecryptable)
        val o = Wire.parse(String(plain, UTF_8), setOf("purpose", "part", "parts", "relays", "lists")) ?: return Read(e, null, Reason.Malformed)
        if (o.opt("purpose") != "move") return Read(e, null, Reason.Malformed)
        if (Wire.number(o, "parts") == null || Wire.number(o, "part") == null) return Read(e, null, Reason.Malformed)
        return Read(e, o, null)
    }

    /** The checks across the parts of one move: [reads] are the events of one move, each with its part. */
    private fun assemble(reads: List<Read>, ephemeralPub: ByteArray, typedCode: String): Opened {
        val events = reads.map { it.event }
        val parts = reads.map { it.part!! }
        if (events.map { it.pubkey }.toSet().size != events.size) return Opened.Ignored(Reason.RepeatedAuthor)
        // Long, not Int: toInt() would read 4294967297 as 1
        val count = Wire.number(parts[0], "parts") ?: return Opened.Ignored(Reason.Malformed)
        if (count != events.size.toLong() || parts.any { Wire.number(it, "parts") != count }) return Opened.Ignored(Reason.PartsMismatch)
        if (parts.map { Wire.number(it, "part") }.toSet() != (1L..count).toSet()) return Opened.Ignored(Reason.PartsMismatch)
        val relays = Wire.array(parts[0], "relays")?.let { Wire.strings(it) } ?: return Opened.Ignored(Reason.Malformed)
        if (parts.any { Wire.array(it, "relays")?.let { a -> Wire.strings(a) } != relays }) return Opened.Ignored(Reason.PartsMismatch)
        if (relays.size !in 1..Limits.MAX_RELAYS || !relays.all { Hosts.isRelayHost(it) }) return Opened.Ignored(Reason.BadRelays)
        val entries = ArrayList<Entry>()
        for (p in parts) {
            val lists = Wire.array(p, "lists") ?: return Opened.Ignored(Reason.Malformed)
            for (i in 0 until lists.length()) {
                val row = (lists.opt(i) as? JSONObject)?.takeIf { Wire.exactKeys(it, LIST_KEYS) } ?: return Opened.Ignored(Reason.Malformed)
                entries.add(entry(row) ?: return Opened.Ignored(Reason.BadList))
            }
        }
        if (entries.map { Base64Text.encodeUrl(it.listId16) }.toSet().size != entries.size) return Opened.Ignored(Reason.DuplicateList)
        val given = Crockford.decode80(typedCode)
        val wanted = Crockford.decode80(code(ephemeralPub, entries))
        if (given == null || wanted == null || !Hashing.constantTimeEquals(given, wanted)) return Opened.Ignored(Reason.CodeMismatch)
        return Opened.Ok(relays, entries)
    }

    private val LIST_KEYS = setOf("listId", "member", "key", "epoch", "creatorPub", "nonce")

    /** One list row. Null when a field is wrong or the list id is not the hash of its creator and nonce. */
    private fun entry(row: JSONObject): Entry? {
        val listId = Wire.token16(Wire.text(row, "listId")) ?: return null
        val member = SecretKey.fromBytes(Wire.key43(row, "member") ?: return null) ?: return null
        val key = Wire.key43(row, "key") ?: return null
        val epoch = Wire.number(row, "epoch") ?: return null
        val creator = Wire.key43(row, "creatorPub") ?: return null
        if (Secp256k1.liftX(creator) == null) return null
        val nonce = Wire.token16(Wire.text(row, "nonce")) ?: return null
        if (!Derive.listId(creator, nonce).contentEquals(listId)) return null
        return Entry(listId, member, key, epoch, creator, nonce)
    }
}
