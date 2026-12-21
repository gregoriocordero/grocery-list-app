package app.grocerylist.relay

import app.grocerylist.crypto.NostrEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * NIP-01 filter. A null field is not filtered; an empty list matches nothing. Authors and ids are full 64-character hex.
 * [limit] set: one request with that limit and no paging; null: pages follow `until` (see [RelayClient.query]).
 */
data class Filter(
    val kinds: List<Int>? = null,
    val authors: List<String>? = null,
    val dTags: List<String>? = null,
    val ids: List<String>? = null,
    val since: Long? = null,
    val until: Long? = null,
    val limit: Int? = null,
) {
    fun toJson(until: Long? = this.until, limit: Int? = this.limit): JSONObject = JSONObject().apply {
        kinds?.let { put("kinds", JSONArray(it)) }
        authors?.let { put("authors", JSONArray(it)) }
        ids?.let { put("ids", JSONArray(it)) }
        dTags?.let { put("#d", JSONArray(it)) }
        since?.let { put("since", it) }
        until?.let { put("until", it) }
        limit?.let { put("limit", it) }
    }

    /** Whether the event is one this filter asks for. Checked on every event a relay sends. */
    fun matches(e: NostrEvent): Boolean =
        (kinds == null || e.kind in kinds) &&
            (authors == null || e.pubkey in authors) &&
            (ids == null || e.id in ids) &&
            (dTags == null || e.tags.any { it.size >= 2 && it[0] == "d" && it[1] in dTags }) &&
            (since == null || e.createdAt >= since) &&
            (until == null || e.createdAt <= until)
}
