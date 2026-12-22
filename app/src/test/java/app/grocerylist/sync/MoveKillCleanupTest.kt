package app.grocerylist.sync

import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** A move that is killed at each write step, then cancelled: one clean-up round must end it. Invented data. */
@RunWith(RobolectricTestRunner::class)
class MoveKillCleanupTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private var run = 0
    private lateinit var relays: FakeRelays
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private val steps = listOf("locked", "sealed", "published", "slot", "code", "events")

    private fun fresh() {
        run++
        relays = FakeRelays(Random(run))
        c = Cluster(File(tmp.root, "run$run"), Cluster.ctx(), relays, 30L + run) { now }
        c.setUp()
        relays.relayNow = { 1_800_000_000L + 7200 } // the relays keep the true time when a phone's clock moves
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun slot(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.move

    private fun qr(): String {
        val bytes = c.secretOf(90 + run)
        val n = Phone(c.keyOf(bytes), bytes, File(tmp.root, "new$run").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
        return (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.receive(hosts) } as MoveIn.Receive.Ready).qr
    }

    /** Kills the start at [step]; the "restart" is a new MoveOut over the same files. */
    private fun killAt(step: String, advance: Long = 0): Phone {
        fresh()
        val old = c.phones[1]
        val qr = qr()
        var fired = false
        old.hook = { if (!fired && it == step) { fired = true; throw Crash(step) } }
        try { runBlocking { outOf(old).start(qr, emptyList()) } } catch (e: Crash) { }
        old.hook = {}
        now += advance
        return old
    }

    @Test
    fun cancelAfterKillAtEachStepEndsInOneRound() {
        for (step in steps) for (advance in listOf(0L, 1L, 60L)) {
            val old = killAt(step, advance)
            val out = outOf(old)
            assertTrue("$step: cancel", runBlocking { out.cancel() })
            assertTrue("$step +$advance: still open after cancel: ${slot(old)}", slot(old) == null || runBlocking { out.finishCleanup() })
            assertNull("$step +$advance", slot(old))
            assertFalse(runBlocking { out.cleanupPending() })
        }
    }

    @Test
    fun cleanupTwiceInTheSameSecondEnds() {
        val old = killAt("events")
        val out = outOf(old)
        relays.relays.values.forEach { it.silent = true }
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { out.cancelResult(anyway = true) })
        relays.relays.values.first().silent = false
        assertFalse(runBlocking { out.finishCleanup() })
        relays.healthy()
        assertTrue(runBlocking { out.finishCleanup() })
        assertNull(slot(old))
    }

    /** The public keys of the throwaway signers of the open move slot. */
    private fun signersOf(p: Phone): List<String> =
        ((slot(p) as MoveSlot.Out).signers).map { app.grocerylist.crypto.Hex.encode(app.grocerylist.crypto.Schnorr.publicKey(app.grocerylist.crypto.SecretKey.fromBytes(it)!!)) }

    /** Relay URLs that still hold a move event with content, by those signers. */
    private fun holdingPayload(pubs: List<String>): List<String> = relays.relays.filter { (_, r) ->
        r.query(app.grocerylist.relay.Filter(kinds = listOf(app.grocerylist.crypto.GROCERY_KIND)), Random(1)).events
            .any { it.pubkey in pubs && it.content.isNotEmpty() }
    }.keys.toList()

    /** The clock of the phone was set back after the move events were made: the empty events must still replace them. */
    @Test
    fun cancelEndsWhenTheClockWasSetBack() {
        val old = killAt("events")
        val pubs = signersOf(old)
        assertTrue(holdingPayload(pubs).isNotEmpty())
        now -= 3600
        val out = outOf(old)
        assertTrue("cancel", runBlocking { out.cancel() })
        assertTrue("one more round ends it: ${slot(old)}", slot(old) == null || runBlocking { out.finishCleanup() })
        assertNull(slot(old))
        assertEquals("no relay keeps the payload", emptyList<String>(), holdingPayload(pubs))
    }

    /** A relay that holds our own newer empty event refuses the older one: that is done, not a failure. */
    @Test
    fun relayWithOurNewerEmptyEventCountsAsDone() {
        val old = killAt("events")
        val out = outOf(old)
        val b = relays.relay("wss://relay-b.example/")
        val c3 = relays.relay("wss://relay-c.example/")
        b.silent = true; c3.silent = true
        now += 100
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { out.cancelResult() }) // relay a took the empty event at now + 1
        b.silent = false; c3.silent = false
        now -= 100 // a clock that went back: relay a refuses our older empty event
        assertTrue("ends", runBlocking { out.finishCleanup() })
        assertNull(slot(old))
    }

    /** A relay that refuses and still holds the payload never counts as closed. */
    @Test
    fun relayThatKeepsThePayloadKeepsTheCleanupOpen() {
        val old = killAt("events")
        val pubs = signersOf(old)
        val out = outOf(old)
        relays.relay("wss://relay-a.example/").refuse = true // up, answers queries, takes nothing
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { out.cancelResult() })
        now += 1000
        assertEquals(false, runBlocking { out.finishCleanup() })
        assertTrue(slot(old) is MoveSlot.Retired)
        assertEquals(listOf("wss://relay-a.example/"), holdingPayload(pubs))
        relays.healthy()
        assertTrue(runBlocking { out.finishCleanup() })
        assertNull(slot(old))
        assertEquals(emptyList<String>(), holdingPayload(pubs))
    }

    /** Callers at once (start-up, foreground, page, worker) on a clock that ticks: the slot ends and no payload stays. */
    @Test
    fun cleanupsAtOnceEndWithATickingClock() {
        val old = killAt("events")
        val pubs = signersOf(old)
        relays.relays.values.forEach { it.silent = true }
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { outOf(old).cancelResult(anyway = true) })
        relays.healthy()
        var tick = now
        val clock = { synchronized(this) { tick += 1; tick } }
        val outs = List(4) { MoveOut(old.store, old.keys, old.sync, clock, c.rnd) { } }
        runBlocking { outs.map { o -> async(kotlinx.coroutines.Dispatchers.Default) { o.finishCleanup() } }.forEach { it.await() } }
        assertNull(slot(old))
        assertEquals(emptyList<String>(), holdingPayload(pubs))
    }

    /** A relay that refuses every write and never held the payload: nothing to read there, so it counts as told. */
    @Test
    fun relayThatRefusesEveryWriteAndHoldsNothingCountsAsTold() {
        val old = killAt("code") // no event was sent
        relays.relay("wss://relay-a.example/").refuse = true
        assertEquals(MoveOut.Cancelled.Final, runBlocking { outOf(old).cancelResult() })
        assertNull(slot(old))
    }

    /** The same relay, but its query does not complete: unknown, so the clean-up stays open. */
    @Test
    fun relayThatRefusesAndDoesNotAnswerTheQueryKeepsItOpen() {
        val old = killAt("code")
        relays.relay("wss://relay-a.example/").apply { refuse = true; dropQueries = true }
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { outOf(old).cancelResult() })
        assertTrue(slot(old) is MoveSlot.Retired)
        assertEquals(listOf("relay-a.example"), runBlocking { outOf(old).cleanupRound() })
    }
}
