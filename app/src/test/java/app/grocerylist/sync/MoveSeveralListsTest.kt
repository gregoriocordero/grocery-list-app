package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.data.ListGone
import app.grocerylist.messages.Fixture
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.ListKeys
import kotlinx.coroutines.runBlocking
import app.grocerylist.messages.KeyFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** A move of two shared lists: a list gone in the middle leaves a result that is true. */
@RunWith(RobolectricTestRunner::class)
class MoveSeveralListsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(23))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 9) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(77)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    /** A second shared list of the old phone, on a relay of its own (as in MoveFlowTest). */
    private fun addSecondList(old: Phone): String {
        val share = Share(old.store, old.keys, old.sync) { old.hook(it) }
        val nonce = Fixture.nonce(91)
        val listId16 = Fixture.listId(old.kp, nonce)
        val id = Derive.listIdToken(listId16)
        runBlocking { old.store.createList(Fixture.state(listId16, old.kp, hi = 5, relays = emptySet()), LocalList(id, old.hex, Base64Text.encodeUrl(nonce), old.hex, 0, LocalState.NORMAL)) }
        old.keys.update { d -> d.copy(lists = d.lists + (id to ListKeys(old.secret, 0, mapOf(0L to c.k0)))) }
        val made = runBlocking { share.share(id, null, listOf("relay-late.example"), emptyList()) } as Share.Made.Ok
        assertTrue(made.round is Sync.Outcome.Done)
        return id
    }

    /** A list gone while the rows are stored: the keys are here, resume goes on, and a second confirm only goes on with it (gap 1). */
    @Test
    fun aListGoneWhileTheRowsAreStoredIsStoredAgainByTheNextCall() {
        fresh()
        val old = c.phones[1]
        val second = addSecondList(old)
        val n = newPhone()
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code

        var stored = 0
        n.hook = { if (it == "stored" && stored++ == 0) throw ListGone(c.listId) }
        // Both keys are here; the first list's call stopped after its rows, so only the second is acknowledged.
        assertEquals(MoveIn.Confirmed.Moved(2, acknowledged = false), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertEquals(setOf(c.listId, second), (n.keys.load() as KeyFile.Load.Ok).data.lists.keys)
        assertEquals(2, runBlocking { n.store.allLocal() }.size)

        n.hook = {}
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
        assertTrue(runBlocking { n.store.local(second) } != null)
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }

    @Test
    fun aListGoneAtTheStartLeavesNoOtherListLocked() {
        fresh()
        val old = c.phones[1]
        addSecondList(old)
        val qr = (runBlocking { inOf(newPhone()).receive(hosts) } as MoveIn.Receive.Ready).qr
        old.hook = { if (it == "locked") throw ListGone(c.listId) }
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.NoList), runBlocking { outOf(old).start(qr, emptyList()) })
        old.hook = {}
        assertEquals(0, runBlocking { old.store.allLocal() }.count { it.state == LocalState.MOVING })
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
    }

    /** Gap 3: Cancel after one of the moving lists was deleted here: the lists that are left are unlocked. */
    @Test
    fun cancelAfterAListWasDeletedUnlocksTheOthers() {
        fresh()
        val old = c.phones[1]
        val second = addSecondList(old)
        val qr = (runBlocking { inOf(newPhone()).receive(hosts) } as MoveIn.Receive.Ready).qr
        assertTrue(runBlocking { outOf(old).start(qr, emptyList()) } is MoveOut.Started.Shown)
        // The list goes between the cancel's read of the moving lists and its unlock.
        val cancel = MoveOut(old.store, old.keys, old.sync, { now }, c.rnd) { if (it == "slotGone") runBlocking { old.store.deleteList(c.listId) } }
        assertTrue(runBlocking { cancel.cancel() })
        assertEquals(LocalState.NORMAL, runBlocking { old.store.local(second)!!.state })
        assertNull(runBlocking { old.store.local(second)!!.moveCode })
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
        assertNull((old.keys.load() as KeyFile.Load.Ok).data.move)
    }
}
