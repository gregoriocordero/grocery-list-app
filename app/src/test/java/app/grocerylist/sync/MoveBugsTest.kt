package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** Rules of the move that the move pages found broken (taken over from page-move 28b1d3d, without @Ignore). */
@RunWith(RobolectricTestRunner::class)
class MoveBugsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(17))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 6) { now }
        c.setUp()
    }

    /** A new phone with no lists, as in MoveInTest. */
    private fun newPhone(): Phone {
        val bytes = c.secretOf(70)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun receive(n: Phone): String =
        (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.receive(hosts) } as MoveIn.Receive.Ready).qr

    /**
     * Rule: a new phone whose move waits for the old phone's acknowledgement keeps that move. Receive makes a new one-time
     * key, and the old phone can never confirm the first one: the acknowledgement would be lost.
     * Found at sync/MoveIn.kt:74-77: receive() refuses only Out and Retired, not Ack.
     */
    @Test
    fun receiveKeepsAMoveWaitingForItsAcknowledgement() {
        fresh()
        val n = newPhone()
        n.keys.update { d -> d.copy(move = MoveSlot.Ack(ByteArray(8))) }
        val result = runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.receive(hosts) }
        assertEquals(MoveIn.Receive.WaitingForAck, result)
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.move is MoveSlot.Ack)
    }

    /** Rule: the acknowledgement is cleared once every list has it, also when a list was left or deleted meanwhile. */
    @Test
    fun acknowledgementClearsWhenTheListIsLeftOrDeleted() {
        for (gone in listOf("left", "deleted")) {
            fresh()
            val n = newPhone()
            val old = c.phones[1]
            val qr = receive(n)
            val code = (runBlocking { MoveOut(old.store, old.keys, old.sync, { now }, c.rnd).start(qr, emptyList()) } as MoveOut.Started.Shown).code
            n.hook = { if (it == "marked") throw Crash("marked") }
            assertTrue(runCatching { runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd) { n.hook(it) }.confirm(code, hosts, emptyList()) } }.isFailure)
            n.hook = {}
            assertTrue((n.keys.load() as KeyFile.Load.Ok).data.move is MoveSlot.Ack)
            if (gone == "left") runBlocking { n.store.changeLocal(c.listId) { it.copy(state = LocalState.LEFT) } }
            else runBlocking { n.store.deleteList(c.listId) }
            assertTrue("$gone: resume", runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).resume(emptyList()) })
            assertTrue("$gone: slot cleared", (n.keys.load() as KeyFile.Load.Ok).data.move == null)
            assertTrue("$gone: receive works", runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } is MoveIn.Receive.Ready)
        }
    }

    /**
     * Rule: a move that was cancelled never shows a code. Found at sync/MoveOut.kt:97-150 with 317-325: start() takes
     * the lock, then the rounds run; a cancel in that time unlocks the lists, and start goes on to write the move slot
     * and the code. The old phone then shows a code while its lists are unlocked.
     */
    @Test
    fun cancelWhileTheSnapshotRoundsRunStopsTheMove() {
        fresh()
        val old = c.phones[1]
        val qr = receive(newPhone())
        lateinit var out: MoveOut
        out = MoveOut(old.store, old.keys, old.sync, { now }, c.rnd) { step ->
            if (step == "locked") runBlocking { out.cancel() }
        }
        val result = runBlocking { out.start(qr, emptyList()) }
        assertTrue("a cancelled move shows no code: $result", result !is MoveOut.Started.Shown)
    }
}
