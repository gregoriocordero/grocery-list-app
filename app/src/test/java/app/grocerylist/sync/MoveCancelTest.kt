package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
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

/** Cancel and "delete here" from the old phone. */
@RunWith(RobolectricTestRunner::class)
class MoveCancelTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(19))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 9) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private fun newPhone(name: String, seed: Int): Phone {
        val bytes = c.secretOf(seed)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, name).apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr

    private fun shownCode(o: Phone, qr: String): String =
        (runBlocking { outOf(o).start(qr, emptyList()) } as MoveOut.Started.Shown).code

    /** Editable: normal, and its keys are still here. */
    private fun editable(p: Phone): Boolean {
        val local = runBlocking { p.store.local(c.listId) } ?: return false
        val keyed = (p.keys.load() as? KeyFile.Load.Ok)?.data?.lists?.containsKey(c.listId) == true
        return local.state == LocalState.NORMAL && keyed
    }

    @Test
    fun cancelBeforeTheNewPhoneFinishedUnlocksAndAnotherMoveCanStart() {
        fresh()
        val old = c.phones[1]
        val first = shownCode(old, receive(newPhone("first", 81)))
        assertTrue(runBlocking { outOf(old).cancel() })
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
        assertEquals(LocalState.NORMAL, runBlocking { old.store.local(c.listId)!!.state })
        assertNull(runBlocking { old.store.local(c.listId)!!.moveCode })
        assertNull((old.keys.load() as KeyFile.Load.Ok).data.move)
        assertTrue(editable(old))
        // The list is editable again, and a new move with a new QR works.
        runBlocking { old.store.update(c.listId) { s -> (addCategory(s, old.hex, "CAT00005", "Milk") as Outcome.Done).state } }
        val second = shownCode(old, receive(newPhone("second", 82)))
        assertFalse(first == second)
        assertEquals(MoveOut.Status.Waiting(second, 1), runBlocking { outOf(old).status() })
    }

    @Test
    fun cancelAfterTheNewPhoneFinishedLeavesTheListOnTheNewPhoneOnly() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 83)
        val code = shownCode(old, receive(n))
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        // The old phone taps Cancel after the new phone finished: the move ends, never two active phones.
        assertEquals(MoveOut.Cancelled.NewPhoneFinished, runBlocking { outOf(old).cancelResult() })
        assertNull(runBlocking { old.store.local(c.listId) })
        assertTrue(editable(n))
    }

    @Test
    fun deleteHereIsRefusedWhenNothingIsMoving() {
        fresh()
        val old = c.phones[1]
        assertFalse(runBlocking { outOf(old).deleteHere() })
        assertTrue(editable(old))
        assertNull((old.keys.load() as KeyFile.Load.Ok).data.move)
    }

    @Test
    fun cancelTwiceIsHarmless() {
        fresh()
        val old = c.phones[1]
        shownCode(old, receive(newPhone("third", 84)))
        assertTrue(runBlocking { outOf(old).cancel() })
        assertTrue(runBlocking { outOf(old).cancel() })
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
        assertTrue(editable(old))
        assertNull((old.keys.load() as KeyFile.Load.Ok).data.move)
    }
}
