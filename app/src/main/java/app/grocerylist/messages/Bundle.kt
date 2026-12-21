package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.Ids
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom

/**
 * The epoch bundle (B1a, B3): the creator's event for epoch e. It holds the roster under K_e, one NIP-44 wrap of K_e
 * per remaining member in random order (no labels), and the cancelled invitation ids in plain text.
 */
object Bundle {
    enum class Reason { BadSignature, WrongKind, WrongD, NotFromCreator, NotNewer, EpochMismatch, Malformed, Undecryptable }

    sealed interface Opened {
        data class Member(val epoch: Long, val key: ByteArray, val roster: List<Roster.Member>, val cancelled: List<String>) : Opened
        /** The bundle is valid, but no wrap or roster entry is for this key. Shown as "You are not in the new member list". */
        data object NotInList : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /** Read without a key, as a joiner does (B2.7). */
    sealed interface Cancelled {
        data class Ok(val epoch: Long, val ids: List<String>) : Cancelled
        data class Ignored(val reason: Reason) : Cancelled
    }

    /**
     * The creator's bundle for [epoch] (the new epoch) with [key] drawn by the caller. [members] is the roster after
     * the change and includes the creator. Retry or Close invitation: call again with the same key and a later [createdAt].
     */
    fun make(
        creator: KeyPair,
        listId16: ByteArray,
        epoch: Long,
        key: ByteArray,
        members: List<Roster.Member>,
        cancelled: Collection<String>,
        createdAt: Long,
        random: SecureRandom = SecureRandom(),
    ): NostrEvent {
        require(key.size == 32 && epoch >= 0)
        require(members.any { it.key == Hex.encode(creator.publicKey) }) { "the creator stays in the roster" }
        require(cancelled.all { Ids.isId(it) })
        val sorted = members.sortedBy { it.key }
        val token = Derive.listIdToken(listId16)
        val rosterJson = JSONArray(sorted.map { m ->
            JSONArray(listOf(m.key, m.name ?: JSONObject.NULL, m.addedBy ?: JSONObject.NULL))
        }).toString()
        val rosterBlob = Aead.seal(key, Aead.aad(listId16, epoch, "roster"), rosterJson.toByteArray(UTF_8), random)
        val wraps = sorted.map { m ->
            val conv = Nip44.conversationKey(creator.secret, Hex.decode(m.key) ?: throw IllegalArgumentException("key"))
                ?: throw IllegalArgumentException("member key")
            val plain = JSONObject()
                .put("purpose", "epoch").put("listId", token).put("epoch", epoch)
                .put("key", Hex.encode(key)).toString()
            Nip44.encrypt(plain.toByteArray(UTF_8), conv, random)
        }.shuffled(random)
        val content = JSONObject()
            .put("v", 1)
            .put("epoch", epoch)
            .put("roster", Base64Text.encode(rosterBlob))
            .put("wraps", JSONArray(wraps))
            .put("cancelled", JSONArray(cancelled.sorted()))
            .toString()
        return Nostr.sign(
            creator.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dBundle(listId16))), content, random,
        )
    }

    /** Checks: signature, kind, d tag, author is the creator, epoch above [currentEpoch], then a wrap for this key. */
    fun open(event: NostrEvent, creatorPub: String, listId16: ByteArray, currentEpoch: Long, me: KeyPair): Opened {
        problem(event, creatorPub, listId16)?.let { return Opened.Ignored(it) }
        val body = parseBody(event.content) ?: return Opened.Ignored(Reason.Malformed)
        val epoch = body.epoch
        if (epoch <= currentEpoch) return Opened.Ignored(Reason.NotNewer)
        val creatorKey = Hex.decode(creatorPub) ?: return Opened.Ignored(Reason.Malformed)
        val conv = Nip44.conversationKey(me.secret, creatorKey) ?: return Opened.Ignored(Reason.Malformed)
        val token = Derive.listIdToken(listId16)
        var key: ByteArray? = null
        for (wrap in body.wraps) {
            val plain = Nip44.decrypt(wrap, conv) ?: continue
            val o = Wire.parse(String(plain, UTF_8), setOf("purpose", "listId", "epoch", "key")) ?: continue
            if (o.opt("purpose") != "epoch" || o.opt("listId") != token || Wire.number(o, "epoch") != epoch) continue
            key = Wire.key(o, "key") ?: continue
            break
        }
        val k = key ?: return Opened.NotInList
        val rosterPlain = Aead.open(k, Aead.aad(listId16, epoch, "roster"), body.rosterBlob)
            ?: return Opened.Ignored(Reason.Undecryptable)
        val roster = readRoster(String(rosterPlain, UTF_8), creatorPub) ?: return Opened.Ignored(Reason.Malformed)
        val mine = Hex.encode(me.publicKey)
        if (roster.none { it.key == mine }) return Opened.NotInList
        return Opened.Member(epoch, k, roster, body.cancelled)
    }

    sealed interface RosterRead {
        data class Ok(val roster: List<Roster.Member>) : RosterRead
        data class Ignored(val reason: Reason) : RosterRead
    }

    /** The roster of the bundle for [epoch], read with the key of that epoch (a joiner's Welcome carries it). */
    fun rosterWithKey(event: NostrEvent, creatorPub: String, listId16: ByteArray, epoch: Long, key: ByteArray): RosterRead {
        problem(event, creatorPub, listId16)?.let { return RosterRead.Ignored(it) }
        val body = parseBody(event.content) ?: return RosterRead.Ignored(Reason.Malformed)
        if (body.epoch != epoch) return RosterRead.Ignored(Reason.EpochMismatch)
        val plain = Aead.open(key, Aead.aad(listId16, epoch, "roster"), body.rosterBlob)
            ?: return RosterRead.Ignored(Reason.Undecryptable)
        val roster = readRoster(String(plain, UTF_8), creatorPub) ?: return RosterRead.Ignored(Reason.Malformed)
        return RosterRead.Ok(roster)
    }

    /** The cancelled ids of a bundle from the creator, with no key. */
    fun cancelledIds(event: NostrEvent, creatorPub: String, listId16: ByteArray): Cancelled {
        problem(event, creatorPub, listId16)?.let { return Cancelled.Ignored(it) }
        val body = parseBody(event.content) ?: return Cancelled.Ignored(Reason.Malformed)
        return Cancelled.Ok(body.epoch, body.cancelled)
    }

    private class Body(val epoch: Long, val rosterBlob: ByteArray, val wraps: List<String>, val cancelled: List<String>)

    /** The first failed outer check of B1a and B3 for a bundle, or null. */
    private fun problem(event: NostrEvent, creatorPub: String, listId16: ByteArray): Reason? {
        if (!Nostr.verify(event)) return Reason.BadSignature
        if (event.kind != GROCERY_KIND) return Reason.WrongKind
        val d = event.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != Derive.dBundle(listId16)) return Reason.WrongD
        if (event.pubkey != creatorPub) return Reason.NotFromCreator
        return if (parseBody(event.content) == null) Reason.Malformed else null
    }

    private fun parseBody(content: String): Body? {
        val o = Wire.parse(content, setOf("v", "epoch", "roster", "wraps", "cancelled")) ?: return null
        if (Wire.number(o, "v") != 1L) return null
        val epoch = Wire.number(o, "epoch") ?: return null
        val roster = Base64Text.decode(Wire.text(o, "roster") ?: return null) ?: return null
        val wraps = Wire.array(o, "wraps")?.let { Wire.strings(it) } ?: return null
        val cancelled = Wire.array(o, "cancelled")?.let { Wire.strings(it) } ?: return null
        if (!cancelled.all { Ids.isId(it) }) return null
        return Body(epoch, roster, wraps, cancelled)
    }

    /** Names pass JoinRequest.cleanName, and the creator is in the roster. No member limit on reading (B6). */
    private fun readRoster(text: String, creatorPub: String): List<Roster.Member>? {
        val a = Wire.parseArray(text) ?: return null
        val out = ArrayList<Roster.Member>(a.length())
        for (i in 0 until a.length()) {
            val row = Wire.row(a, i) ?: return null
            if (row.length() != 3) return null
            val key = Hex.encode(Wire.hex(row.opt(0), 64) ?: return null)
            val name = if (row.isNull(1)) null else JoinRequest.cleanName(row.opt(1) as? String ?: return null) ?: return null
            val addedBy = if (row.isNull(2)) null else Hex.encode(Wire.hex(row.opt(2), 64) ?: return null)
            out.add(Roster.Member(key, name, addedBy))
        }
        if (out.none { it.key == creatorPub }) return null
        return out
    }
}
