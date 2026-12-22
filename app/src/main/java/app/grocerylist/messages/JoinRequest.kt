package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Crockford
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hashing
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.safeText
import org.json.JSONObject
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom

/** A join request: {name, B} under HMAC(J, "join-key"), signed by the joiner's key B. */
object JoinRequest {
    /** A request that has passed [open]. [joiner] is B in lower-case hex. */
    class Request(val joiner: String, val name: String, val createdAt: Long) {
        override fun toString(): String = "Request(redacted)"
    }

    enum class Reason { BadSignature, WrongKind, WrongD, Undecryptable, WrongAuthor, BadName, Malformed }

    sealed interface Opened {
        data class Ok(val request: Request) : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /** What a member's phone shows: oldest first, one per joiner; [flood] above 10 requests. */
    class Shown(val requests: List<Request>, val flood: Boolean)

    /** Trimmed name of 1 to 40 code points, no control characters, well-formed UTF-16; null otherwise. */
    fun cleanName(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || safeText(s) != s) return null
        val points = s.codePointCount(0, s.length)
        if (points > Limits.MAX_NAME_CODE_POINTS) return null
        if (s.codePoints().anyMatch { Character.getType(it) == Character.CONTROL.toInt() }) return null
        return s
    }

    /** The key that encrypts the request: HMAC(J, "join-key"). */
    fun contentKey(joinKey: ByteArray): ByteArray = Hashing.hmac(joinKey, "join-key".toByteArray(UTF_8))

    /** A request event. Its author is the joiner; the name must pass [cleanName]. */
    fun make(
        joiner: KeyPair,
        name: String,
        listId16: ByteArray,
        joinKey: ByteArray,
        createdAt: Long,
        random: SecureRandom = SecureRandom(),
    ): NostrEvent {
        val clean = requireNotNull(cleanName(name)) { "name" }
        val plain = JSONObject().put("name", clean).put("b", Hex.encode(joiner.publicKey)).toString()
        val content = Base64Text.encode(
            Aead.seal(contentKey(joinKey), Aead.aad(listId16, 0, "join"), plain.toByteArray(UTF_8), random),
        )
        return Nostr.sign(
            joiner.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dJoinRequest(joinKey))), content, random,
        )
    }

    /** Checks in order: signature, kind, d tag, decryption, the author is B, the name. Never throws. */
    fun open(event: NostrEvent, listId16: ByteArray, joinKey: ByteArray): Opened {
        if (!Nostr.verify(event)) return Opened.Ignored(Reason.BadSignature)
        if (event.kind != GROCERY_KIND) return Opened.Ignored(Reason.WrongKind)
        val d = event.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != Derive.dJoinRequest(joinKey)) return Opened.Ignored(Reason.WrongD)
        val blob = Base64Text.decode(event.content) ?: return Opened.Ignored(Reason.Malformed)
        val plain = Aead.open(contentKey(joinKey), Aead.aad(listId16, 0, "join"), blob)
            ?: return Opened.Ignored(Reason.Undecryptable)
        val o = Wire.parse(String(plain, UTF_8), setOf("name", "b")) ?: return Opened.Ignored(Reason.Malformed)
        if (o.opt("b") != event.pubkey) return Opened.Ignored(Reason.WrongAuthor)
        val name = cleanName(Wire.text(o, "name") ?: return Opened.Ignored(Reason.BadName))
            ?: return Opened.Ignored(Reason.BadName)
        return Opened.Ok(Request(event.pubkey, name, event.createdAt))
    }

    /**
     * The member's view: created_at at most 15 minutes ahead of [now], not more than 15 minutes before the invitation (a joiner whose clock is behind),
     * not more than 24 hours after it; one entry per joiner (the newest); oldest first.
     */
    fun shown(requests: List<Request>, now: Long, invitationCreated: Long): Shown {
        val latestEnd = invitationCreated + Limits.INVITATION_SECONDS
        val fresh = requests.filter {
            it.createdAt <= now + Limits.MAX_AHEAD_SECONDS && it.createdAt >= invitationCreated - Limits.MAX_AHEAD_SECONDS && it.createdAt <= latestEnd
        }
        val newest = fresh.groupBy { it.joiner }.values.map { same ->
            same.maxWith(compareBy<Request>({ it.createdAt }, { it.name }))
        }
        val sorted = newest.sortedWith(compareBy<Request>({ it.createdAt }, { it.joiner }))
        return Shown(sorted, sorted.size > Limits.FLOOD_ABOVE)
    }

    /** True only when the typed or scanned code is the check code of this request. */
    fun matches(request: Request, listId16: ByteArray, typed: String): Boolean {
        val given = Crockford.decode80(typed) ?: return false
        val wanted = Crockford.decode80(Derive.checkCode(listId16, Hex.decode(request.joiner) ?: return false)) ?: return false
        return Hashing.constantTimeEquals(given, wanted)
    }
}
