package app.grocerylist.relay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.ForwardingSource
import okio.Sink
import okio.Socket
import okio.Source
import java.io.IOException
import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Bytes one connection may send, counted on the socket. Any single query or publish stays under it. */
const val MAX_CONNECTION_BYTES = 4L * 1024 * 1024

/** Frames the reader may hold. When full, the reader waits, so TCP slows the relay down. */
private const val INBOX = 32

private const val CLOSE_WAIT_MS = 500L

/** Thrown when a relay sends more than [MAX_CONNECTION_BYTES] on one connection. */
internal class ByteBudgetExceeded : IOException("relay sent more than the byte budget")

/** Thrown when one frame is longer than [MAX_FRAME_CHARS]. */
internal class FrameTooLarge : IOException("relay frame too large")

private val NORMAL_END = IOException("closed")

/**
 * One WebSocket to one relay. A failed one has [connected] false and [reason] set; it never throws.
 * Frames come out of [next] in order. [close] leaves the socket closed and is called once.
 */
internal class Connection private constructor(
    private val socket: WebSocket?,
    private val inbox: Channel<String>,
    private val closed: CompletableDeferred<Unit>,
    private val ended: AtomicReference<Throwable?>,
    private val open: AtomicInteger,
    val reason: String,
) {
    val connected: Boolean get() = socket != null

    /** Why the socket ended: [ByteBudgetExceeded], [FrameTooLarge], any other failure, or null while open. */
    val failure: Throwable? get() = ended.get()?.takeIf { it !== NORMAL_END }

    /** Next frame, or null once the socket has ended. */
    suspend fun next(): String? = inbox.receiveCatching().getOrNull()

    fun send(text: String): Boolean = socket?.send(text) ?: false

    /** Normal close, then cancel. Runs even when the caller was cancelled, so no socket is left behind. */
    suspend fun close() = withContext(NonCancellable) {
        if (socket == null) return@withContext
        inbox.cancel() // wakes a reader that waits for room; a closed channel would leave it waiting
        socket.close(1000, null)
        withTimeoutOrNull(CLOSE_WAIT_MS) { closed.await() }
        socket.cancel()
        open.decrementAndGet()
    }

    companion object {
        /** Connects; suspends until open or failed. The caller's time limit covers this wait. */
        suspend fun open(http: OkHttpClient, wsUrl: String, open: AtomicInteger): Connection {
            val inbox = Channel<String>(INBOX)
            val opened = CompletableDeferred<Boolean>()
            val closed = CompletableDeferred<Unit>()
            val ended = AtomicReference<Throwable?>(null)
            fun finish(t: Throwable?) {
                ended.compareAndSet(null, t ?: NORMAL_END)
                inbox.close()
                closed.complete(Unit)
                opened.complete(false)
            }
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > MAX_FRAME_CHARS) {
                        finish(FrameTooLarge())
                        webSocket.cancel()
                        return
                    }
                    runCatching { inbox.trySendBlocking(text) } // waits while full; fails once cancelled
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish(t)

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(null)
            }
            if (!RelayAddress.accepts(wsUrl)) return failed("address not allowed", inbox, closed, ended, open)
            val socket = try {
                http.newWebSocket(Request.Builder().url(RelayAddress.httpUrl(wsUrl)).header("User-Agent", "GroceryList").build(), listener)
            } catch (e: Exception) {
                return failed("not reachable", inbox, closed, ended, open)
            }
            var ok = false
            try {
                ok = opened.await()
            } finally {
                if (!ok) socket.cancel()
            }
            if (!ok) return failed(ended.get()?.message ?: "not reachable", inbox, closed, ended, open)
            open.incrementAndGet()
            return Connection(socket, inbox, closed, ended, open, "")
        }

        private fun failed(reason: String, inbox: Channel<String>, closed: CompletableDeferred<Unit>, ended: AtomicReference<Throwable?>, open: AtomicInteger) =
            Connection(null, inbox, closed, ended, open, reason)
    }
}

/** Counts the bytes a relay sends on one connection. Above the budget, the read fails and the socket ends. */
internal class BudgetSocket(private val inner: Socket, private val maxBytes: Long) : Socket {
    override val source: Source = object : ForwardingSource(inner.source) {
        private var used = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            val n = super.read(sink, byteCount)
            if (n > 0) {
                used += n
                if (used > maxBytes) throw ByteBudgetExceeded()
            }
            return n
        }
    }

    override val sink: Sink get() = inner.sink

    override fun cancel() = inner.cancel()
}

/**
 * Application interceptor for WebSocket calls. Removes the compression offer from the request, refuses a
 * relay that answers with compression (a small compressed frame could grow in memory), and puts the byte budget
 * on the socket. OkHttp 5 reads the socket from `Response.socket()`, so the wrapped socket is the one it reads.
 */
internal class WebSocketGuard(private val maxBytes: Long) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder().removeHeader("Sec-WebSocket-Extensions").build()
        val response = chain.proceed(request)
        if (response.code != 101) return response
        if (response.header("Sec-WebSocket-Extensions") != null) throw ProtocolException("relay answered with compression")
        val raw = response.socket ?: throw ProtocolException("no socket for the upgraded connection")
        return response.newBuilder().socket(BudgetSocket(raw, maxBytes)).build()
    }
}
