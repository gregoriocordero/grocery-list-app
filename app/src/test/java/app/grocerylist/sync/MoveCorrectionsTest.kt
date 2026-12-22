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

/** Fixes to the move. Invented keys and names only. */
@RunWith(RobolectricTestRunner::class)
class MoveCorrectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(9))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private val urlB = "wss://relay-b.example/"

    private fun fresh() { c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }; c.setUp() }
    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }
    private fun newPhone(name: String, seed: Int): Phone {
        val bytes = c.secretOf(seed)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, name).apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }
    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
    private fun slot(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.move

    @Test
    fun cancelIsFinalOnlyWhenEveryRelayTookTheEmptyEvents() {
        fresh()
        val old = c.phones[1]
        val s = runBlocking { outOf(old).start(receive(newPhone("n", 91)), emptyList()) } as MoveOut.Started.Shown
        relays.relay(urlB).refuse = true
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { outOf(old).cancelResult() })
        assertTrue(runBlocking { outOf(old).cleanupPending() })
        assertFalse(runBlocking { outOf(old).finishCleanup() }) // still refused
        assertTrue(slot(old) is MoveSlot.Retired)
        relays.healthy()
        assertTrue(runBlocking { outOf(old).finishCleanup() })
        assertNull(slot(old))
        assertFalse(runBlocking { outOf(old).cleanupPending() })
        assertTrue(s.sent)
    }

    @Test
    fun cancelWithHealthyRelaysIsFinal() {
        fresh()
        val old = c.phones[1]
        runBlocking { outOf(old).start(receive(newPhone("n", 92)), emptyList()) }
        assertEquals(MoveOut.Cancelled.Final, runBlocking { outOf(old).cancelResult() })
        assertNull(slot(old))
    }

    @Test
    fun stopReceivingFreesAPhoneThatShowedItsCode() {
        fresh()
        val x = c.phones[1]
        val z = newPhone("z", 93)
        receive(x)
        val qr = receive(z)
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.ReceiveOpen), runBlocking { outOf(x).start(qr, emptyList()) })
        assertTrue(runBlocking { inOf(x).stopReceiving() })
        assertNull(slot(x))
        assertTrue(runBlocking { outOf(x).start(qr, emptyList()) } is MoveOut.Started.Shown)
        assertTrue(runBlocking { inOf(x).stopReceiving() }) // nothing open: still true
        assertTrue(slot(x) is MoveSlot.Out) // and the move out slot is not touched
    }

    private fun link(): String = runBlocking {
        val creator = c.creatorPhone
        (Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok).link
    }

    private fun memberOf(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId).member

    @Test
    fun joiningAListThatIsMovingHereIsRefusedAndKeepsTheMemberKey() {
        fresh()
        val old = c.phones[1]
        runBlocking { outOf(old).start(receive(newPhone("n", 94)), emptyList()) }
        val before = memberOf(old)
        val r = runBlocking { Join(old.store, old.keys, old.sync, { now }).start(link(), "Bob", emptyList()) }
        assertEquals(JoinState.ListMoving, r)
        assertTrue((old.keys.load() as KeyFile.Load.Ok).data.joins.isEmpty())
        assertTrue(before.contentEquals(memberOf(old)))
    }

    @Test
    fun joiningAListThatWasReceivedAndIsNotFinishedIsRefused() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("n", 95)
        val s = runBlocking { outOf(old).start(receive(n), emptyList()) } as MoveOut.Started.Shown
        n.hook = { if (it == "keys") throw Crash("after the key file write") }
        try { runBlocking { inOf(n).confirm(s.code, hosts, emptyList()) } } catch (e: Crash) {}
        n.hook = {}
        assertTrue(slot(n) is MoveSlot.Ack)
        val before = memberOf(n)
        assertEquals(JoinState.ListMoving, runBlocking { Join(n.store, n.keys, n.sync, { now }).start(link(), "Bob", emptyList()) })
        assertTrue(before.contentEquals(memberOf(n)))
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.joins.isEmpty())
    }

    /** An acknowledgement of an earlier move of the same list must not release a later move ("any acknowledgement counts" would). */
    @Test
    fun anAcknowledgementOfAnEarlierMoveDoesNotReleaseTheNextOne() {
        fresh()
        val old = c.phones[1]
        val b = newPhone("b", 96)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(b).confirm((runBlocking { outOf(old).start(receive(b), emptyList()) } as MoveOut.Started.Shown).code, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        val third = newPhone("c", 97)
        val code = (runBlocking { outOf(b).start(receive(third), emptyList()) } as MoveOut.Started.Shown).code
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(b).checkAgain(emptyList()) })
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(third).confirm(code, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(b).checkAgain(emptyList()) })
    }
}
