package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.data.ListStore
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
import app.grocerylist.relay.Filter
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.connectionOrder
import org.json.JSONArray

/** One person asking to join, as the Share page shows it: never a code, never a sentence. */
data class PendingRequest(val invitationId: String, val joiner: String, val name: String, val ageSeconds: Long) {
    override fun toString(): String = "PendingRequest(invitation=$invitationId, ageSeconds=$ageSeconds, name=redacted)"
}

/**
 * The requests of one open invitation. [requests] are the shown ones, oldest first; [hidden] were hidden on this phone.
 * [usedBy]: names of the people already approved with this invitation (the "already used by" warning).
 * [flood]: more than 10 requests came for this invitation.
 */
data class InvitationRequests(
    val invitationId: String,
    val created: Long,
    val single: Boolean,
    val usedBy: List<String>,
    val flood: Boolean,
    val requests: List<PendingRequest>,
    val hidden: List<PendingRequest>,
)

/** [reached]: at least one relay answered every page of every read (false: the list may be incomplete). */
data class OpenRequests(val invitations: List<InvitationRequests>, val reached: Boolean)

/**
 * Join requests for the Share page. Reads only; the one thing it writes is the local set
 * of hidden requests (Hide), one stored set in the local record.
 */
class Requests(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
) {
    sealed interface Listed {
        data class Ok(val open: OpenRequests) : Listed
        data class Refused(val reason: SharingRefusal) : Listed
    }

    /**
     * For every open invitation not older than 24 hours: all requests for it (the relay client pages with `until`),
     * ordered and cut by [JoinRequest.shown] (since the invitation, at most 15 minutes ahead, none later than 24 hours
     * after its creation, one per person), without people who are members already.
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun requests(listId: String, ownRelays: List<String>): Listed =
        ifGone(Listed.Refused(SharingRefusal.NoList)) { requestsNow(listId, ownRelays) }

    private suspend fun requestsNow(listId: String, ownRelays: List<String>): Listed {
        val ctx = when (val l = loadMember(store, keys, listId)) {
            is MemberLoad.Ok -> l.ctx
            is MemberLoad.No -> return Listed.Refused(l.why)
        }
        val key = ctx.keys.keys[ctx.local.epoch] ?: return Listed.Refused(SharingRefusal.NoKeys)
        val members = sync.rosterOf(ctx.state, ctx.local, ctx.local.epoch, key, ctx.listId16) ?: return Listed.Refused(SharingRefusal.NoBundle)
        val hiddenSet = hiddenOf(ctx.local.hiddenRequests)
        val urls = connectionOrder(ctx.local.usable(ctx.state.relays), ctx.local.usable(ownRelays).toList())
        val now = clock()
        var reached = true
        val out = ArrayList<InvitationRequests>()
        for (inv in ctx.state.invitations.values.sortedBy { it.created }) {
            if (inv.closed || now - inv.created > Limits.INVITATION_SECONDS) continue
            val joinKey = Base64Text.decodeUrl(inv.secret)?.takeIf { it.size == 16 } ?: continue
            val results = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dJoinRequest(joinKey)), since = inv.created - Limits.MAX_AHEAD_SECONDS))
            if (results.values.none { it.status == QueryStatus.COMPLETE }) reached = false
            val opened = results.values.flatMap { it.events }.distinctBy { it.id }
                .mapNotNull { (JoinRequest.open(it, ctx.listId16, joinKey) as? JoinRequest.Opened.Ok)?.request }
            val shown = JoinRequest.shown(opened, now, inv.created)
            val people = shown.requests.filter { it.joiner !in members }
                .map { PendingRequest(inv.id, it.joiner, it.name, maxOf(0L, now - it.createdAt)) }
            out += InvitationRequests(
                invitationId = inv.id,
                created = inv.created,
                single = inv.single,
                usedBy = ctx.state.adds.filter { it.invitation == inv.id }.map { it.name }.sorted(),
                flood = shown.flood,
                requests = people.filter { it.joiner !in hiddenSet },
                hidden = people.filter { it.joiner in hiddenSet },
            )
        }
        return Listed.Ok(OpenRequests(out, reached))
    }

    /** Hide a request on this phone only. Nothing is sent. */
    suspend fun hide(listId: String, joiner: String) = changeHidden(listId) { it + joiner }

    suspend fun unhide(listId: String, joiner: String) = changeHidden(listId) { it - joiner }

    private suspend fun changeHidden(listId: String, change: (Set<String>) -> Set<String>) {
        store.changeLocal(listId) { l -> l.copy(hiddenRequests = JSONArray(change(hiddenOf(l.hiddenRequests)).sorted()).toString()) }
    }

    private fun hiddenOf(json: String): Set<String> {
        val a = JSONArray(json)
        return (0 until a.length()).map { a.getString(it) }.toSet()
    }
}
