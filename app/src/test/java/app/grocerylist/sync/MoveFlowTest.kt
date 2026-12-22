package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import kotlinx.coroutines.runBlocking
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

/** A whole move, from both sides: acknowledgement, check again, delete here. */
@RunWith(RobolectricTestRunner::class)
class MoveFlowTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(17))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }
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

    @Test
    fun memberMoveEndsWithAcknowledgementAndDeletionOnTheOldPhone() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 71)
        val qr = receive(n)
        val code = shownCode(old, qr)
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(old).checkAgain(emptyList()) })

        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        // The new phone's slot is cleared once every list was accepted; the acknowledgement stays in the database.
        assertNull((n.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(old.hex, runBlocking { n.store.local(c.listId)!!.ownMemberPub })

        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNull(runBlocking { old.store.read(c.listId) })
        assertTrue((old.keys.load() as KeyFile.Load.Ok).data.lists.isEmpty())
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(old).status() })
    }

    @Test
    fun creatorMoveEndsWithDeletionOnTheOldPhone() {
        fresh()
        val old = c.creatorPhone
        val n = newPhone("new", 72)
        val code = shownCode(old, receive(n))
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertNull(runBlocking { old.store.read(c.listId) })
        // The new phone is the creator now and can edit and publish.
        runBlocking { n.store.update(c.listId) { s -> (addCategory(s, n.hex, "CAT00003", "Fruit") as Outcome.Done).state } }
        assertTrue(runBlocking { n.sync.round(c.listId, emptyList()) } is Sync.Outcome.Done)
    }

    @Test
    fun deleteHereWorksWhileTheAcknowledgementIsNotSeen() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 73)
        val code = shownCode(old, receive(n))
        // The relays take the new phone's snapshot but do not keep it: the old phone cannot see the acknowledgement.
        c.urls.forEach { relays.relay(it).withhold = true }
        val confirmed = runBlocking { inOf(n).confirm(code, hosts, emptyList()) }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), confirmed)
        assertEquals(MoveOut.Check.Waiting(0, 1), runBlocking { outOf(old).checkAgain(emptyList()) })
        assertEquals(MoveOut.Status.Waiting(shownCodeOf(old), 1), runBlocking { outOf(old).status() })

        relays.healthy()
        assertTrue(runBlocking { outOf(old).deleteHere() })
        assertNull(runBlocking { old.store.read(c.listId) })
        // The new phone keeps working after the old phone deleted its copy.
        runBlocking { n.store.update(c.listId) { s -> (addCategory(s, n.hex, "CAT00004", "Bread") as Outcome.Done).state } }
        assertTrue(runBlocking { n.store.read(c.listId)!! }.categories.containsKey("CAT00004"))
    }

    private fun shownCodeOf(o: Phone): String = (runBlocking { outOf(o).status() } as MoveOut.Status.Waiting).code

    @Test
    fun aListWithoutAcknowledgementKeepsTheOldPhoneWaitingUntilItArrives() {
        fresh()
        val old = c.phones[1]
        // A second shared list of the old phone, on a relay of its own.
        val lateRelay = "relay-late.example"
        val share = Share(old.store, old.keys, old.sync) { old.hook(it) }
        val nonce = Fixture.nonce(91)
        val listId16 = Fixture.listId(old.kp, nonce)
        val id = Derive.listIdToken(listId16)
        runBlocking { old.store.createList(Fixture.state(listId16, old.kp, hi = 5, relays = emptySet()), LocalList(id, old.hex, Base64Text.encodeUrl(nonce), old.hex, 0, LocalState.NORMAL)) }
        old.keys.update { d -> d.copy(lists = d.lists + (id to ListKeys(old.secret, 0, mapOf(0L to c.k0)))) }
        val made = runBlocking { share.share(id, null, listOf(lateRelay), emptyList()) } as Share.Made.Ok
        assertTrue(made.round is Sync.Outcome.Done)
        val n = newPhone("new", 74)
        val code = shownCode(old, receive(n))
        assertEquals(MoveOut.Status.Waiting(code, 2), runBlocking { outOf(old).status() })

        // The relay of the second list keeps nothing: its acknowledgement is missing.
        relays.relay("wss://$lateRelay/").withhold = true
        assertEquals(MoveIn.Confirmed.Moved(2, acknowledged = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        assertEquals(MoveOut.Check.Waiting(1, 2), runBlocking { outOf(old).checkAgain(emptyList()) })
        assertEquals(2, runBlocking { old.store.allLocal() }.count { it.state == app.grocerylist.data.LocalState.MOVING })

        // The relay said yes and kept nothing: the confirmation is closed here, and the next sync round of the list sends its snapshot again.
        relays.healthy()
        runBlocking { n.store.allLocal().forEach { n.sync.round(it.listId, emptyList()) } }
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
        assertTrue(runBlocking { old.store.allLocal() }.isEmpty())
        assertTrue((old.keys.load() as KeyFile.Load.Ok).data.move == null)
    }

    @Test
    fun aPendingJoinOnTheNewPhoneSurvivesTheMove() {
        fresh()
        val old = c.phones[1]
        val n = newPhone("new", 75)
        val token = Derive.listIdToken(ByteArray(16) { 9 })
        n.keys.update { d ->
            d.copy(joins = d.joins + (token to app.grocerylist.messages.PendingJoin(ByteArray(16) { 3 }, now + 3600, hosts, c.secretOf(51), "Ana", now, "request")))
        }
        val code = shownCode(old, receive(n))
        assertTrue(runBlocking { inOf(n).confirm(code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        assertTrue((n.keys.load() as KeyFile.Load.Ok).data.joins.containsKey(token))
    }
}
