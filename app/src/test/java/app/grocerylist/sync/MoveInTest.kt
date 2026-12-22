package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.SecretKey
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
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

/** The new phone up to the stored keys. Invented names and keys only. */
@RunWith(RobolectricTestRunner::class)
class MoveInTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(13))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 6) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    /** A new phone with no lists: its own member key, no list yet. */
    private fun newPhone(): Phone {
        val bytes = c.secretOf(70)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun receive(n: Phone): String = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr

    private fun shownCode(o: Phone, qr: String): String =
        (runBlocking { outOf(o).start(qr, emptyList()) } as MoveOut.Started.Shown).code

    private fun publish(events: List<NostrEvent>) {
        events.forEach { ev -> c.urls.forEach { relays.relay(it).publish(ev) } }
    }

    private fun creatorHex(): String = Hex.encode(c.creator.publicKey)

    /** Nothing of the list is stored on [n] and the key file still has only the one-time key. */
    private fun assertNothingStored(n: Phone) {
        assertNull(runBlocking { n.store.read(c.listId) })
        val data = (n.keys.load() as KeyFile.Load.Ok).data
        assertTrue(data.lists.isEmpty())
        assertTrue(data.move is MoveSlot.Ephemeral)
    }

    @Test
    fun memberMovesToANewPhoneAndTheNewPhoneHoldsItsKeys() {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val qr = receive(n)
        val e = MoveQr.parse(qr)!!.ephemeralPub
        val code = shownCode(old, qr)
        val confirmed = runBlocking { inOf(n).confirm(code, hosts, emptyList()) }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), confirmed)

        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(old.hex, local.ownMemberPub)
        assertEquals(Hex.encode(Move.ack(e)), local.movedAck)
        assertEquals(creatorHex(), local.creatorPub)
        val data = (n.keys.load() as KeyFile.Load.Ok).data
        val lk = data.lists.getValue(c.listId)
        assertArrayEquals(old.secret, lk.member)
        assertArrayEquals(c.k0, lk.keys.getValue(0L))
        assertEquals(0L, lk.current)
        // The one-time key is gone. The acknowledgement is in the database and every list was accepted, so the slot is clear.
        assertNull(data.move)
        assertEquals(runBlocking { old.store.read(c.listId)!!.name.value }, runBlocking { n.store.read(c.listId)!!.name.value })
    }

    @Test
    fun creatorMovesTheRoleWithItsKey() {
        fresh()
        val old = c.creatorPhone
        val n = newPhone()
        val qr = receive(n)
        val code = shownCode(old, qr)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(creatorHex(), local.creatorPub)
        assertEquals(creatorHex(), local.ownMemberPub)
        val lk = (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
        assertArrayEquals(c.creatorBytes, lk.member)
    }

    @Test
    fun existingMemberOfTheListIsReplacedAndItsEditsStay() {
        fresh()
        val old = c.phones[1]
        val n = c.phones[2] // already a member of the same list with its own key
        val creatorHex = Hex.encode(c.creator.publicKey)
        runBlocking {
            n.store.update(c.listId) { s -> (addCategory(s, n.hex, "CAT00002", "Bread") as Outcome.Done).state }
        }
        val qr = receive(n)
        val code = shownCode(old, qr)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true, oldEntryStays = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })

        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(old.hex, local.ownMemberPub)
        assertEquals(creatorHex, local.creatorPub)
        val lk = (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
        assertArrayEquals(old.secret, lk.member)
        // The edit made on the new phone is in the merged state; its earlier membership stays in the roster.
        val state = runBlocking { n.store.read(c.listId)!! }
        assertTrue(state.categories.containsKey("CAT00002"))
        assertTrue(state.adds.any { it.member == n.hex })
    }

    @Test
    fun existingCreatorKeyReplacesTheMemberKeyOnTheNewPhone() {
        fresh()
        val old = c.creatorPhone
        val n = c.phones[2]
        val qr = receive(n)
        val code = shownCode(old, qr)
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true, oldEntryStays = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(creatorHex(), local.ownMemberPub)
        assertEquals(creatorHex(), local.creatorPub)
        val lk = (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
        assertArrayEquals(c.creatorBytes, lk.member)
        assertTrue(runBlocking { n.store.read(c.listId)!! }.adds.any { it.member == n.hex })
    }

    @Test
    fun wrongCodeStoresNothing() {
        fresh()
        val n = newPhone()
        val qr = receive(n)
        shownCode(c.phones[1], qr)
        assertEquals(MoveIn.Confirmed.NothingMoved, runBlocking { inOf(n).confirm("2222-2222-2222-2222", hosts, emptyList()) })
        assertNothingStored(n)
    }

    @Test
    fun noEventYetStoresNothing() {
        fresh()
        val n = newPhone()
        receive(n)
        assertEquals(MoveIn.Confirmed.NoEventYet, runBlocking { inOf(n).confirm("2222-2222-2222-2222", hosts, emptyList()) })
        assertNothingStored(n)
    }

    @Test
    fun forgedEventIsSkippedAndTheRealMoveSucceeds() {
        fresh()
        val n = newPhone()
        val qr = receive(n)
        val e = MoveQr.parse(qr)!!.ephemeralPub
        val code = shownCode(c.phones[1], qr)
        // A stranger posts a one-part event with its own key for the same list: it does not match the code, so it is skipped.
        val stranger = Move.Entry(
            listId16 = c.listId16,
            member = SecretKey.random(c.rnd),
            key = ByteArray(32) { 9 },
            epoch = 0,
            creatorPub = c.creator.publicKey,
            nonce16 = c.nonce,
        )
        publish(Move.make(e, c.hosts, listOf(stranger), now, c.rnd).events)
        assertTrue(runBlocking { inOf(n).confirm(code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        assertTrue(runBlocking { n.store.read(c.listId) } != null)
    }

    @Test
    fun memberKeyOutsideTheRosterIsRefusedEvenWithTheRightCode() {
        fresh()
        // The list has its snapshots on the relays, so the only reason to refuse is the roster.
        c.phones.forEach { p -> runBlocking { p.sync.round(c.listId, emptyList()) } }
        val n = newPhone()
        val qr = receive(n)
        val e = MoveQr.parse(qr)!!.ephemeralPub
        // Somebody who holds the list key (not a member) makes a complete move with a key that is not in the roster.
        val outsider = Move.Entry(
            listId16 = c.listId16,
            member = SecretKey.random(c.rnd),
            key = c.k0,
            epoch = 0,
            creatorPub = c.creator.publicKey,
            nonce16 = c.nonce,
        )
        val made = Move.make(e, c.hosts, listOf(outsider), now, c.rnd)
        publish(made.events)
        assertEquals(MoveIn.Confirmed.NothingMoved, runBlocking { inOf(n).confirm(made.code, hosts, emptyList()) })
        assertNothingStored(n)
    }

    @Test
    fun memberMovesAfterTheListChangedItsEpochAndTheNewPhoneReadsTheBundle() {
        fresh()
        c.rotate() // the creator starts epoch 1 with everybody; the members switch when they read the bundle
        repeat(2) { c.phones.forEach { p -> runBlocking { p.sync.round(c.listId, emptyList()) } } }
        val old = c.phones[1]
        assertEquals(1L, runBlocking { old.store.local(c.listId)!!.epoch })
        val n = newPhone()
        val code = shownCode(old, receive(n))
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(1L, local.epoch)
        assertEquals(old.hex, local.ownMemberPub)
        assertTrue(local.bundle != null)
        val lk = (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
        assertEquals(1L, lk.current)
        assertArrayEquals(c.keyFor(1), lk.keys.getValue(1L))
        // The new phone reads and publishes at epoch 1.
        assertTrue(runBlocking { n.sync.round(c.listId, emptyList()) } is Sync.Outcome.Done)
    }
}
