package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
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
 * A stop after each write of the move, on both phones, and the rule that at no moment both phones can edit the
 * list. "Editable" = the list is NORMAL on that phone and its keys are in the key file.
 * Invented names and keys only; every run has its own relays and databases.
 */
@RunWith(RobolectricTestRunner::class)
class MoveStopTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private var run = 0
    private lateinit var relays: FakeRelays
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh(): Cluster {
        run++
        relays = FakeRelays(Random(run))
        c = Cluster(File(tmp.root, "run$run"), Cluster.ctx(), relays, 30L + run) { now }
        c.setUp()
        return c
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(90 + run)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new$run").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    /** Throws [Crash] once, at the write named [name], on this phone (sync writes included). */
    private fun crashOnce(p: Phone, name: String) {
        var fired = false
        p.hook = { if (!fired && it == name) { fired = true; throw Crash(name) } }
    }

    /** True when [block] stopped at a crash point. */
    private fun stopped(block: () -> Unit): Boolean = try { block(); false } catch (e: Crash) { true }

    private fun editable(p: Phone): Boolean {
        val local = runBlocking { p.store.local(c.listId) } ?: return false
        val keyed = (p.keys.load() as? KeyFile.Load.Ok)?.data?.lists?.containsKey(c.listId) == true
        return local.state == LocalState.NORMAL && keyed
    }

    private fun assertNotBoth(old: Phone, n: Phone, step: String) {
        assertFalse("both phones can edit the list after $step", editable(old) && editable(n))
    }

    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr

    private fun shownCode(o: Phone, qr: String): String =
        (runBlocking { outOf(o).start(qr, emptyList()) } as MoveOut.Started.Shown).code

    @Test
    fun oldPhoneStopsAfterEachWriteAndCanCancelOrStartAgain() {
        // "sealed" and "published" are the sync engine's writes of the old phone's last snapshot round.
        for (name in listOf("locked", "sealed", "published", "slot", "code", "events")) {
            fresh()
            val old = c.phones[1]
            val n = newPhone()
            val qr = receive(n)
            crashOnce(old, name)
            assertTrue("$name: stop", stopped { runBlocking { outOf(old).start(qr, emptyList()) } })
            old.hook = {}
            assertNotBoth(old, n, "stop at $name")
            assertFalse("$name: the new phone has no list", editable(n))
            val status = runBlocking { outOf(old).status() }
            if (name == "events") {
                // Every event went out before the stop: the new phone can still take the move.
                val code = (status as MoveOut.Status.Waiting).code
                assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
                assertNotBoth(old, n, "confirm after the stop at $name")
                assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
                assertNotBoth(old, n, "check again after the stop at $name")
            } else {
                assertTrue("$name: $status", status is MoveOut.Status.Interrupted || status is MoveOut.Status.Waiting)
                // No event was sent, so the new phone cannot take it: the old phone cancels, and the list is back.
                assertTrue(runBlocking { outOf(old).cancel() })
                assertTrue("$name: editable again", editable(old))
                assertNotBoth(old, n, "cancel after the stop at $name")
            }
        }
    }

    @Test
    fun oldPhoneStopsWhileRemovingItsKeysOrLists() {
        for (name in listOf("keysGone", "listsGone")) {
            fresh()
            val old = c.phones[1]
            val n = newPhone()
            val code = shownCode(old, receive(n))
            assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
            crashOnce(old, name)
            assertTrue("$name: stop", stopped { runBlocking { outOf(old).checkAgain(emptyList()) } })
            old.hook = {}
            assertNotBoth(old, n, "stop at $name")
            runBlocking { outOf(old).completeDeletion() }
            assertNull("$name: the old copy is gone", runBlocking { old.store.read(c.listId) })
            assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
            assertNotBoth(old, n, "completion after the stop at $name")
            assertTrue(editable(n))
        }
    }

    @Test
    fun newPhoneStopsAfterItsEphemeralKeyAndStartsAgain() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        crashOnce(n, "ephemeral")
        assertTrue(stopped { receive(n) })
        n.hook = {}
        assertNotBoth(old, n, "stop at ephemeral")
        val qr = receive(n) // a new key replaces the lost one
        val code = shownCode(old, qr)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertNotBoth(old, n, "confirm after the stop at ephemeral")
    }

    @Test
    fun newPhoneStopsAfterItsRowsAndConfirmsAgain() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        crashOnce(n, "stored")
        assertTrue("stored: stop", stopped { runBlocking { inOf(n).confirm(code, hosts, emptyList()) } })
        n.hook = {}
        assertNotBoth(old, n, "stop at stored")
        assertTrue(editable(n)) // the keys were written before the rows
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertEquals(1, runBlocking { n.store.allLocal() }.size)
        assertTrue(editable(n))
        assertNotBoth(old, n, "confirm again after the stop at stored")
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNotBoth(old, n, "check after the stop at stored")
    }

    @Test
    fun newPhoneKilledAfterItsKeysWasStoredSendsTheAcknowledgementOnRestart() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        crashOnce(n, "keys")
        assertTrue("keys: stop", stopped { runBlocking { inOf(n).confirm(code, hosts, emptyList()) } })
        n.hook = {}
        // The keys are stored and the acknowledgement is in the key file; the old phone is still locked.
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.move is app.grocerylist.messages.MoveSlot.Ack)
        assertNotBoth(old, n, "stop after the keys")
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(old).checkAgain(emptyList()) })
        assertTrue(runBlocking { inOf(n).resume(emptyList()) })
        assertNotBoth(old, n, "restart of the new phone")
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNotBoth(old, n, "check after the restart")
    }

    @Test
    fun newPhoneStopsWhileSendingTheAcknowledgementAndSendsItAgain() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val code = shownCode(old, receive(n))
        crashOnce(n, "published")
        assertTrue("published: stop", stopped { runBlocking { inOf(n).confirm(code, hosts, emptyList()) } })
        n.hook = {}
        assertNotBoth(old, n, "stop while sending the acknowledgement")
        assertTrue(runBlocking { inOf(n).resume(emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNotBoth(old, n, "check after the acknowledgement")
    }

    @Test
    fun wrongCodeAndNoEventYetLeaveBothPhonesAsTheyWere() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val qr = receive(n)
        assertEquals(MoveIn.Confirmed.NoEventYet, runBlocking { inOf(n).confirm("2222-2222-2222-2222", hosts, emptyList()) })
        val code = shownCode(old, qr)
        assertEquals(MoveIn.Confirmed.NothingMoved, runBlocking { inOf(n).confirm("2222-2222-2222-2222", hosts, emptyList()) })
        assertNotBoth(old, n, "wrong code")
        assertFalse(editable(n))
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertNotBoth(old, n, "right code")
    }

    @Test
    fun neverBothPhonesCanEditTheListAtAnyStepOfTheMove() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        assertTrue(editable(old))
        assertFalse(editable(n))
        val qr = receive(n)
        val code = shownCode(old, qr)
        assertNotBoth(old, n, "start")
        assertTrue(runBlocking { outOf(old).checkAgain(emptyList()) } is MoveOut.Check.Waiting)
        assertNotBoth(old, n, "check before the new phone confirmed")
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertNotBoth(old, n, "confirm")
        assertTrue(editable(n))
        assertTrue(runBlocking { inOf(n).resume(emptyList()) })
        assertNotBoth(old, n, "resume")
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNotBoth(old, n, "delete on the old phone")
        assertTrue(editable(n))
        assertFalse(editable(old))
    }
}
