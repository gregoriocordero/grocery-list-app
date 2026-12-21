package app.grocerylist.relay

import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Largest event, in UTF-8 bytes of its JSON (the relay test's strfry limit). */
const val MAX_EVENT_BYTES = 65_536

/** Most connections for one list at a time (B1a). */
const val MAX_CONNECTIONS = 12

/** Time limit for one publish or one query of one relay, connecting included. */
const val RELAY_TIME_MS = 20_000L

/** A page with at least this many valid events may have a next page; relays cap pages (relay.nostr.net: 100). A shorter page is the last one. */
private const val NEXT_PAGE_FROM = 20

/** Invalid events of one query before it is ended with LIMIT. */
private const val MAX_INVALID = 50

enum class PublishStatus { ACCEPTED, DUPLICATE, REFUSED, NO_ANSWER, UNREACHABLE, DROPPED }

/** [message] is the relay's reason (REFUSED), or a short note. Cut to 200 characters. */
data class PublishResult(val status: PublishStatus, val message: String = "") {
    val accepted: Boolean get() = status == PublishStatus.ACCEPTED || status == PublishStatus.DUPLICATE
}

/** COMPLETE: every page ended with EOSE. The others keep the events found so far. [message] is the last NOTICE or the reason. */
enum class QueryStatus { COMPLETE, UNREACHABLE, NO_ANSWER, DROPPED, CLOSED, LIMIT, TRUNCATED }

data class QueryResult(val status: QueryStatus, val events: List<NostrEvent>, val message: String = "")

data class QueryLimits(
    val timeoutMs: Long = RELAY_TIME_MS,
    val maxEvents: Int = 5_000,
)

/**
 * NIP-01 client for one relay at a time, and for several at once. Every event is checked before it is returned:
 * [Filter.matches], size, [Nostr.verify]. Each call opens its own socket and closes it before it returns.
 * Bytes per connection are capped by [maxBytesPerConnection]; see [WebSocketGuard].
 */
class RelayClient(maxBytesPerConnection: Long = MAX_CONNECTION_BYTES) {
    internal val http = httpClient(maxBytesPerConnection)

    /** Sockets open now, from all calls on this client. Tests check that it returns to 0. */
    internal val openSockets = AtomicInteger()

    suspend fun publish(wsUrl: String, event: NostrEvent, timeoutMs: Long = RELAY_TIME_MS): PublishResult {
        var conn: Connection? = null
        var result: PublishResult? = null
        try {
            withTimeoutOrNull(timeoutMs) {
                val c = Connection.open(http, wsUrl, openSockets)
                conn = c
                if (!c.connected) {
                    result = PublishResult(PublishStatus.UNREACHABLE, c.reason)
                    return@withTimeoutOrNull
                }
                c.send("[\"EVENT\"," + Nostr.toJson(event) + "]")
                while (true) {
                    val text = c.next() ?: break
                    val frame = parseFrame(text) as? Frame.Ok ?: continue
                    if (frame.id != event.id) continue
                    result = when {
                        !frame.accepted -> PublishResult(PublishStatus.REFUSED, safeText(frame.message))
                        frame.message.startsWith("duplicate:") -> PublishResult(PublishStatus.DUPLICATE, safeText(frame.message))
                        else -> PublishResult(PublishStatus.ACCEPTED, safeText(frame.message))
                    }
                    return@withTimeoutOrNull
                }
                result = PublishResult(PublishStatus.DROPPED, c.failure?.message ?: "connection closed before OK")
            }
        } finally {
            conn?.close()
        }
        return result ?: if (conn == null) {
            PublishResult(PublishStatus.UNREACHABLE, "no connection within ${timeoutMs / 1000} s")
        } else {
            PublishResult(PublishStatus.NO_ANSWER, "no OK within ${timeoutMs / 1000} s")
        }
    }

    /**
     * Stored events that match [filter], newest first, without duplicates. With no filter.limit, pages follow `until`
     * (inclusive; duplicates by id are dropped), so a second split between two pages loses nothing.
     * Known and accepted: a relay can hide events and still send EOSE; the design uses several relays for this.
     * A relay that sorts oldest first breaks NIP-01; the pages then stop early and the result says COMPLETE.
     */
    suspend fun query(wsUrl: String, filter: Filter, limits: QueryLimits = QueryLimits()): QueryResult {
        val found = LinkedHashMap<String, NostrEvent>()
        var status = QueryStatus.COMPLETE
        var message = ""
        var conn: Connection? = null
        try {
            val done = withTimeoutOrNull(limits.timeoutMs) {
                val c = Connection.open(http, wsUrl, openSockets)
                conn = c
                if (!c.connected) {
                    status = QueryStatus.UNREACHABLE
                    message = c.reason
                    return@withTimeoutOrNull false
                }
                val sub = randomSub()
                var cursor = filter.until
                var invalid = 0
                while (true) {
                    val before = found.size
                    var valid = 0
                    var oldest: Long? = null
                    c.send("[\"REQ\",\"$sub\"," + filter.toJson(cursor, filter.limit ?: PAGE_LIMIT) + "]")
                    var eose = false
                    while (!eose) {
                        val text = c.next()
                        if (text == null) {
                            status = when (c.failure) {
                                is ByteBudgetExceeded, is FrameTooLarge -> QueryStatus.LIMIT
                                else -> QueryStatus.DROPPED
                            }
                            message = c.failure?.message ?: "connection closed"
                            return@withTimeoutOrNull false
                        }
                        when (val frame = parseFrame(text)) {
                            is Frame.Eose -> if (frame.sub == sub) eose = true
                            is Frame.Closed -> if (frame.sub == sub) {
                                status = QueryStatus.CLOSED
                                message = safeText(frame.message)
                                return@withTimeoutOrNull false
                            }
                            is Frame.Event -> {
                                val e = frame.event
                                if (frame.sub != sub || e == null) continue
                                if (!acceptable(e, filter)) {
                                    if (++invalid >= MAX_INVALID) {
                                        status = QueryStatus.LIMIT
                                        message = "too many invalid events"
                                        return@withTimeoutOrNull false
                                    }
                                    continue
                                }
                                valid++
                                oldest = minOf(oldest ?: e.createdAt, e.createdAt)
                                if (!found.containsKey(e.id)) {
                                    if (found.size == limits.maxEvents) {
                                        status = QueryStatus.LIMIT
                                        message = "event limit"
                                        return@withTimeoutOrNull false
                                    }
                                    found[e.id] = e
                                }
                            }
                            is Frame.Notice -> message = safeText(frame.message)
                            else -> Unit
                        }
                    }
                    c.send("[\"CLOSE\",\"$sub\"]")
                    if (filter.limit != null || valid < NEXT_PAGE_FROM || oldest == null) break
                    if (found.size == before) {
                        status = QueryStatus.TRUNCATED
                        message = "more than one page with the same second"
                        return@withTimeoutOrNull false
                    }
                    cursor = oldest
                }
                true
            }
            if (done == null && conn == null) {
                status = QueryStatus.UNREACHABLE
                message = "no connection within ${limits.timeoutMs / 1000} s"
            } else if (done == null && status == QueryStatus.COMPLETE) {
                status = QueryStatus.NO_ANSWER
                message = "no end of stored events within ${limits.timeoutMs / 1000} s"
            }
        } finally {
            conn?.close()
        }
        val events = found.values.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id })
        return QueryResult(status, events, message)
    }

    /** Runs [publish] on the first [MAX_CONNECTIONS] distinct URLs at once. [onResult] runs as each one answers. */
    suspend fun publishAll(
        wsUrls: List<String>,
        event: NostrEvent,
        timeoutMs: Long = RELAY_TIME_MS,
        onResult: (String, PublishResult) -> Unit = { _, _ -> },
    ): Map<String, PublishResult> = coroutineScope {
        wsUrls.distinct().take(MAX_CONNECTIONS).map { url ->
            async { url to publish(url, event, timeoutMs).also { onResult(url, it) } }
        }.awaitAll().toMap()
    }

    /** Runs [query] on the first [MAX_CONNECTIONS] distinct URLs at once. [onResult] runs as each one answers. */
    suspend fun queryAll(
        wsUrls: List<String>,
        filter: Filter,
        limits: QueryLimits = QueryLimits(),
        onResult: (String, QueryResult) -> Unit = { _, _ -> },
    ): Map<String, QueryResult> = coroutineScope {
        wsUrls.distinct().take(MAX_CONNECTIONS).map { url ->
            async { url to query(url, filter, limits).also { onResult(url, it) } }
        }.awaitAll().toMap()
    }

    /** The filter first, then size, then the signature (the signature is the expensive check). */
    private fun acceptable(e: NostrEvent, filter: Filter): Boolean =
        filter.matches(e) && Nostr.toJson(e).toByteArray(Charsets.UTF_8).size <= MAX_EVENT_BYTES && Nostr.verify(e)

    private fun randomSub(): String {
        val b = ByteArray(8)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PAGE_LIMIT = 500

        fun httpClient(maxBytes: Long): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(30, TimeUnit.SECONDS)
            .addInterceptor(WebSocketGuard(maxBytes))
            .build()
    }
}

/** Connections for a list, in B1a order: the list's relay set (alphabetical), then the phone's own relays; at most 12, no invalid host. */
fun connectionOrder(listSet: Collection<String>, ownRelays: List<String>): List<String> =
    (listSet.sorted() + ownRelays).mapNotNull { RelayAddress.url(it) }.distinct().take(MAX_CONNECTIONS)
