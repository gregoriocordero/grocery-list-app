package app.grocerylist.relay

import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * In-memory NIP-01 relay for tests, on 127.0.0.1 only. Behaviour copied from the relay test (strfry answers) and B9:
 * EVENT with OK (id, signature, size, created_at), REQ with filters, EOSE, CLOSE, live push, addressable replacement.
 * Fault switches in [faults] change what it sends. Its filter matching is its own, not [Filter.matches].
 */
class TestRelay(private val clock: () -> Long = { System.currentTimeMillis() / 1000 }) : Closeable {
    /** Test switches. Change them at any time; they apply to the next message. */
    class Faults {
        @Volatile var delayMs = 0L
        @Volatile var silent = false
        @Volatile var dropConnection = false
        @Volatile var refuseAll = false
        @Volatile var withholdEvents = false
        @Volatile var olderVersions = false
        @Volatile var mismatchedEvents = false
        @Volatile var forgedEvents = false
        @Volatile var duplicateAndReverse = false
        @Volatile var authRequired = false
        /** Most events per REQ page; 0 means the relay's own cap of 500. */
        @Volatile var pageCap = 0
        @Volatile var ignoreClose = false
        /** Sends EOSE for another subscription before the answer. */
        @Volatile var foreignEoseFirst = false
        /** Writes event frames by hand: spaces, other key order, \u escapes, unknown keys. */
        @Volatile var rawFrames = false
        /** Frames sent after the events of a REQ, built from its subscription id. */
        @Volatile var extraFrames: ((String) -> Sequence<String>)? = null
        /** A binary frame of prebuilt bytes, sent after the events of each REQ (built outside any measurement). */
        @Volatile var bigBinary: okio.ByteString? = null
        /** Sends NOTICE frames without end on every REQ, until the client goes. */
        @Volatile var flood = false
        /** Bytes of the flood the relay handed to its socket before the client went (counted here, not on the heap). */
        val floodBytes = AtomicLong()
        /** Answers the upgrade with permessage-deflate. */
        @Volatile var answerCompression = false
        /** Answers every EVENT with a 1 MB OK reason, then OK true. */
        @Volatile var oversizedOk = false
    }

    val faults = Faults()

    /** Set when a client offered compression in its upgrade request. */
    val compressionOffered = java.util.concurrent.atomic.AtomicBoolean(false)
    private val server = MockWebServer()
    private val lock = Any()
    private val events = LinkedHashMap<String, NostrEvent>()       // current events by id
    private val replaced = ArrayList<NostrEvent>()                  // addressable versions that lost
    private val sessions = CopyOnWriteArrayList<Session>()

    /** Connections opened and not yet closed. */
    val openConnections: Int get() = sessions.size

    /** Connections ever opened. */
    val totalConnections = AtomicInteger()

    /** Stored (current) events. */
    val storedCount: Int get() = synchronized(lock) { events.size }

    val port: Int get() = server.port

    /** ws://127.0.0.1:PORT/ */
    val url: String get() = "ws://127.0.0.1:${server.port}/"

    fun start(port: Int = 0): TestRelay {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.headers["Sec-WebSocket-Extensions"] != null) compressionOffered.set(true)
                val b = MockResponse.Builder()
                if (faults.answerCompression) b.addHeader("Sec-WebSocket-Extensions", "permessage-deflate")
                return b.webSocketUpgrade(Session()).build()
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), port)
        return this
    }

    /** Stores [e] without any check. For tests of the client's own checks only. */
    fun putUnchecked(e: NostrEvent) = synchronized(lock) { events[e.id] = e }

    /** Removes every stored event, current and replaced. */
    fun forgetAll() = synchronized(lock) {
        events.clear()
        replaced.clear()
    }

    override fun close() {
        for (s in sessions) s.cancel()
        server.close()
    }

    private inner class Session : WebSocketListener() {
        private val subs = ConcurrentHashMap<String, List<JSONObject>>()
        private lateinit var ws: WebSocket

        fun cancel() {
            if (this::ws.isInitialized) runCatching { ws.close(1001, "test over") }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            ws = webSocket
            totalConnections.incrementAndGet()
            sessions.add(this)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sessions.remove(this)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            sessions.remove(this)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (faults.dropConnection) return webSocket.cancel()
            if (faults.delayMs > 0) Thread.sleep(faults.delayMs)
            if (faults.silent) return
            val msg = try {
                JSONTokener(text).nextValue() as? JSONArray
            } catch (e: Exception) {
                null
            }
            when (msg?.optString(0)) {
                "EVENT" -> event(msg)
                "REQ" -> req(msg)
                "CLOSE" -> if (!faults.ignoreClose) subs.remove(msg.optString(1))
                else -> send(JSONArray().put("NOTICE").put("error: unsupported message").toString())
            }
        }

        private fun send(text: String): Boolean = ws.send(text)

        private fun event(msg: JSONArray) {
            val e = Nostr.fromJsonObject(msg.optJSONObject(1) ?: JSONObject())
            if (e == null) return ok("", false, "invalid: could not parse event")
            if (faults.refuseAll) return ok(e.id, false, "rate-limited: test relay refuses everything")
            if (faults.authRequired) return ok(e.id, false, "auth-required: this relay needs AUTH")
            if (faults.oversizedOk) {
                ok(e.id, false, "x".repeat(1_000_000))
                return ok(e.id, true, "")
            }
            val size = Nostr.toJson(e).toByteArray(Charsets.UTF_8).size
            if (size > MAX_EVENT_BYTES) return ok(e.id, false, "invalid: event too large")
            if (!Nostr.verify(e)) {
                val idOk = Hex.encode(Nostr.id(e.pubkey, e.createdAt, e.kind, e.tags, e.content)) == e.id
                return ok(e.id, false, if (idOk) "invalid: bad signature" else "invalid: event id does not match")
            }
            if (e.createdAt > clock() + MAX_FUTURE_S) return ok(e.id, false, "invalid: created_at too far in the future")
            val (fresh, live) = synchronized(lock) { store(e) }
            ok(e.id, true, if (fresh) "" else "duplicate: already have this event")
            if (fresh) for (s in sessions) s.push(e, live)
        }

        /** Stores [e]; returns (is new, and is live to push). Newer addressable version wins, tie: lower id. */
        private fun store(e: NostrEvent): Pair<Boolean, Boolean> {
            if (events.containsKey(e.id) || replaced.any { it.id == e.id }) return false to false
            if (e.kind !in ADDRESSABLE) {
                events[e.id] = e
                return true to true
            }
            val d = dValue(e)
            val old = events.values.firstOrNull { it.kind == e.kind && it.pubkey == e.pubkey && dValue(it) == d }
            if (old == null) {
                events[e.id] = e
                return true to true
            }
            val newer = e.createdAt > old.createdAt || (e.createdAt == old.createdAt && e.id < old.id)
            if (!newer) return false to false
            events.remove(old.id)
            replaced.add(old)
            events[e.id] = e
            return true to true
        }

        private fun ok(id: String, accepted: Boolean, message: String) {
            if (faults.silent) return
            send(JSONArray().put("OK").put(id).put(accepted).put(message).toString())
        }

        private fun req(msg: JSONArray) {
            val sub = msg.optString(1)
            if (faults.refuseAll) { send(JSONArray().put("CLOSED").put(sub).put("rate-limited: test relay refuses everything").toString()); return }
            if (faults.authRequired) { send(JSONArray().put("CLOSED").put(sub).put("auth-required: this relay needs AUTH").toString()); return }
            val filters = (2 until msg.length()).map { msg.getJSONObject(it) }
            subs[sub] = filters
            if (faults.foreignEoseFirst) send(JSONArray().put("EOSE").put("other-sub").toString())
            val picked = synchronized(lock) { pick(filters) }.let { if (faults.pageCap > 0) it.take(faults.pageCap) else it }
            if (!faults.withholdEvents) {
                val list = if (faults.duplicateAndReverse) (picked.reversed() + picked) else picked
                for (e in list) send(eventFrame(sub, e))
                if (faults.mismatchedEvents) {
                    for (e in synchronized(lock) { events.values.filter { e -> filters.none { matches(e, it) } }.take(3) }) {
                        send(eventFrame(sub, e))
                    }
                }
            }
            faults.extraFrames?.invoke(sub)?.forEach { if (!send(it)) return@forEach }
            faults.bigBinary?.let { ws.send(it) }
            if (faults.flood) {
                // paced by the relay's own outgoing queue, so the relay's memory stays out of the client's measurement
                Thread {
                    while (true) {
                        if (ws.queueSize() > 64 * 1024) { Thread.sleep(1); continue }
                        val frame = JSONArray().put("NOTICE").put("x").toString()
                        if (!send(frame)) break
                        faults.floodBytes.addAndGet(frame.toByteArray().size.toLong())
                    }
                }.apply { isDaemon = true }.start()
                return // a flooding relay never ends the query
            }
            send(JSONArray().put("EOSE").put(sub).toString())
        }

        /** Newest first (ties: lowest id), per filter, union, cut to each filter's limit (cap 500). */
        private fun pick(filters: List<JSONObject>): List<NostrEvent> {
            val out = LinkedHashMap<String, NostrEvent>()
            for (f in filters) {
                val limit = minOf(f.optInt("limit", MAX_LIMIT), MAX_LIMIT)
                val all = (events.values + if (faults.olderVersions) replaced else emptyList())
                    .filter { matches(it, f) }
                    .sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id })
                for (e in all.take(limit)) out[e.id] = e
            }
            return out.values.toList()
        }

        private fun eventFrame(sub: String, e: NostrEvent): String {
            val sent = if (faults.forgedEvents) e.copy(content = e.content + "!") else e
            if (faults.rawFrames) return "[ \"EVENT\" , \"$sub\" , ${handWritten(sent)} ]"
            return JSONArray().put("EVENT").put(sub).put(JSONObject(Nostr.toJson(sent))).toString()
        }

        /** Live push: a stored event goes to every open subscription that matches it. */
        fun push(e: NostrEvent, live: Boolean) {
            if (!live || faults.silent || faults.withholdEvents) return
            for ((sub, filters) in subs.toList()) {
                if (filters.any { matches(e, it) }) send(eventFrame(sub, e))
            }
        }
    }

    /** The same event as JSON written by hand: spaces, another key order, an unknown key, every content character as \\uXXXX. */
    private fun handWritten(e: NostrEvent): String {
        fun esc(v: String) = v.map { c -> if (c.isLetterOrDigit() && c.code < 128) "$c" else "\\u%04x".format(c.code) }.joinToString("")
        val tags = e.tags.joinToString(" , ", "[ ", " ]") { t -> t.joinToString(" , ", "[ ", " ]") { "\"" + esc(it) + "\"" } }
        return "{ \"sig\" : \"${e.sig}\" , \"x-extra\" : [ 1 , { \"a\" : null } ] , \"content\" : \"${esc(e.content)}\" , " +
            "\"tags\" : $tags , \"pubkey\" : \"${e.pubkey}\" , \"created_at\" : ${e.createdAt} , \"id\" : \"${e.id}\" , \"kind\" : ${e.kind} }"
    }

    private fun matches(e: NostrEvent, f: JSONObject): Boolean {
        fun strings(key: String): List<String>? = f.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }
        val kinds = f.optJSONArray("kinds")?.let { a -> (0 until a.length()).map { a.getLong(it) } }
        val authors = strings("authors")
        val ids = strings("ids")
        val d = strings("#d")
        return (kinds == null || e.kind.toLong() in kinds) &&
            (authors == null || e.pubkey in authors) &&
            (ids == null || e.id in ids) &&
            (d == null || e.tags.any { it.size >= 2 && it[0] == "d" && it[1] in d }) &&
            (!f.has("since") || e.createdAt >= f.getLong("since")) &&
            (!f.has("until") || e.createdAt <= f.getLong("until"))
    }

    companion object {
        const val MAX_EVENT_BYTES = 65_536
        const val MAX_FUTURE_S = 900
        const val MAX_LIMIT = 500
        val ADDRESSABLE = 30_000..39_999

        fun dValue(e: NostrEvent): String = e.tags.firstOrNull { it.isNotEmpty() && it[0] == "d" }?.getOrNull(1) ?: ""
    }
}
