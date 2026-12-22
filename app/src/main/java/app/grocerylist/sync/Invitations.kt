package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.data.ListStore
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Invitation
import app.grocerylist.shared.addInvitation
import app.grocerylist.shared.closeInvitation
import app.grocerylist.shared.Outcome as EditOutcome
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Invitations of a shared list: make (with or without the one-person flag) and close. Every
 * Member may make one; only the creator may close it. Order of the writes: the database (the invitation, or the closed flag), then the
 * relays through [Sync.round]. No key-file write: the join key J is part of the shared state, not a list key. The
 * Closed notice is made by the creator's round once the state is accepted (see [Sync]).
 * Expiry is 24 hours after creation; the joiner checks it on its own clock (InviteLink.parse), members never use it.
 */
class Invitations(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name (tests stop a flow here). */
    private val written: (String) -> Unit = {},
) {
    sealed interface Made {
        /** [link] is the text for the QR code and the link; [round] is the upload (not Done: the next round sends it). */
        data class Ok(val id: String, val link: String, val round: Sync.Outcome) : Made {
            override fun toString(): String = "Ok(id=$id, link=redacted, round=$round)"
        }
        data class Refused(val reason: SharingRefusal) : Made
    }

    sealed interface Closed {
        data class Ok(val round: Sync.Outcome) : Closed
        data class Refused(val reason: SharingRefusal) : Closed
    }

    /** The list must be shared. The link names two relays: first those that accepted the last upload (see [linkHosts]). */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun make(listId: String, single: Boolean, ownRelays: List<String>): Made =
        ifGone(Made.Refused(SharingRefusal.NoList)) { makeNow(listId, single, ownRelays) }

    private suspend fun makeNow(listId: String, single: Boolean, ownRelays: List<String>): Made {
        val ctx = when (val l = loadMember(store, keys, listId)) {
            is MemberLoad.Ok -> l.ctx
            is MemberLoad.No -> return Made.Refused(l.why)
        }
        if (ctx.local.usable(ctx.state.relays).isEmpty()) return Made.Refused(SharingRefusal.NoRelay)
        val joinKey = ByteArray(16).also(random::nextBytes)
        val created = clock()
        var id: String? = null
        store.update(listId) { s ->
            val known = s.categories.keys + s.items.keys + s.deletedItems + s.invitations.keys
            val fresh = Ids.next(known, random)
            id = fresh
            (addInvitation(s, ctx.myHex, Invitation(fresh, Base64Text.encodeUrl(joinKey), created, false, single)) as? EditOutcome.Done)?.state ?: s
        }
        written("invitation")
        val round = sync.round(listId, ownRelays)
        val hosts = linkHosts(ctx.local.usable(ctx.state.relays), store.local(listId)?.relayReport ?: "{}")
        val link = InviteLink.make(ctx.listId16, joinKey, created + EXPIRY_S, hosts)
        return Made.Ok(id!!, link, round)
    }

    /** Sets the closed flag; closing twice changes nothing. A round follows in both cases. Creator only. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun close(listId: String, id: String, ownRelays: List<String>): Closed =
        ifGone(Closed.Refused(SharingRefusal.NoList)) { closeNow(listId, id, ownRelays) }

    private suspend fun closeNow(listId: String, id: String, ownRelays: List<String>): Closed {
        val ctx = when (val l = loadMember(store, keys, listId)) {
            is MemberLoad.Ok -> l.ctx
            is MemberLoad.No -> return Closed.Refused(l.why)
        }
        if (!ctx.isCreator) return Closed.Refused(SharingRefusal.NotCreator)
        if (id !in ctx.state.invitations) return Closed.Refused(SharingRefusal.NoSuchInvitation)
        var flagged = false
        store.update(listId) { s ->
            val next = (closeInvitation(s, ctx.myHex, id) as? EditOutcome.Done)?.state ?: s
            flagged = next != s
            next
        }
        if (flagged) written("closed")
        return Closed.Ok(sync.round(listId, ownRelays))
    }

    companion object {
        /** A link is valid 24 hours. */
        const val EXPIRY_S = 86_400L

        /**
         * Two hosts for the link: first those of the list's relay set that accepted the last upload (relay URL to
         * "STATUS message" in [report]), then the others; each group in alphabetical order. One host if the set has one.
         */
        internal fun linkHosts(relays: Set<String>, report: String): List<String> {
            val accepted = HashSet<String>()
            val o = runCatching { JSONObject(report) }.getOrNull() ?: JSONObject()
            for (url in o.keys()) {
                val status = o.optString(url).substringBefore(' ')
                if (status == "ACCEPTED" || status == "DUPLICATE") accepted += url.substringAfter("://").substringBefore('/').substringBefore(':')
            }
            val sorted = relays.sorted()
            return (sorted.filter { it in accepted } + sorted.filter { it !in accepted }).take(2)
        }
    }
}
