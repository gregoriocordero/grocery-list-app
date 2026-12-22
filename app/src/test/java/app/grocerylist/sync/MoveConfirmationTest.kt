package app.grocerylist.sync

import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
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

/** The confirmation of a move: it stays open until every list is acknowledged, and a stop never acknowledges early. */
@RunWith(RobolectricTestRunner::class)
class MoveConfirmationTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(31))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 11) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(88)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr

    private fun shownCode(o: Phone, qr: String): String =
        (runBlocking { outOf(o).start(qr, emptyList()) } as MoveOut.Started.Shown).code

    /**
     * Rule (points 4 and 5): a creator's list whose acknowledgement no relay took is acknowledged by resume, at app start,
     * without a new code. Until then the confirmation is open: a new code is refused, and the slot keeps the signing key.
     */
    @Test
    fun aCreatorsAcknowledgementIsSentAgainByResumeAndHoldsTheSlotUntilAccepted() {
        fresh()
        val old = c.phones[1]
        // The creator's own phone is the new phone: it keeps its membership.
        val creator = c.phones[0]
        val code = shownCode(old, receive(creator))
        c.urls.forEach { relays.relay(it).refuse = true }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = false), runBlocking { inOf(creator).confirm(code, hosts, emptyList()) })
        val slot = (creator.keys.load() as KeyFile.Load.Ok).data.move as MoveSlot.Ack
        assertTrue(slot.lists.containsKey(c.listId))
        assertTrue(runBlocking { creator.store.local(c.listId) }!!.movedAck != null)
        assertEquals(MoveIn.Receive.WaitingForAck, runBlocking { inOf(creator).receive(hosts) })

        relays.healthy()
        assertTrue(runBlocking { inOf(creator).resume(emptyList()) })
        assertNull((creator.keys.load() as KeyFile.Load.Ok).data.move)
        assertNull(runBlocking { creator.store.local(c.listId) }!!.movedAck)
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }

    /**
     * Rule (gap 1, B): the keys are written before the rows. A stop between leaves the keys and the slot with the whole
     * move, no rows, and a new code is refused. Resume stores the rows and sends the acknowledgement without the typed code.
     */
    @Test
    fun aStopAfterTheKeysIsFinishedByResumeWithoutTheCode() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        n.hook = { if (it == "keys") throw Crash(it) }
        assertTrue(runCatching { runBlocking { inOf(n).confirm(code, hosts, emptyList()) } }.isFailure)
        n.hook = {}
        val data = (n.keys.load() as KeyFile.Load.Ok).data
        assertTrue(data.lists.containsKey(c.listId))
        assertTrue((data.move as MoveSlot.Ack).lists.containsKey(c.listId))
        assertNull(runBlocking { n.store.local(c.listId) })
        assertEquals(MoveIn.Receive.WaitingForAck, runBlocking { inOf(n).receive(hosts) })
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(old).checkAgain(emptyList()) })
        assertTrue(runBlocking { inOf(n).resume(emptyList()) })
        assertEquals(old.hex, runBlocking { n.store.local(c.listId)!!.ownMemberPub })
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }

    /** Rule D: while a confirmation is open, a second confirm only goes on with it, and a move out is refused over it. */
    @Test
    fun anOpenConfirmationIsNotReplacedByAnotherMove() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        c.urls.forEach { relays.relay(it).refuse = true }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = false), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertEquals(MoveIn.Receive.WaitingForAck, runBlocking { inOf(n).receive(hosts) })
        val bytes = c.secretOf(89)
        val other = Phone(c.keyOf(bytes), bytes, File(tmp.root, "other").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
        val qr = receive(other)
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.AlreadyMoving), runBlocking { outOf(n).start(qr, emptyList()) })
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.move is MoveSlot.Ack)
        relays.healthy()
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm("2222-2222-2222-2222", hosts, emptyList()) })
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
    }

    /** Rule D: a new code made while a confirm waits for the relays keeps the new key; the old confirm writes nothing. */
    @Test
    fun aNewCodeWhileConfirmingKeepsTheNewKeyAndTheConfirmWritesNothing() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        relays.beforeQuery = { assertTrue(inOf(n).receive(hosts) is MoveIn.Receive.Ready) }
        assertEquals(MoveIn.Confirmed.NoReceive, runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        val data = (n.keys.load() as KeyFile.Load.Ok).data
        assertTrue(data.move is MoveSlot.Ephemeral)
        assertFalse(data.lists.containsKey(c.listId))
        assertNull(runBlocking { n.store.local(c.listId) })
    }

    /**
     * Rule C (gap 2): relays that are down at the first resume do not end the move. The slot and the schedule stay on
     * ([sharedLists] names the lists), and a later call of resume (foreground, the 15-minute work) finishes it.
     */
    @Test
    fun aLaterResumeFinishesWhenTheRelaysWereDownAtTheFirst() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        n.hook = { if (it == "keys") throw Crash(it) }
        assertTrue(runCatching { runBlocking { inOf(n).confirm(code, hosts, emptyList()) } }.isFailure)
        n.hook = {}
        relays.relays.values.forEach { it.silent = true }
        assertNull(runBlocking { n.store.local(c.listId) })
        assertFalse(runBlocking { inOf(n).resume(emptyList()) })
        assertEquals(listOf(c.listId), runBlocking { sharedLists(n.store, n.keys) }.map { it.listId })

        relays.healthy()
        assertTrue(runBlocking { inOf(n).resume(emptyList()) })
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(listOf(c.listId), runBlocking { sharedLists(n.store, n.keys) }.map { it.listId })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }
}
