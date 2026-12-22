package app.grocerylist.sync

import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.RelayAddress
import org.json.JSONArray
import org.json.JSONObject

/** One relay line of the Share page: the last upload's status (null: not tried in it) and this phone's stop. */
data class RelayLine(val host: String, val status: PublishStatus?, val message: String, val stopped: Boolean)

/** Result of [ListRelays.stopUsing] and [ListRelays.useAgain]. */
enum class RelayChange { CHANGED, NO_LIST, NOT_A_RELAY_OF_THIS_LIST, LAST_ONE_LEFT }

/**
 * The relays of one shared list as this phone sees them. "Stop using on this phone" is stored in the
 * local record only; [Sync.run] neither reads nor writes through a stopped relay. The list's relay set is never changed.
 */
class ListRelays(private val store: ListStore) {

    /** Status per relay of the list from the last upload, in host order; null when the list does not exist. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun relays(listId: String): List<RelayLine>? =
        ifGone(null) { relaysNow(listId) }

    private suspend fun relaysNow(listId: String): List<RelayLine>? {
        val local = store.local(listId) ?: return null
        val state = store.read(listId) ?: return null
        val report = JSONObject(local.relayReport)
        val stopped = stoppedHosts(local.stoppedRelays)
        return state.relays.sorted().map { host ->
            val line = RelayAddress.url(host)?.let { report.optString(it, "") }.orEmpty()
            val parts = line.split(' ', limit = 2)
            val status = PublishStatus.values().firstOrNull { it.name == parts.getOrElse(0) { "" } }
            RelayLine(host, status, parts.getOrElse(1) { "" }, host in stopped)
        }
    }

    /** Stops using [host] for this list on this phone. The last relay of the list cannot be stopped. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun stopUsing(listId: String, host: String): RelayChange =
        ifGone(RelayChange.NO_LIST) { stopUsingNow(listId, host) }

    private suspend fun stopUsingNow(listId: String, host: String): RelayChange {
        val local = store.local(listId) ?: return RelayChange.NO_LIST
        val state = store.read(listId) ?: return RelayChange.NO_LIST
        if (host !in state.relays) return RelayChange.NOT_A_RELAY_OF_THIS_LIST
        if ((state.relays - stoppedHosts(local.stoppedRelays) - host).isEmpty()) return RelayChange.LAST_ONE_LEFT
        store.changeLocal(listId) { it.copy(stoppedRelays = hostsJson(stoppedHosts(it.stoppedRelays) + host)) }
        return RelayChange.CHANGED
    }

    /** Uses [host] again for this list on this phone. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun useAgain(listId: String, host: String): RelayChange =
        ifGone(RelayChange.NO_LIST) { useAgainNow(listId, host) }

    private suspend fun useAgainNow(listId: String, host: String): RelayChange {
        store.local(listId) ?: return RelayChange.NO_LIST
        store.changeLocal(listId) { it.copy(stoppedRelays = hostsJson(stoppedHosts(it.stoppedRelays) - host)) }
        return RelayChange.CHANGED
    }
}

/**
 * The relays a flow of this list may use: [hosts] without the ones this phone stopped for the list. The one place
 * that every flow (round, link, Welcome, requests, join) takes its relays from. Null: no list here, nothing stopped.
 */
internal fun LocalList?.usable(hosts: Collection<String>): Set<String> =
    hosts.toSet() - (this?.let { stoppedHosts(it.stoppedRelays) } ?: emptySet())

/** The hosts in a stored JSON array of host names. */
internal fun stoppedHosts(json: String): Set<String> {
    val a = JSONArray(json)
    return (0 until a.length()).map { a.getString(it) }.toSet()
}

private fun hostsJson(hosts: Set<String>): String = JSONArray(hosts.sorted()).toString()
