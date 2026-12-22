package app.grocerylist.sync

import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/** Size of the last event against the size limits: warn at 65 %, refuse new items at 80 %, no upload above 60,000. */
enum class SizeLevel { OK, WARN, REFUSE, OVER }

fun sizeLevel(bytes: Int): SizeLevel = when {
    bytes > Sync.RELAY_BYTES -> SizeLevel.OVER
    bytes >= 48_000 -> SizeLevel.REFUSE
    bytes >= 39_000 -> SizeLevel.WARN
    else -> SizeLevel.OK
}

/** What the pages show for one list. Member keys; names come from the state. */
data class RelayReport(val status: String, val message: String)

data class ListSyncStatus(
    /** Seconds since 1970 of the last complete read; 0 before the first. */
    val syncedAt: Long,
    val acceptedRelays: Int,
    /** The sync icon is amber under two relays. */
    val amber: Boolean,
    /** Member key to the created_at of the newest valid snapshot heard from them. */
    val heard: Map<String, Long>,
    val sizeBytes: Int,
    val sizeLevel: SizeLevel,
    /** Relay URL to the status and last error of the last upload. */
    val relays: Map<String, RelayReport>,
    val notInList: Boolean,
    /** Members whose snapshot of the current epoch has not been read (for the creator: not switched yet). */
    val unheard: List<String>,
    /** Members whose snapshots were ignored because of an impossible counter. */
    val impossibleFrom: List<String>,
)

fun LocalList.toStatus(): ListSyncStatus {
    val report = JSONObject(relayReport)
    val relays = report.keys().asSequence().associateWith { url ->
        val text = report.getString(url)
        RelayReport(text.substringBefore(' '), text.substringAfter(' ', ""))
    }
    val heardJson = JSONObject(heard)
    val heardMap = heardJson.keys().asSequence().associateWith { heardJson.getLong(it) }
    return ListSyncStatus(
        syncedAt = syncedAt,
        acceptedRelays = acceptedRelays,
        amber = acceptedRelays < 2,
        heard = heardMap,
        sizeBytes = lastSize,
        sizeLevel = sizeLevel(lastSize),
        relays = relays,
        notInList = notInList,
        unheard = JSONArray(unheard).let { a -> (0 until a.length()).map { a.getString(it) } },
        impossibleFrom = JSONArray(impossibleFrom).let { a -> (0 until a.length()).map { a.getString(it) } },
    )
}

/** The status of one list, emitted after every write to its local record. Null when the list does not exist. */
fun resultsOf(store: ListStore, listId: String): Flow<ListSyncStatus?> = store.observeLocal(listId).map { it?.toStatus() }
