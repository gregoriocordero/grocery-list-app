package app.grocerylist.sync

import app.grocerylist.data.ListStore
import app.grocerylist.messages.Hosts
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome as EditOutcome
import app.grocerylist.shared.addRelay
import app.grocerylist.shared.setCreatorName

/**
 * Share a list that already exists on this phone. The list has its keys, nonce and creator
 * since it was made, so nothing is made here: no list, no key. Order of the writes: the database (creator name and
 * relays into the state, one transaction), then the first upload through [Sync.round]. A stop after the database is
 * finished by the next round, which sends the state. A list that already has relays is shared: then nothing is
 * written and only a round starts.
 */
class Share(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    /** Called after each write, with its name (tests stop a share here). */
    private val written: (String) -> Unit = {},
) {
    sealed interface Made {
        /** The list is shared. [round] is the first upload; when it is not Done, the next round sends it. */
        data class Ok(val listId: String, val round: Sync.Outcome) : Made
        /** Nothing was written. */
        data class Refused(val reason: SharingRefusal) : Made
    }

    /**
     * [creatorName]: null or blank keeps the name empty (other members see a neutral text); otherwise 1 to 40 code points.
     * [relays]: the host names the list starts with (1 to 8, from the creator's Settings relays).
     * [ownRelays]: this phone's own Settings relays, used for the upload as well.
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun share(listId: String, creatorName: String?, relays: List<String>, ownRelays: List<String>): Made =
        ifGone(Made.Refused(SharingRefusal.NoList)) { shareNow(listId, creatorName, relays, ownRelays) }

    private suspend fun shareNow(listId: String, creatorName: String?, relays: List<String>, ownRelays: List<String>): Made {
        val ctx = when (val l = loadMember(store, keys, listId)) {
            is MemberLoad.Ok -> l.ctx
            is MemberLoad.No -> return Made.Refused(l.why)
        }
        if (ctx.state.relays.isNotEmpty()) return shareRound(listId, ownRelays)
        if (!ctx.isCreator) return Made.Refused(SharingRefusal.NotCreator)
        val cn = if (creatorName.isNullOrBlank()) null else JoinRequest.cleanName(creatorName) ?: return Made.Refused(SharingRefusal.BadCreatorName)
        val hosts = relays.distinct()
        if (hosts.isEmpty() || hosts.size > MAX_LIST_RELAYS || hosts.any { !Hosts.isRelayHost(it) }) return Made.Refused(SharingRefusal.BadRelays)

        // Checked again inside the transaction: another call may have shared the list while this one waited.
        var changed = false
        store.update(listId) { s ->
            if (s.relays.isNotEmpty()) return@update s
            var m = s
            if (cn != null) m = (setCreatorName(m, ctx.myHex, cn) as? EditOutcome.Done)?.state ?: m
            for (h in hosts) m = (addRelay(m, ctx.myHex, h) as? EditOutcome.Done)?.state ?: m
            changed = m != s
            m
        }
        if (changed) written("database")
        return shareRound(listId, ownRelays)
    }

    /** The round of a shared list. A list deleted during the round wrote nothing: that is a refusal. */
    private suspend fun shareRound(listId: String, ownRelays: List<String>): Made {
        val out = sync.round(listId, ownRelays)
        return if (store.read(listId) == null) Made.Refused(SharingRefusal.NoList) else Made.Ok(listId, out)
    }

    companion object {
        const val MAX_LIST_RELAYS = 8
    }
}
