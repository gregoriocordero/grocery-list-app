package app.grocerylist.sync

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.relay.Filter
import app.grocerylist.relay.RelayClient
import app.grocerylist.relay.TestRelay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The same kill-then-cancel runs as [MoveKillCleanupTest], on real sockets (TestRelay and the app's RelayClient). Invented data. */
@RunWith(RobolectricTestRunner::class)
class MoveKillRealRelaysTest {
    @get:Rule val tmp = TemporaryFolder()
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun runStep(step: String, clockStep: Long, back: Long) {
        var now = 1_800_000_000L
        val clock = { now.also { now += clockStep } }
        val rs = listOf("a", "b", "c").map { TestRelay { 1_800_000_000L + 7200 }.start() }
        try {
            val map = listOf("a", "b", "c").mapIndexed { i, n -> "wss://relay-$n.example/" to rs[i].url }.toMap()
            val net = MappedNetRelays(map)
            val fake = FakeRelays(Random(3)).also { it.through = net }
            val c = Cluster(tmp.newFolder(), Cluster.ctx(), fake, 3, clock)
            c.setUp()
            val old = c.phones[1]
            val nb = c.secretOf(91)
            val n = Phone(c.keyOf(nb), nb, tmp.newFolder(), Cluster.ctx(), net, clock, c.rnd)
            val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { }.receive(hosts) } as MoveIn.Receive.Ready).qr
            fun out() = MoveOut(old.store, old.keys, old.sync, clock, c.rnd) { old.hook(it) }
            var fired = false
            old.hook = { if (!fired && it == step) { fired = true; throw Crash(step) } }
            try { runBlocking { out().start(qr, emptyList()) } } catch (e: Crash) { }
            old.hook = {}
            val pubs = ((old.keys.load() as KeyFile.Load.Ok).data.move as? MoveSlot.Out)?.signers.orEmpty().map { Hex.encode(Schnorr.publicKey(SecretKey.fromBytes(it)!!)) }
            now -= back
            assertTrue("$step: cancel", runBlocking { out().cancel() })
            val slot = (old.keys.load() as KeyFile.Load.Ok).data.move
            assertTrue("$step clock+$clockStep back=$back: still open after cancel and a second try: $slot", slot == null || runBlocking { out().finishCleanup() })
            assertNull("$step", (old.keys.load() as KeyFile.Load.Ok).data.move)
            // A lenient relay answers "duplicate" to an older empty event: nothing but empty events may be readable afterwards.
            val readable = rs.flatMap { runBlocking { RelayClient().query(it.url, Filter(kinds = listOf(GROCERY_KIND), authors = pubs)).events } }
            assertTrue("$step back=$back: payload still readable", readable.all { it.content.isEmpty() })
        } finally { rs.forEach { it.close() } }
    }

    @Test
    fun cancelAfterKillAtEachStepEnds() {
        for (step in listOf("locked", "sealed", "published", "slot", "code", "events"))
            for (clockStep in listOf(0L, 1L)) for (back in listOf(0L, 3600L)) runStep(step, clockStep, back)
    }
}
