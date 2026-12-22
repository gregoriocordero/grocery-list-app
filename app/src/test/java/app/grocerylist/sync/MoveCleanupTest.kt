package app.grocerylist.sync

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.relay.Filter
import app.grocerylist.relay.connectionOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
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

/**
 * The move events after a cancel, a finish or a stop: the check again that sends them anew, the empty
 * events that replace them, the cleanup that is kept until a relay takes it, and the new phone's answer to an empty
 * event. Invented names and keys only.
 */
@RunWith(RobolectricTestRunner::class)
class MoveCleanupTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(29))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh(): Cluster {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }
        c.setUp()
        return c
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private fun ephemeral(n: Int): KeyPair = c.keyOf(c.secretOf(40 + n))

    /** The events of the move to [e] that the relays hold, any author. */
    private fun moveEvents(e: KeyPair): List<NostrEvent> = runBlocking {
        relays.query(connectionOrder(c.hosts, emptyList()), Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(e.publicKey))))
            .values.flatMap { it.events }.distinctBy { it.id }
    }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(71)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun slot(p: Phone): Any? = (p.keys.load() as KeyFile.Load.Ok).data.move

    @Test
    fun checkAgainSendsTheEventAgainWhenNoRelayHasIt() {
        fresh()
        val old = c.phones[1]
        val e = ephemeral(1)
        val qr = MoveQr.make(e.publicKey, hosts)
        val shown = runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown
        assertEquals(1, moveEvents(e).size)

        relays.relays.clear() // no relay has the move event any more
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(old).checkAgain(emptyList()) })
        val again = moveEvents(e)
        assertEquals(1, again.size)
        val opened = Move.open(again, e.secret, e.publicKey, shown.code)
        assertTrue("the new event opens with the same code: $opened", opened is Move.Opened.Ok)
        assertEquals(shown.code, runBlocking { old.store.local(c.listId)!!.moveCode })

        // A relay has it now: a second check again sends nothing new.
        runBlocking { outOf(old).checkAgain(emptyList()) }
        assertEquals(again.map { it.id }, moveEvents(e).map { it.id })
    }

    @Test
    fun cancelReplacesTheEventByAnEmptyOneFromTheSameAuthor() {
        fresh()
        val old = c.phones[1]
        val e = ephemeral(2)
        runBlocking { outOf(old).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        val before = moveEvents(e).single()
        assertTrue(runBlocking { outOf(old).cancel() })
        val after = moveEvents(e).single()
        assertEquals(before.pubkey, after.pubkey)
        assertEquals(before.kind, after.kind)
        assertEquals(before.tags, after.tags)
        assertEquals("", after.content)
        assertTrue("newer: ${after.createdAt} > ${before.createdAt}", after.createdAt > before.createdAt)
        assertNull(slot(old))
    }

    @Test
    fun finishAlsoEmptiesTheEvent() {
        fresh()
        val old = c.phones[1]
        val e = ephemeral(3)
        runBlocking { outOf(old).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        val before = moveEvents(e).single()
        assertTrue(runBlocking { outOf(old).deleteHere() })
        val after = moveEvents(e).single()
        assertEquals(before.pubkey, after.pubkey)
        assertEquals("", after.content)
        assertTrue(after.createdAt > before.createdAt)
    }

    @Test
    fun unreachedCleanupIsKeptAndDoneAtTheNextTry() {
        fresh()
        val old = c.phones[1]
        val e = ephemeral(4)
        val qr = MoveQr.make(e.publicKey, hosts)
        runBlocking { outOf(old).start(qr, emptyList()) }
        relays.relays.values.forEach { it.silent = true }

        assertEquals("cancel does not wait for the relays", MoveOut.Cancelled.RelaysNotInformed, runBlocking { outOf(old).cancelResult(anyway = true) })
        assertTrue("the events stay to be emptied", slot(old) is MoveSlot.Retired)
        assertEquals(false, runBlocking { outOf(old).finishCleanup() })
        assertEquals(MoveOut.Refusal.CleanupPending, (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Refused).reason)

        relays.healthy()
        assertTrue(runBlocking { outOf(old).finishCleanup() })
        assertNull(slot(old))
        assertEquals("", moveEvents(e).single().content)
    }

    @Test
    fun cancelledMoveAnswersNothingMovedToTheNewPhone() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        assertTrue(runBlocking { outOf(old).cancel() })

        assertEquals(MoveIn.Confirmed.NothingMoved, runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertNull(runBlocking { n.store.read(c.listId) })
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.lists.isEmpty())
        // Only the old phone can edit: its list is unlocked and changes.
        val hi = runBlocking { old.store.read(c.listId)!!.hi }
        runBlocking { old.store.update(c.listId) { it.copy(hi = it.hi + 1) } }
        assertEquals(hi + 1, runBlocking { old.store.read(c.listId)!!.hi })
        assertEquals(LocalState.NORMAL, runBlocking { old.store.local(c.listId)!!.state })
    }

    @Test
    fun theMoveSlotSurvivesTheKeyFile() {
        fresh()
        val keys = KeyFile.inDirectory(File(tmp.root, "slots").apply { mkdirs() })
        val e = c.keyOf(c.secretOf(50)).publicKey
        val signers = listOf(c.secretOf(51), c.secretOf(52))
        val relayList = listOf("relay-a.example", "relay-b.example", "relay-c.example")
        for (slot in listOf(
            MoveSlot.Out(e, hosts, relayList, signers),
            MoveSlot.Retired(e, relayList, signers),
        )) {
            keys.update { d -> d.copy(move = slot) }
            val back = (keys.load() as KeyFile.Load.Ok).data.move
            assertTrue("$back", back!!::class == slot::class)
            val a = slot as? MoveSlot.Out
            val b = back as? MoveSlot.Out
            if (a != null && b != null) {
                assertArrayEquals(a.ephemeralPub, b.ephemeralPub)
                assertEquals(a.hosts, b.hosts)
                assertEquals(a.relays, b.relays)
                assertEquals(a.signers.map { Hex.encode(it) }, b.signers.map { Hex.encode(it) })
            }
        }
    }

    @Test
    fun aPhoneThatIsMovingItsListsOutDoesNotReceive() {
        fresh()
        val old = c.phones[1]
        val receiver = { MoveIn(old.store, old.keys, old.sync, c.rnd) }
        val e = ephemeral(5)
        runBlocking { outOf(old).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        assertEquals(MoveIn.Receive.Refused, runBlocking { receiver().receive(hosts) })

        // Still emptying the events of a cancelled move: refused as well, until a relay takes the empty events.
        relays.relays.values.forEach { it.silent = true }
        runBlocking { outOf(old).cancelResult(anyway = true) }
        assertEquals(MoveIn.Receive.Refused, runBlocking { receiver().receive(hosts) })
        relays.healthy()
        runBlocking { outOf(old).finishCleanup() }
        assertTrue(runBlocking { receiver().receive(hosts) } is MoveIn.Receive.Ready)
    }
}
