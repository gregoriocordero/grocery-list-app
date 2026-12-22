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

/**
 * The move. Each test states what the design demands; a failing test is a finding.
 * Invented keys and names only.
 */
@RunWith(RobolectricTestRunner::class)
class AttackMoveTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(5))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private val urlA = "wss://relay-a.example/"
    private val urlB = "wss://relay-b.example/"

    private fun fresh() { c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }; c.setUp() }
    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }
    private fun newPhone(name: String, seed: Int): Phone {
        val bytes = c.secretOf(seed)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, name).apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }
    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
    private fun shown(o: Phone, qr: String) = runBlocking { outOf(o).start(qr, emptyList()) } as MoveOut.Started.Shown
    private fun slot(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.move

    /** After Cancel "a cancelled move cannot be finished later by typing the code". One relay took the empty event, the other did not. */
    @Test
    fun aCancelledMoveCannotBeFinishedWhenOnlyOneRelayTookTheEmptyEvent() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 71)
        val s = shown(old, receive(n))
        relays.relay(urlB).refuse = true
        assertTrue(runBlocking { outOf(old).cancel() })
        relays.healthy()
        assertTrue(slot(old) is MoveSlot.Retired) // One relay that took the empty events is not enough to count the cleanup as done
        val r = runBlocking { inOf(n).confirm(s.code, hosts, emptyList()) }
        assertFalse("the new phone finished a cancelled move: $r; old phone unlocked=${runBlocking { old.store.local(c.listId)!!.state }}", r is MoveIn.Confirmed.Moved)
    }

    /** Same, with a relay that is down (no relay takes the empty event) when the user cancels. The screen says "cancelled" at once. */
    @Test
    fun cancelWithNoRelayReachableLeavesTheMoveOpenForTheNewPhone() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 72)
        val s = shown(old, receive(n))
        relays.relay(urlA).refuse = true; relays.relay(urlB).refuse = true
        val cancelled = runBlocking { outOf(old).cancelResult() } == MoveOut.Cancelled.Final // The page says "do not type the code" otherwise
        relays.healthy()
        val r = runBlocking { inOf(n).confirm(s.code, hosts, emptyList()) }
        assertFalse("cancel=$cancelled, then the new phone finished: $r", cancelled && r is MoveIn.Confirmed.Moved)
    }

    /** A second Cancel after a Cancel that stopped after the slot write: the cleanup duty is lost. */
    @Test
    fun aSecondCancelKeepsTheCleanupOfTheFirst() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 73)
        val s = shown(old, receive(n))
        relays.relay(urlA).refuse = true; relays.relay(urlB).refuse = true
        old.hook = { if (it == "slotGone") throw Crash("after the slot write") }
        try { runBlocking { outOf(old).cancel() } } catch (e: Crash) {}
        old.hook = {}
        assertTrue(slot(old) is MoveSlot.Retired)
        assertEquals(MoveOut.Status.Interrupted(1), runBlocking { outOf(old).status() })
        assertTrue(runBlocking { outOf(old).cancel() })
        assertTrue("the empty events are still to be sent: slot=${slot(old)}", slot(old) is MoveSlot.Retired)
    }

    /** "Receive my lists" then "Move to a new phone" on one phone: the receive key must not be replaced silently. */
    @Test
    fun movingOutDoesNotReplaceAnOpenReceive() {
        fresh()
        val x = c.phones[1]
        val y = newPhone("other", 74)
        val z = newPhone("third", 75)
        val qrX = receive(x) // x waits for lists
        val r = runBlocking { outOf(x).start(receive(z), emptyList()) }
        assertTrue("x started a move out while its receive key was open: $r, slot=${slot(x)}", r is MoveOut.Started.Refused)
        assertTrue(slot(x) is MoveSlot.Ephemeral)
    }

    /** O scans N1, cancels, scans N2. N1 (honest relays) must not finish. */
    @Test
    fun theFirstNewPhoneCannotFinishAfterTheOldPhoneScannedAnother() {
        fresh()
        val old = c.phones[1]
        val n1 = newPhone("n1", 76); val n2 = newPhone("n2", 77)
        val s1 = shown(old, receive(n1))
        assertTrue(runBlocking { outOf(old).cancel() })
        val s2 = shown(old, receive(n2))
        assertFalse(runBlocking { inOf(n1).confirm(s1.code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        assertTrue(runBlocking { inOf(n2).confirm(s2.code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }

    /** Pinned, by design: delete here before the new phone confirmed leaves the list on neither phone. */
    @Test
    fun deleteHereBeforeTheNewPhoneConfirmedLosesTheListOnBothPhones() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 78)
        val s = shown(old, receive(n))
        assertTrue(runBlocking { outOf(old).deleteHere() })
        val r = runBlocking { inOf(n).confirm(s.code, hosts, emptyList()) }
        assertEquals(MoveIn.Confirmed.NothingMoved, r)
        assertNull(runBlocking { old.store.local(c.listId) })
    }

    /** A stale payload that a relay serves after the empty event (same signer, older created_at) must not count. */
    @Test
    fun aRelayThatServesTheOldPayloadAfterTheEmptyEventDoesNotRevive() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 79)
        val s = shown(old, receive(n))
        assertTrue(runBlocking { outOf(old).cancel() })
        relays.relay(urlA).oldVersions = true; relays.relay(urlB).oldVersions = true
        var moved = false
        repeat(40) { if (!moved) moved = runBlocking { inOf(n).confirm(s.code, hosts, emptyList()) } is MoveIn.Confirmed.Moved }
        assertFalse("a lying relay revived a cancelled move", moved)
    }

    /** The same list moves twice: the first acknowledgement stays in every snapshot of the second phone and must not release the second move. */
    @Test
    fun anOldAcknowledgementDoesNotReleaseASecondMove() {
        fresh()
        val old = c.phones[1]
        val b = newPhone("b", 80)
        val code1 = shown(old, receive(b)).code
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(b).confirm(code1, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        // The phone b moves on to a third phone, which has not confirmed yet.
        val cPhone = newPhone("c", 81)
        val code2 = shown(b, receive(cPhone)).code
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(b).checkAgain(emptyList()) })
        assertTrue(runBlocking { b.store.local(c.listId) } != null)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(cPhone).confirm(code2, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(b).checkAgain(emptyList()) })
    }
}
