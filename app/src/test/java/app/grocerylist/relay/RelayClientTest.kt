package app.grocerylist.relay

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Publish, query and the checks on every event, against the in-memory relay on 127.0.0.1. */
@RunWith(RobolectricTestRunner::class)
class RelayClientTest {
    private val now = Fx.now()
    private val client = RelayClient()
    private lateinit var relay: TestRelay

    @Before fun up() {
        relay = TestRelay { now }.start()
    }

    @After fun down() {
        relay.close()
        awaitSockets()
    }

    private fun <T> run(block: suspend () -> T): T = runBlocking { withTimeout(30_000) { block() } }

    private fun awaitSockets() {
        val end = System.currentTimeMillis() + 2_000
        while ((client.openSockets.get() != 0 || relay.openConnections != 0) && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(0, client.openSockets.get())
        assertEquals(0, relay.openConnections)
    }

    private fun publish(e: NostrEvent, timeoutMs: Long = 5_000) = run { client.publish(relay.url, e, timeoutMs) }

    @Test fun publishAcceptedThenDuplicate() {
        val e = Fx.event()
        assertEquals(PublishStatus.ACCEPTED, publish(e).status)
        assertEquals(PublishStatus.DUPLICATE, publish(e).status)
        assertEquals(1, relay.storedCount)
    }

    @Test fun refusalCarriesTheRelayReason() {
        relay.faults.refuseAll = true
        val r = publish(Fx.event())
        assertEquals(PublishStatus.REFUSED, r.status)
        assertTrue(r.message, r.message.startsWith("rate-limited:"))
    }

    @Test fun authRequiredIsShownAsRefusal() {
        relay.faults.authRequired = true
        val r = publish(Fx.event())
        assertEquals(PublishStatus.REFUSED, r.status)
        assertTrue(r.message, r.message.startsWith("auth-required:"))
        assertEquals(QueryStatus.CLOSED, run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }.status)
    }

    @Test fun badSignatureAndBadIdAreRefused() {
        val good = Fx.event()
        assertEquals("invalid: bad signature", publish(good.copy(sig = "00".repeat(64))).message)
        assertEquals("invalid: event id does not match", publish(good.copy(content = "changed")).message)
        assertEquals(0, relay.storedCount)
    }

    @Test fun eventAt65536BytesIsAcceptedAndOneMoreIsRefused() {
        val exact = Fx.eventOfBytes(65_536)
        assertEquals(65_536, Nostr.toJson(exact).toByteArray(Charsets.UTF_8).size)
        assertEquals(PublishStatus.ACCEPTED, publish(exact).status)
        val over = Fx.eventOfBytes(65_537)
        val r = publish(over)
        assertEquals(PublishStatus.REFUSED, r.status)
        assertEquals("invalid: event too large", r.message)
    }

    @Test fun createdAtNineHundredSecondsAheadIsTheLimit() {
        assertEquals(PublishStatus.ACCEPTED, publish(Fx.event(createdAt = now + 899)).status)
        val r = publish(Fx.event(createdAt = now + 901))
        assertEquals(PublishStatus.REFUSED, r.status)
    }

    @Test fun publishTimeLimitIsKeptWithin500Ms() {
        relay.faults.silent = true
        val start = System.currentTimeMillis()
        assertEquals(PublishStatus.NO_ANSWER, publish(Fx.event(), timeoutMs = 1_000).status)
        val took = System.currentTimeMillis() - start
        assertTrue("took $took ms", took in 950..1_500)
    }

    @Test fun closedPortIsNotReachable() {
        val port = TestRelay().start().also { it.close() }.port
        val r = run { client.publish("ws://127.0.0.1:$port/", Fx.event()) }
        assertEquals(PublishStatus.UNREACHABLE, r.status)
    }

    @Test fun droppedConnectionIsReported() {
        relay.faults.dropConnection = true
        assertEquals(PublishStatus.DROPPED, publish(Fx.event()).status)
        assertEquals(QueryStatus.DROPPED, run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }.status)
    }

    @Test fun queryFiltersKindsAuthorsDTagsTimeAndLimit() {
        val a = Fx.key()
        val b = Fx.key()
        val e1 = Fx.event(a, now - 50, GROCERY_KIND, "x")
        val e2 = Fx.event(a, now - 40, GROCERY_KIND, "y")
        val e3 = Fx.event(b, now - 30, GROCERY_KIND, "x")
        val e4 = Fx.event(a, now - 20, 2931, null)
        listOf(e1, e2, e3, e4).forEach { relay.putUnchecked(it) }
        fun ids(f: Filter) = run { client.query(relay.url, f) }.also { assertEquals(QueryStatus.COMPLETE, it.status) }.events.map { it.id }
        assertEquals(listOf(e3.id, e1.id), ids(Filter(kinds = listOf(GROCERY_KIND), dTags = listOf("x"))))
        assertEquals(listOf(e2.id, e1.id), ids(Filter(authors = listOf(e1.pubkey), kinds = listOf(GROCERY_KIND))))
        assertEquals(listOf(e4.id), ids(Filter(kinds = listOf(2931))))
        assertEquals(listOf(e3.id, e2.id), ids(Filter(since = now - 45, until = now - 25, kinds = listOf(GROCERY_KIND))))
        assertEquals(listOf(e4.id), ids(Filter(kinds = listOf(GROCERY_KIND, 2931), limit = 1)))
        assertEquals(listOf(e1.id), ids(Filter(ids = listOf(e1.id))))
    }

    /** 1,200 events; 300 of them share one second and a page boundary falls among them. Each id must come back exactly once. */
    @Test fun pagesReturnEveryEventOnceWhenSecondsAreShared() {
        val a = Fx.key()
        val all = ArrayList<NostrEvent>()
        for (i in 0 until 900) all.add(Fx.event(a, now - 1000 - i / 3, 2931, null, "e$i"))
        for (i in 900 until 1200) all.add(Fx.event(a, now - 500, 2931, null, "e$i"))
        all.forEach { relay.putUnchecked(it) }
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(1_200, r.events.size)
        assertEquals(all.map { it.id }.toSet(), r.events.map { it.id }.toSet())
        assertEquals(r.events.map { it.id }.distinct().size, r.events.size)
    }

    @Test fun moreThanOnePageWithTheSameSecondIsTruncated() {
        val a = Fx.key()
        for (i in 0 until 600) relay.putUnchecked(Fx.event(a, now - 500, 2931, null, "e$i"))
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.TRUNCATED, r.status)
        assertEquals(500, r.events.size)
    }

    @Test fun forgedEventsAreDropped() {
        for (i in 0 until 5) relay.putUnchecked(Fx.event(createdAt = now - i, kind = 2931, d = null))
        relay.faults.forgedEvents = true
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(0, r.events.size)
    }

    @Test fun eventsThatDoNotMatchTheFilterAreDropped() {
        for (i in 0 until 3) relay.putUnchecked(Fx.event(createdAt = now - i, kind = 2931, d = null))
        for (i in 0 until 2) relay.putUnchecked(Fx.event(createdAt = now - i, kind = GROCERY_KIND))
        relay.faults.mismatchedEvents = true
        val r = run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }
        assertEquals(2, r.events.size)
        assertTrue(r.events.all { it.kind == GROCERY_KIND })
    }

    @Test fun eventsDeliveredTwiceOutOfOrderAreCountedOnce() {
        for (i in 0 until 10) relay.putUnchecked(Fx.event(createdAt = now - i, kind = 2931, d = null))
        relay.faults.duplicateAndReverse = true
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(10, r.events.size)
        assertEquals(10, r.events.map { it.id }.distinct().size)
        assertEquals(r.events.sortedByDescending { it.createdAt }, r.events)
    }

    @Test fun withheldEventsGiveNoEventsButTheQueryEnds() {
        relay.putUnchecked(Fx.event(kind = 2931, d = null))
        relay.faults.withholdEvents = true
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.COMPLETE, r.status)
        assertEquals(0, r.events.size)
    }

    @Test fun olderVersionIsStillVerifiedButIsReturnedOnlyWhenRelayDoesIt() {
        val a = Fx.key()
        val old = Fx.event(a, now - 20, d = "x", content = "old")
        val new = Fx.event(a, now - 10, d = "x", content = "new")
        assertEquals(PublishStatus.ACCEPTED, publish(old).status)
        assertEquals(PublishStatus.ACCEPTED, publish(new).status)
        assertEquals(listOf(new.id), run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }.events.map { it.id })
        relay.faults.olderVersions = true
        val both = run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }.events.map { it.id }
        assertEquals(setOf(old.id, new.id), both.toSet())
    }

    @Test fun newestWinsThenLowestIdThenOlderIgnored() {
        val a = Fx.key()
        val oldV = Fx.event(a, now - 20, d = "x", content = "a")
        val newV = Fx.event(a, now - 10, d = "x", content = "b")
        assertEquals(PublishStatus.ACCEPTED, publish(newV).status)
        assertTrue(publish(oldV).accepted)
        assertEquals(listOf(newV.id), stored("x"))
        assertEquals(listOf(newV.id), stored("x"))

        val t1 = Fx.event(a, now - 5, d = "tie", content = "p")
        val t2 = Fx.event(a, now - 5, d = "tie", content = "q")
        val low = if (t1.id < t2.id) t1 else t2
        val high = if (t1.id < t2.id) t2 else t1
        publish(high)
        publish(low)
        assertEquals(listOf(low.id), stored("tie"))
        publish(high)
        assertEquals(listOf(low.id), stored("tie"))
    }

    private fun stored(d: String): List<String> =
        run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(d))) }.events.map { it.id }

    @Test fun eventTheRelayWouldRefuseIsDroppedByTheClient() {
        relay.putUnchecked(Fx.eventOfBytes(65_537, createdAt = now))
        relay.putUnchecked(Fx.eventOfBytes(65_536, createdAt = now))
        val r = run { client.query(relay.url, Filter(kinds = listOf(GROCERY_KIND))) }
        assertEquals(1, r.events.size)
        assertEquals(65_536, Nostr.toJson(r.events[0]).toByteArray().size)
    }

    @Test fun byteBudgetStopsTheQuery() {
        for (i in 0 until 50) relay.putUnchecked(Fx.event(createdAt = now - i, kind = 2931, d = null, content = "z".repeat(200)))
        val r = run { RelayClient(maxBytesPerConnection = 2_000).query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.LIMIT, r.status)
    }

    @Test fun eventBudgetStopsTheQuery() {
        for (i in 0 until 50) relay.putUnchecked(Fx.event(createdAt = now - i, kind = 2931, d = null))
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931)), QueryLimits(maxEvents = 10)) }
        assertEquals(QueryStatus.LIMIT, r.status)
        assertEquals(10, r.events.size)
    }

    @Test fun refusedQueryIsClosedWithReason() {
        relay.faults.refuseAll = true
        val r = run { client.query(relay.url, Filter(kinds = listOf(2931))) }
        assertEquals(QueryStatus.CLOSED, r.status)
        assertTrue(r.message, r.message.startsWith("rate-limited:"))
    }

    @Test fun liveEventsArePushedToAnOpenSubscription() {
        val raw = okhttp3.OkHttpClient()
        val got = java.util.concurrent.LinkedBlockingQueue<String>()
        val eose = java.util.concurrent.CountDownLatch(1)
        val socket = raw.newWebSocket(
            okhttp3.Request.Builder().url(relay.url).build(),
            object : okhttp3.WebSocketListener() {
                override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                    if (text.startsWith("[\"EOSE\"")) eose.countDown() else got.add(text)
                }
            },
        )
        try {
            socket.send("[\"REQ\",\"live\",{\"kinds\":[2931]}]")
            assertTrue(eose.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val match = Fx.event(kind = 2931, d = null, content = "push")
            assertEquals(PublishStatus.ACCEPTED, publish(match).status)
            assertEquals(PublishStatus.ACCEPTED, publish(Fx.event(kind = 1, d = null)).status)
            val first = got.poll(2, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(first, first != null && first.contains(match.id))
            assertEquals(null, got.poll(300, java.util.concurrent.TimeUnit.MILLISECONDS))
        } finally {
            socket.cancel()
        }
    }

}
