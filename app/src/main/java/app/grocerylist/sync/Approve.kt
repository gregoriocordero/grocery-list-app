package app.grocerylist.sync

import app.grocerylist.data.bundleOfEpoch
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nostr
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Welcome
import app.grocerylist.messages.nextCreatedAt
import app.grocerylist.relay.Filter
import app.grocerylist.relay.connectionOrder
import app.grocerylist.shared.Outcome as EditOutcome
import app.grocerylist.shared.addAdd
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Approve a join request. Any member may approve. Order of the writes: first the database, in
 * one transaction (the add record, the closed flag of a one-person-only invitation, and the Welcome added to the
 * waiting Welcomes of the local record, joiner to event); then the relays: the round sends the state and, after the
 * state was accepted, every waiting Welcome, and removes each one that a relay took (see Sync). The decision (invitation
 * used, closed, member limit, epoch) is made again inside the transaction. A stop after the database is finished by
 * the next round, or by approving the same person again. No key-file write.
 */
class Approve(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name (tests stop a flow here). */
    private val written: (String) -> Unit = {},
) {
    sealed interface Made {
        /** The joiner is approved on this phone. [welcomeSent]: a relay took the Welcome; false means it waits for the next round. */
        data class Ok(val joiner: String, val round: Sync.Outcome, val welcomeSent: Boolean) : Made
        /** Nothing new was written. */
        data class Refused(val reason: SharingRefusal) : Made
    }

    /**
     * [joinerHex]: the member key of the request the approver picked; the answer always deals with this person.
     * [typedCode]: the 16 characters from the joiner. [shownName]: the name the page showed for this person.
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun approve(listId: String, invitationId: String, joinerHex: String, typedCode: String, shownName: String, ownRelays: List<String>): Made =
        ifGone(Made.Refused(SharingRefusal.NoList)) { approveNow(listId, invitationId, joinerHex, typedCode, shownName, ownRelays) }

    private suspend fun approveNow(listId: String, invitationId: String, joinerHex: String, typedCode: String, shownName: String, ownRelays: List<String>): Made {
        val ctx = when (val l = loadMember(store, keys, listId)) {
            is MemberLoad.Ok -> l.ctx
            is MemberLoad.No -> return Made.Refused(l.why)
        }
        val local = ctx.local
        val state = ctx.state
        // A Welcome made earlier for this person and not yet taken by a relay is sent again; nothing else is done.
        if (JSONObject(local.pendingWelcomes).has(joinerHex)) return finish(listId, joinerHex, ownRelays)

        val inv = state.invitations[invitationId] ?: return Made.Refused(SharingRefusal.NoSuchInvitation)
        // One-person-only: a second person is refused, with the name of the first.
        state.adds.firstOrNull { it.invitation == invitationId }?.let { used ->
            if (inv.single) return Made.Refused(SharingRefusal.AlreadyUsed(used.name))
        }
        if (inv.closed) return Made.Refused(SharingRefusal.InvitationClosed)
        // Valid for 24 hours: a request backdated into an older invitation is not approved, as Requests does not show it.
        if (inv.created + Limits.INVITATION_SECONDS < clock()) return Made.Refused(SharingRefusal.InvitationClosed)
        val epoch = local.epoch
        val key = ctx.keys.keys[epoch] ?: return Made.Refused(SharingRefusal.NoKeys)
        val bundleEv = if (epoch == 0L) null else local.bundleOfEpoch()?.let { Nostr.fromJson(it) } ?: return Made.Refused(SharingRefusal.NoBundle)
        val base = if (bundleEv == null) null else {
            (Bundle.rosterWithKey(bundleEv, local.creatorPub, ctx.listId16, epoch, key) as? Bundle.RosterRead.Ok)?.roster
                ?: return Made.Refused(SharingRefusal.NoBundle)
        }
        val roster = Roster.compute(ctx.listId16, epoch, local.creatorPub, state.creatorName.value, base, state.adds)

        // The request: read every request for this invitation tag, then the one of the chosen joiner.
        val joinKey = Base64Text.decodeUrl(inv.secret)?.takeIf { it.size == 16 } ?: return Made.Refused(SharingRefusal.NoSuchInvitation)
        val urls = connectionOrder(local.usable(state.relays), local.usable(ownRelays).toList())
        val events = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dJoinRequest(joinKey)), since = inv.created - Limits.MAX_AHEAD_SECONDS))
            .values.flatMap { it.events }.distinctBy { it.id }
        // The request the list shows for this person: the name shown is the name approved.
        val opened = events.mapNotNull { (JoinRequest.open(it, ctx.listId16, joinKey) as? JoinRequest.Opened.Ok)?.request }
        val request = JoinRequest.shown(opened, clock(), inv.created).requests.firstOrNull { it.joiner == joinerHex }
            ?: return Made.Refused(SharingRefusal.RequestNotFound)
        // The name approved is the name the approver saw; a newer request with another name changes nothing.
        if (request.name != shownName) return Made.Refused(SharingRefusal.RequestChanged)
        val joinerBytes = Hex.decode(joinerHex) ?: return Made.Refused(SharingRefusal.RequestNotFound)
        if (!JoinRequest.matches(request, ctx.listId16, typedCode)) return Made.Refused(SharingRefusal.CodeMismatch)

        // The Welcome: signed add plus the key of this epoch (Welcome.approve checks the cap of 8 and the chain).
        val made = Welcome.approve(
            approver = ctx.me,
            joiner = joinerBytes,
            joinerName = request.name,
            joinKey = joinKey,
            invitation = invitationId,
            listId16 = ctx.listId16,
            epoch = epoch,
            key = key,
            creatorPub = Hex.decode(local.creatorPub)!!,
            nonce16 = Base64Text.decodeUrl(local.nonce)!!,
            roster = roster,
            bundle = bundleEv,
            relays = local.usable(state.relays).sorted(),
            createdAt = nextCreatedAt(clock(), local.lastCreatedAt),
            random = random,
        )
        if (made !is Welcome.Made.Ok) return Made.Refused(refusalOf((made as Welcome.Made.Refused).reason))
        val welcome = Nostr.toJson(made.event)

        // Database, one transaction. What the decision depends on is read again here: the network wait above is long.
        var refusal: SharingRefusal? = null
        store.updateWithLocal(listId) { s, l ->
            val i = s.invitations[invitationId]
            val used = s.adds.firstOrNull { it.invitation == invitationId }
            val now = Roster.compute(ctx.listId16, epoch, local.creatorPub, s.creatorName.value, base, s.adds)
            refusal = when {
                l.state != LocalState.NORMAL -> SharingRefusal.NotWritable
                l.epoch != epoch -> SharingRefusal.EpochChanged
                i == null -> SharingRefusal.NoSuchInvitation
                i.single && used != null -> SharingRefusal.AlreadyUsed(used.name)
                i.closed -> SharingRefusal.InvitationClosed
                joinerHex in now.members -> SharingRefusal.AlreadyMember
                now.members.size >= Limits.MAX_MEMBERS -> SharingRefusal.ListFull
                else -> null
            }
            if (refusal != null) return@updateWithLocal s to l
            // The add is stored or the approval is refused: never a Welcome without its add record.
            var m = (addAdd(s, ctx.myHex, made.add) as? EditOutcome.Done)?.state
            if (m == null) { refusal = SharingRefusal.CounterLimit; return@updateWithLocal s to l }
            // Closing needs no stamp (false to true only), so it also works when the add used the last counter.
            if (i!!.single) m = m.copy(invitations = m.invitations + (invitationId to i.copy(closed = true)))
            m to l.copy(pendingWelcomes = JSONObject(l.pendingWelcomes).put(joinerHex, welcome).toString())
        }
        refusal?.let { return Made.Refused(it) }
        written("database")
        return finish(listId, joinerHex, ownRelays)
    }

    /** The round sends the state and then the waiting Welcomes. */
    private suspend fun finish(listId: String, joinerHex: String, ownRelays: List<String>): Made {
        val round = sync.round(listId, ownRelays)
        val waiting = JSONObject(store.local(listId)?.pendingWelcomes ?: "{}").has(joinerHex)
        return Made.Ok(joinerHex, round, !waiting)
    }

    private fun refusalOf(r: Welcome.Refusal): SharingRefusal = when (r) {
        Welcome.Refusal.RosterFull -> SharingRefusal.ListFull
        Welcome.Refusal.AlreadyMember -> SharingRefusal.AlreadyMember
        else -> SharingRefusal.CannotWelcome(r)
    }
}
