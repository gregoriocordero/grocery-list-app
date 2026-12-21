package app.grocerylist.relay

import app.grocerylist.crypto.GROCERY_KIND
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.ConcurrentHashMap

/** Several relays at once: dead and silent relays do not hold up the good ones; at most 12 sockets; clean end on cancel. */
@RunWith(RobolectricTestRunner::class)
class RelayMultiTest {
    private val now = Fx.now()
    private val relays = ArrayList<TestRelay>()

    private fun relay(): TestRelay = TestRelay { now }.start().also { relays.add(it) }

    @After fun down() {
        relays.forEach { it.close() }
    }

    /** A local port with nothing listening on it. */
    private fun deadUrl(): String {
        val r = TestRelay().start()
        val url = r.url
        r.close()
        return url
    }

    private fun <T> run(block: suspend () -> T): T = runBlocking { withTimeout(60_000) { block() } }

    private fun awaitSockets(client: RelayClient) {
        val end = System.currentTimeMillis() + 3_000
        while ((client.openSockets.get() != 0 || relays.any { it.openConnections != 0 }) && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(0, client.openSockets.get())
        relays.forEach { assertEquals("relay ${it.url} still open", 0, it.openConnections) }
    }

    @Test fun twelveRelaysFourDeadTwoSilentGoodOnesAnswerFirst() {
        val client = RelayClient()
        val good = List(6) { relay().also { r -> r.putUnchecked(Fx.event(createdAt = now, kind = GROCERY_KIND, d = "g")) } }
        val silent = List(2) { relay().also { it.faults.silent = true } }
        val dead = List(4) { deadUrl() }
        val urls = good.map { it.url } + silent.map { it.url } + dead
        val answeredAt = ConcurrentHashMap<String, Long>()
        val start = System.nanoTime()
        val results = run {
            client.queryAll(urls, Filter(kinds = listOf(GROCERY_KIND)), QueryLimits(timeoutMs = 2_000)) { url, _ ->
                answeredAt[url] = (System.nanoTime() - start) / 1_000_000
            }
        }
        for (r in good) {
            assertEquals(QueryStatus.COMPLETE, results[r.url]!!.status)
            assertEquals(1, results[r.url]!!.events.size)
            assertTrue("good answered after ${answeredAt[r.url]} ms", answeredAt[r.url]!! < 1_000)
        }
        for (u in dead) assertEquals(QueryStatus.UNREACHABLE, results[u]!!.status)
        for (r in silent) assertEquals(QueryStatus.NO_ANSWER, results[r.url]!!.status)
        assertTrue("all answered after ${(System.nanoTime() - start) / 1_000_000} ms", (System.nanoTime() - start) / 1_000_000 < 4_000)
        awaitSockets(client)
    }

    @Test fun publishToTwelveRelaysWithSilentAndDeadOnes() {
        val client = RelayClient()
        val good = List(6) { relay() }
        val silent = List(2) { relay().also { it.faults.silent = true } }
        val dead = List(4) { deadUrl() }
        val event = Fx.event(createdAt = now)
        val results = run { client.publishAll((good.map { it.url } + silent.map { it.url } + dead), event, timeoutMs = 800) }
        assertTrue(good.all { results[it.url]!!.accepted })
        assertTrue(silent.all { results[it.url]!!.status == PublishStatus.NO_ANSWER })
        assertTrue(dead.all { results[it]!!.status == PublishStatus.UNREACHABLE })
        awaitSockets(client)
    }

    @Test fun thirteenthRelayIsNotConnected() {
        val client = RelayClient()
        val first = List(12) { relay() }
        val thirteenth = relay()
        val results = run { client.queryAll((first + thirteenth).map { it.url }, Filter(kinds = listOf(GROCERY_KIND))) }
        assertEquals(12, results.size)
        assertEquals(0, thirteenth.totalConnections.get())
        assertEquals(12, first.sumOf { it.totalConnections.get() })
        awaitSockets(client)
    }

    @Test fun cancellationInTheMiddleClosesEverySocket() {
        val client = RelayClient()
        val silent = List(3) { relay().also { it.faults.silent = true } }
        val done = run {
            withTimeoutOrNull(300) {
                client.queryAll(silent.map { it.url }, Filter(kinds = listOf(GROCERY_KIND)), QueryLimits(timeoutMs = 30_000))
            }
        }
        assertNull(done)
        awaitSockets(client)
    }

    @Test fun connectionOrderIsSetThenOwnRelaysCappedAtTwelve() {
        val set = listOf("relay.c.example", "relay.a.example", "relay.b.example")
        val own = listOf("relay.z.example", "10.0.2.2", "relay.a.example")
        val order = connectionOrder(set, own)
        assertEquals(listOf("wss://relay.a.example/", "wss://relay.b.example/", "wss://relay.c.example/", "wss://relay.z.example/"), order)
        val many = (1..20).map { "relay$it.example.com" }
        assertEquals(12, connectionOrder(many, emptyList()).size)
        assertEquals(many.sorted().take(12).map { "wss://$it/" }, connectionOrder(many, emptyList()))
    }

    /** The timing-sensitive scenario, five rounds in a row in one run. */
    @Test fun timingScenarioPassesFiveRoundsInARow() {
        repeat(5) { i ->
            val client = RelayClient()
            val good = List(3) { relay() }
            val silent = List(2) { relay().also { it.faults.silent = true } }
            val dead = List(4) { deadUrl() }
            val start = System.nanoTime()
            val answered = ConcurrentHashMap<String, Long>()
            val results = run {
                client.queryAll(good.map { it.url } + silent.map { it.url } + dead, Filter(kinds = listOf(GROCERY_KIND)),
                    QueryLimits(timeoutMs = 600)) { url, _ -> answered[url] = (System.nanoTime() - start) / 1_000_000 }
            }
            for (r in good) assertEquals("run $i", QueryStatus.COMPLETE, results[r.url]!!.status)
            for (r in good) assertTrue("run $i: ${answered[r.url]} ms", answered[r.url]!! < 1_000)
            awaitSockets(client)
            relays.forEach { it.close() }
            relays.clear()
        }
    }
}
