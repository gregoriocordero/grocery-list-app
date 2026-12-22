package app.grocerylist.messages

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Secp256k1
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.Ids
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom

/**
 * The Welcome: the approver's signed event, NIP-44 wrapped for the joiner, under HMAC(J, "welcome" || B).
 * Plaintext: purpose, listId, epoch, key (K_e), creatorPub, nonce, bundle (JSON text, or null at epoch 0),
 * chain (the adds from the approver back to the base), add (the joiner's add), relays.
 */
object Welcome {
    enum class Refusal { RosterFull, AlreadyMember, NotInRoster, NoBundle, BadJoiner, BadName, BadRelays, BadInvitation, TooLarge }

    sealed interface Made {
        class Ok(val event: NostrEvent, val add: AddRecord) : Made
        data class Refused(val reason: Refusal) : Made
    }

    enum class Reason {
        BadSignature, WrongKind, WrongRecipient, Undecryptable, Malformed, WrongPurpose, WrongList,
        BadCreatorKey, WrongCreator, BadKey, BundleMissing, BundleUnexpected,
        BundleSignature, BundleWrongKind, BundleWrongD, BundleNotFromCreator, BundleEpochMismatch, BundleUndecryptable, BundleMalformed,
        BadChainAdd, BadAdd, UnknownApprover, BadRelays,
    }

    /** [bundle]: the creator's bundle event as the Welcome carried it (null at epoch 0). */
    class Joined(val key: ByteArray, val epoch: Long, val creatorPub: String, val nonce: ByteArray, val roster: Roster.Result, val relays: List<String>, val bundle: NostrEvent?) {
        override fun toString(): String = "Joined(epoch=$epoch, redacted)"
    }

    sealed interface Opened {
        data class Ok(val joined: Joined) : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /**
     * The approver's side. Refuses at 8 members, for a joiner already in the list, for an approver outside the roster,
     * and for epoch above 0 without a bundle.
     */
    fun approve(
        approver: KeyPair,
        joiner: ByteArray,
        joinerName: String,
        joinKey: ByteArray,
        invitation: String,
        listId16: ByteArray,
        epoch: Long,
        key: ByteArray,
        creatorPub: ByteArray,
        nonce16: ByteArray,
        roster: Roster.Result,
        bundle: NostrEvent?,
        relays: List<String>,
        createdAt: Long,
        random: SecureRandom = SecureRandom(),
    ): Made {
        val joinerHex = Hex.encode(joiner)
        if (roster.members.size >= Limits.MAX_MEMBERS) return Made.Refused(Refusal.RosterFull)
        if (joinerHex in roster.members) return Made.Refused(Refusal.AlreadyMember)
        val chain = Roster.chainTo(roster, Hex.encode(approver.publicKey)) ?: return Made.Refused(Refusal.NotInRoster)
        if (epoch > 0 && bundle == null) return Made.Refused(Refusal.NoBundle)
        val name = JoinRequest.cleanName(joinerName) ?: return Made.Refused(Refusal.BadName)
        if (!Ids.isId(invitation)) return Made.Refused(Refusal.BadInvitation)
        if (relays.size !in 1..Limits.MAX_RELAYS || !relays.all { Hosts.isRelayHost(it) }) return Made.Refused(Refusal.BadRelays)
        val conv = Nip44.conversationKey(approver.secret, joiner) ?: return Made.Refused(Refusal.BadJoiner)
        val sig = Derive.addSignature(approver.secret, listId16, epoch, joiner, invitation, name, random)
        val add = AddRecord(joinerHex, name, Hex.encode(approver.publicKey), Hex.encode(sig), invitation)
        val plain = JSONObject()
            .put("purpose", "welcome")
            .put("listId", Derive.listIdToken(listId16))
            .put("epoch", epoch)
            .put("key", Hex.encode(key))
            .put("creatorPub", Hex.encode(creatorPub))
            .put("nonce", Base64Text.encodeUrl(nonce16))
            .put("bundle", bundle?.let { Nostr.toJson(it) } ?: JSONObject.NULL)
            .put("chain", JSONArray(chain.map { addArray(it) }))
            .put("add", addArray(add))
            .put("relays", JSONArray(relays))
            .toString()
            .toByteArray(UTF_8)
        if (plain.size > Nip44.MAX_PLAINTEXT) return Made.Refused(Refusal.TooLarge)
        val content = Nip44.encrypt(plain, conv, random)
        val event = Nostr.sign(
            approver.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dWelcome(joinKey, joiner))), content, random,
        )
        return Made.Ok(event, add)
    }

    /** The joiner's side: every check of the joiner's side. Never throws. */
    fun open(event: NostrEvent, joinKey: ByteArray, listId16: ByteArray, me: KeyPair): Opened {
        if (!Nostr.verify(event)) return fail(Reason.BadSignature)
        if (event.kind != GROCERY_KIND) return fail(Reason.WrongKind)
        val d = event.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != Derive.dWelcome(joinKey, me.publicKey)) return fail(Reason.WrongRecipient)
        val approverKey = Hex.decode(event.pubkey) ?: return fail(Reason.BadSignature)
        val conv = Nip44.conversationKey(me.secret, approverKey) ?: return fail(Reason.Undecryptable)
        val plain = Nip44.decrypt(event.content, conv) ?: return fail(Reason.Undecryptable)
        val o = Wire.parse(
            String(plain, UTF_8),
            setOf("purpose", "listId", "epoch", "key", "creatorPub", "nonce", "bundle", "chain", "add", "relays"),
        ) ?: return fail(Reason.Malformed)
        if (o.opt("purpose") != "welcome") return fail(Reason.WrongPurpose)
        if (o.opt("listId") != Derive.listIdToken(listId16)) return fail(Reason.WrongList)
        val epoch = Wire.number(o, "epoch") ?: return fail(Reason.Malformed)
        val creator = Wire.key(o, "creatorPub") ?: return fail(Reason.BadCreatorKey)
        if (Secp256k1.liftX(creator) == null) return fail(Reason.BadCreatorKey)
        val nonce = Wire.token16(Wire.text(o, "nonce")) ?: return fail(Reason.Malformed)
        if (!Derive.listId(creator, nonce).contentEquals(listId16)) return fail(Reason.WrongCreator)
        val key = Wire.key(o, "key") ?: return fail(Reason.BadKey)
        val creatorHex = Hex.encode(creator)
        var bundleEvent: NostrEvent? = null
        val base: List<Roster.Member>? = if (epoch == 0L) {
            if (o.opt("bundle") != JSONObject.NULL) return fail(Reason.BundleUnexpected)
            null
        } else {
            val text = Wire.text(o, "bundle") ?: return fail(Reason.BundleMissing)
            val bundle = Nostr.fromJson(text) ?: return fail(Reason.BundleMalformed)
            bundleEvent = bundle
            when (val r = Bundle.rosterWithKey(bundle, creatorHex, listId16, epoch, key)) {
                is Bundle.RosterRead.Ok -> r.roster
                is Bundle.RosterRead.Ignored -> return fail(bundleReason(r.reason))
            }
        }
        val chain = Wire.array(o, "chain")?.let { rows -> rows.toAdds() } ?: return fail(Reason.Malformed)
        val mine = Wire.array(o, "relays")?.let { Wire.strings(it) } ?: return fail(Reason.Malformed)
        val ownAdd = Wire.array(o, "add")?.let { rowToAdd(it) } ?: return fail(Reason.Malformed)
        if (chain.any { !Roster.validAdd(it, listId16, epoch) }) return fail(Reason.BadChainAdd)
        if (!Roster.validAdd(ownAdd, listId16, epoch) || ownAdd.member != Hex.encode(me.publicKey)) return fail(Reason.BadAdd)
        if (ownAdd.approver != event.pubkey) return fail(Reason.BadAdd)
        val roster = Roster.compute(listId16, epoch, creatorHex, null, base, chain + ownAdd)
        if (roster.members[event.pubkey] == null) return fail(Reason.UnknownApprover)
        if (roster.winners[ownAdd.member] != ownAdd) return fail(Reason.BadAdd)
        if (mine.size !in 1..Limits.MAX_RELAYS || !mine.all { Hosts.isRelayHost(it) }) return fail(Reason.BadRelays)
        return Opened.Ok(Joined(key, epoch, creatorHex, nonce, roster, mine, bundleEvent))
    }

    private fun fail(r: Reason) = Opened.Ignored(r)

    private fun bundleReason(r: Bundle.Reason): Reason = when (r) {
        Bundle.Reason.BadSignature -> Reason.BundleSignature
        Bundle.Reason.WrongKind -> Reason.BundleWrongKind
        Bundle.Reason.WrongD -> Reason.BundleWrongD
        Bundle.Reason.NotFromCreator -> Reason.BundleNotFromCreator
        Bundle.Reason.EpochMismatch, Bundle.Reason.NotNewer -> Reason.BundleEpochMismatch
        Bundle.Reason.Undecryptable -> Reason.BundleUndecryptable
        Bundle.Reason.Malformed -> Reason.BundleMalformed
    }

    private fun addArray(a: AddRecord): JSONArray = JSONArray(listOf(a.member, a.name, a.approver, a.signature, a.invitation))

    private fun JSONArray.toAdds(): List<AddRecord>? {
        val out = ArrayList<AddRecord>(length())
        for (i in 0 until length()) out.add(rowToAdd(Wire.row(this, i) ?: return null) ?: return null)
        return out
    }

    private fun rowToAdd(row: JSONArray): AddRecord? {
        if (row.length() != 5) return null
        val member = Wire.hex(row.get(0), 64) ?: return null
        val name = row.get(1) as? String ?: return null
        val approver = Wire.hex(row.get(2), 64) ?: return null
        val sig = Wire.hex(row.get(3), 128) ?: return null
        val invitation = row.get(4) as? String ?: return null
        return AddRecord(Hex.encode(member), name, Hex.encode(approver), Hex.encode(sig), invitation)
    }
}
