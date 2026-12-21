package app.grocerylist.relay

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicLong

/** Limits, hostile frames, paging caps, close behaviour and the reader thread, against the in-memory relay. */
@RunWith(RobolectricTestRunner::class)
class RelayHardeningTest {
    private val now = Fx.now()
    private val client = RelayClient()
    private lateinit var relay: TestRelay
    private val filter = Filter(kinds = listOf(GROCERY_KIND))

    @Before fun up() {
        relay = TestRelay { now }.start()
    }

    @After fun down() {
        relay.close()
        val end = System.currentTimeMillis() + 2_000
        while ((client.openSockets.get() != 0 || relay.openConnections != 0) && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(0, client.openSockets.get())
        assertEquals(0, relay.openConnections)
    }

    private fun <T> run(block: suspend () -> T): T = runBlocking { withTimeout(60_000) { block() } }

    private fun heapUsed(): Long { System.gc(); Thread.sleep(50); val r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory() }

    /** Peak heap growth in MB while [block] runs, sampled every 2 ms. */
    private fun <T> peakGrowthMb(block: () -> T): Pair<Double, T> {
        val base = heapUsed()
        val peak = AtomicLong(base)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val sampler = Thread {
            val r = Runtime.getRuntime()
            while (!stop.get()) { peak.set(maxOf(peak.get(), r.totalMemory() - r.freeMemory())); Thread.sleep(2) }
        }
        sampler.start()
        val res = try { block() } finally { stop.set(true); sampler.join() }
        return (peak.get() - base) / 1048576.0 to res
    }

    private fun pagedRelay(n: Int, cap: Int): TestRelay {
        relay.faults.pageCap = cap
        for (i in 0 until n) relay.putUnchecked(Fx.pagedEvent(i))
        return relay
    }

    @Test fun pageCapOfTwentyStillGetsEveryEvent() {
        pagedRelay(100, cap = 20)
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(100, r.events.size)
    }

    @Test fun pageOfNineteenIsTheLastPage() {
        pagedRelay(100, cap = 19)
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(19, r.events.size)
    }

    @Test fun eoseOfAnotherSubscriptionIsIgnored() {
        relay.faults.foreignEoseFirst = true
        for (i in 0 until 5) relay.putUnchecked(Fx.pagedEvent(i))
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(5, r.events.size)
    }

    @Test fun handWrittenFramesGiveTheSameEvents() {
        relay.faults.rawFrames = true
        val stored = (0 until 4).map { Fx.pagedEvent(it) }
        stored.forEach { relay.putUnchecked(it) }
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(stored.map { it.id }.toSet(), r.events.map { it.id }.toSet())
        assertEquals(stored.map { it.content }.toSet(), r.events.map { it.content }.toSet())
    }

    @Test fun relayThatIgnoresCloseStillHasItsSocketClosed() {
        relay.faults.ignoreClose = true
        relay.putUnchecked(Fx.pagedEvent(0))
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        val end = System.currentTimeMillis() + 2_000
        while ((relay.openConnections != 0 || client.openSockets.get() != 0) && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(0, relay.openConnections)
        assertEquals(0, client.openSockets.get())
    }

    @Test fun frameAboveMaxCharsEndsTheQueryWithWhatItHad() {
        relay.putUnchecked(Fx.pagedEvent(0))
        val big = "[\"EVENT\",\"SUB\",{\"content\":\"" + "a".repeat(MAX_FRAME_CHARS + 1) + "\"}]"
        relay.faults.extraFrames = { sub -> sequenceOf(big.replace("SUB", sub)) }
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.LIMIT, r.status)
        assertEquals(1, r.events.size)
    }

    @Test fun publishWithOversizedRefusalIsNotAccepted() {
        relay.faults.oversizedOk = true
        val r = run { client.publish(relay.url, Fx.event(createdAt = now)) }
        assertFalse(r.accepted)
        assertEquals(PublishStatus.DROPPED, r.status)
    }

    @Test fun endlessSmallFramesAreBoundedByTheByteBudget() {
        relay.faults.flood = true
        val (mb, r) = peakGrowthMb { run { client.query(relay.url, filter, QueryLimits(timeoutMs = 10_000)) } }
        val sent = relay.faults.floodBytes.get()
        println("REVIEW_FIX endlessSmallFrames: status=${r.status} floodBytes=$sent peakHeapGrowthMB=%.1f".format(mb))
        assertEquals(QueryStatus.LIMIT, r.status)
        // Not the heap (the collector decides that): the flood ends at the byte budget, so the relay could hand over
        // no more than the budget plus what the sockets hold on each side.
        assertTrue("the relay wrote $sent bytes", sent < MAX_CONNECTION_BYTES + 8L * 1024 * 1024)
    }

    @Test fun giantFrameIsBoundedByTheByteBudget() {
        // built before the measurement, so only the client's memory is measured
        // OkHttp refuses to queue more than 16 MB in one message, so 15 MB is the largest frame this relay can send
        val bytes = ByteArray(15 * 1024 * 1024) { 97 }
        relay.faults.bigBinary = bytes.toByteString()
        val t0 = System.nanoTime()
        val (mb, r) = peakGrowthMb { run { client.query(relay.url, filter, QueryLimits(timeoutMs = 20_000)) } }
        println("REVIEW_FIX giantFrame15MB: status=${r.status} peakHeapGrowthMB=%.1f ms=${(System.nanoTime() - t0) / 1_000_000}".format(mb))
        assertEquals(QueryStatus.LIMIT, r.status)
        assertTrue("heap grew ${"%.1f".format(mb)} MB", mb < 96)
    }

    @Test fun badSignatureFloodEndsAfterFiftyInvalidEvents() {
        val bad = Fx.event(createdAt = now, kind = GROCERY_KIND, d = "list").copy(sig = "00".repeat(64))
        val frame = "[\"EVENT\",\"SUB\"," + Nostr.toJson(bad) + "]"
        relay.faults.extraFrames = { sub -> generateSequence(0) { it + 1 }.take(20_000).map { frame.replace("SUB", sub) } }
        val (mb, r) = peakGrowthMb { run { client.query(relay.url, filter, QueryLimits(timeoutMs = 20_000)) } }
        println("REVIEW_FIX badSignatures20000: status=${r.status} events=${r.events.size} peakHeapGrowthMB=%.1f".format(mb))
        assertEquals(QueryStatus.LIMIT, r.status)
        assertEquals(0, r.events.size)
    }

    @Test fun answerWithCompressionIsRefusedAndNoOfferIsMade() {
        run { client.query(relay.url, filter) }
        assertFalse(relay.compressionOffered.get())
        relay.faults.answerCompression = true
        val r = run { client.publish(relay.url, Fx.event(createdAt = now)) }
        assertEquals(PublishStatus.UNREACHABLE, r.status)
        assertTrue(r.message, r.message.contains("compression"))
    }

    @Test fun readerWaitingOnAFullInboxIsFreedByClose() {
        relay.faults.flood = true
        val conn = run { Connection.open(client.http, relay.url, client.openSockets) }
        assertTrue(conn.connected)
        conn.send("[\"REQ\",\"quiet\",{\"kinds\":[1]}]")
        // nobody reads: the inbox fills and the socket reader waits in trySendBlocking
        val blocked = waitFor(3_000) { readersBlocked() > 0 }
        assertTrue("no reader waited on the full inbox", blocked)
        run { conn.close() }
        val freed = waitFor(2_000) { readersBlocked() == 0 }
        assertTrue("reader still waiting after close: " + blockedStacks(), freed)
        assertEquals(0, client.openSockets.get())
    }

    private fun readersBlocked(): Int = blockedStacks().length.let { if (it == 0) 0 else 1 }

    private fun blockedStacks(): String = Thread.getAllStackTraces().entries
        .filter { (t, st) -> t.isAlive && st.any { it.methodName.contains("trySendBlocking") } }
        .joinToString(" || ") { (t, st) -> t.name + ": " + st.take(6).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName } }

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    @Test fun badAddressIsUnreachableAndOtherRelaysStillAnswer() {
        relay.putUnchecked(Fx.pagedEvent(0))
        val results = run {
            client.queryAll(listOf("wss://relay.example.com:443/", "ws://[::1]:9/", relay.url), Filter(kinds = listOf(2931)))
        }
        assertEquals(QueryStatus.UNREACHABLE, results["wss://relay.example.com:443/"]!!.status)
        assertEquals(QueryStatus.UNREACHABLE, results["ws://[::1]:9/"]!!.status)
        assertEquals(QueryStatus.COMPLETE, results[relay.url]!!.status)
        val p = run { client.publish("http://127.0.0.1:${relay.port}/", Fx.event(createdAt = now)) }
        assertEquals(PublishStatus.UNREACHABLE, p.status)
    }

    @Test fun slowHandshakeEndsAtTheOneBudget() {
        val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        try {
            val start = System.currentTimeMillis()
            val r = run { client.query("ws://127.0.0.1:${ss.localPort}/", Filter(kinds = listOf(2931)), QueryLimits(timeoutMs = 1_000)) }
            val took = System.currentTimeMillis() - start
            assertEquals(QueryStatus.UNREACHABLE, r.status)
            assertTrue("took $took ms", took in 950..1_600)
        } finally {
            ss.close()
        }
    }
}
