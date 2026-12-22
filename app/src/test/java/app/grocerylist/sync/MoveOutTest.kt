package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.data.LocalList
import org.json.JSONArray
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.PendingJoin
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.relay.Filter
import app.grocerylist.relay.connectionOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The old phone up to the move code. Invented names and keys only. */
@RunWith(RobolectricTestRunner::class)
class MoveOutTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(11))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun fresh(): Cluster {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 5) { now }
        c.setUp()
        return c
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }

    /** A new phone's ephemeral key E, as the test holds it (the new phone keeps the secret). */
    private fun ephemeral(n: Int): KeyPair = c.keyOf(c.secretOf(40 + n))

    private fun moveEvents(e: KeyPair): List<app.grocerylist.crypto.NostrEvent> = runBlocking {
        val urls = connectionOrder(c.hosts, emptyList())
        relays.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(e.publicKey))))
            .values.flatMap { it.events }.distinctBy { it.id }
    }

    @Test
    fun qrTextRoundTripsAndRejectsOthers() {
        fresh()
        val e = ephemeral(1)
        val text = MoveQr.make(e.publicKey, hosts)
        val parsed = MoveQr.parse(text) ?: throw AssertionError("the QR text parses")
        assertTrue(parsed.ephemeralPub.contentEquals(e.publicKey))
        assertEquals(hosts, parsed.hosts)
        assertNull(MoveQr.parse("grocery-move/v1.short.relay-a.example_relay-b.example"))
        assertNull(MoveQr.parse(text + "_relay-c.example"))
        assertNull(MoveQr.parse(text.replace("relay-b.example", "relay-a.example")))
        assertNull(MoveQr.parse(""))
    }

    @Test
    fun planKeepsUnsharedListsOut() {
        fresh()
        val other16 = Fixture.listId(c.creator, Fixture.nonce(21)) // the cluster's list uses nonce 9
        val other = Derive.listIdToken(other16)
        runBlocking {
            // A list that was never shared: no relay in its state.
            c.creatorPhone.store.createList(
                Fixture.state(other16, c.creator, relays = emptySet()),
                LocalList(other, Hex.encode(c.creator.publicKey), Base64Text.encodeUrl(Fixture.nonce(21)), c.creatorPhone.hex, 0, LocalState.NORMAL),
            )
            val plan = outOf(c.creatorPhone).plan()
            assertEquals(listOf(c.listId), plan.moving)
            assertEquals(listOf(other), plan.notShared)
        }
    }

    @Test
    fun startLocksSavesCodeAndSendsTheMoveEvent() {
        fresh()
        val member = c.phones[1]
        val e = ephemeral(1)
        val started = runBlocking { outOf(member).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        val shown = (started as? MoveOut.Started.Shown) ?: throw AssertionError("the start shows a code: $started")
        assertTrue(shown.sent)
        assertEquals(emptyList<String>(), shown.notShared)
        assertEquals(16, shown.code.count { it.isLetterOrDigit() }) // four groups of four, with separators

        // The lock and the code are stored; the acknowledgement that the new phone must send is in the key file.
        val local = runBlocking { member.store.local(c.listId)!! }
        assertEquals(LocalState.MOVING, local.state)
        assertEquals(shown.code, local.moveCode)
        val slot = (member.keys.load() as KeyFile.Load.Ok).data.move
        assertTrue(slot is MoveSlot.Out && slot.ephemeralPub.contentEquals(e.publicKey))
        assertEquals(MoveOut.Status.Waiting(shown.code, 1), runBlocking { outOf(member).status() })

        // The event opens with E and the code the old phone showed: the new phone can use it.
        val events = moveEvents(e)
        assertEquals(1, events.size)
        val opened = Move.open(events, e.secret, e.publicKey, shown.code)
        assertTrue("the code opens the move: $opened", opened is Move.Opened.Ok)
        assertTrue(runBlocking { member.store.read(c.listId)!!.relays } == c.hosts.toSet())
        // Locked: an edit is refused, and a second move is refused without a write.
        try {
            runBlocking { member.store.update(c.listId) { it } }
            fail("the moving list must refuse edits")
        } catch (x: app.grocerylist.data.ListLocked) {
            // expected
        }
        val again = runBlocking { outOf(member).start(MoveQr.make(ephemeral(2).publicKey, hosts), emptyList()) }
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.AlreadyMoving), again)
        assertEquals(shown.code, runBlocking { member.store.local(c.listId)!!.moveCode })
    }

    @Test
    fun noRelayAcceptingTheLastSnapshotUnlocksEverythingAndSendsNothing() {
        fresh()
        val member = c.phones[1]
        c.urls.forEach { relays.relay(it).silent = true }
        val e = ephemeral(3)
        val started = runBlocking { outOf(member).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        assertEquals(MoveOut.Started.LatestNotSaved, started)
        relays.healthy()
        assertEquals(LocalState.NORMAL, runBlocking { member.store.local(c.listId)!!.state })
        assertEquals(null, runBlocking { member.store.local(c.listId)!!.moveCode })
        assertNull((member.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(member).status() })
        assertEquals(emptyList<app.grocerylist.crypto.NostrEvent>(), moveEvents(e))
    }

    @Test
    fun badQrWritesNothing() {
        fresh()
        val member = c.phones[1]
        val before = member.stateBytes(c.listId).toList()
        val r = runBlocking { outOf(member).start("not a move code", emptyList()) }
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.BadQr), r)
        assertEquals(MoveOut.Status.Idle, runBlocking { outOf(member).status() })
        assertEquals(before, member.stateBytes(c.listId).toList())
        assertEquals(LocalState.NORMAL, runBlocking { member.store.local(c.listId)!!.state })
    }

    @Test
    fun aWaitingWelcomeAfterTheLastRoundStopsTheMove() {
        fresh()
        val member = c.phones[1]
        runBlocking { member.store.changeLocal(c.listId) { it.copy(pendingWelcomes = """{"${c.phones[2].hex}":"{}"}""") } }
        val e = ephemeral(4)
        val started = runBlocking { outOf(member).start(MoveQr.make(e.publicKey, hosts), emptyList()) }
        assertEquals(MoveOut.Started.LatestNotSaved, started)
        val local = runBlocking { member.store.local(c.listId)!! }
        assertEquals(LocalState.NORMAL, local.state)
        assertNull(local.moveCode)
        assertNull((member.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(emptyList<app.grocerylist.crypto.NostrEvent>(), moveEvents(e))
    }

    @Test
    fun aRemovalBundleNotSentYetStopsTheMove() {
        fresh()
        val member = c.phones[1]
        runBlocking { member.store.changeLocal(c.listId) { it.copy(pendingBundle = "{}") } }
        c.urls.forEach { relays.relay(it).silent = true }
        val started = runBlocking { outOf(member).start(MoveQr.make(ephemeral(5).publicKey, hosts), emptyList()) }
        assertEquals(MoveOut.Started.LatestNotSaved, started)
        assertEquals(LocalState.NORMAL, runBlocking { member.store.local(c.listId)!!.state })
        assertEquals("{}", runBlocking { member.store.local(c.listId)!!.pendingBundle })
    }

    @Test
    fun aRelayStoppedOnTheOldPhoneIsNotNamedInTheMove() {
        fresh()
        val member = c.phones[1]
        val stopped = runBlocking { member.store.read(c.listId)!!.relays.sorted().first() }
        runBlocking { member.store.changeLocal(c.listId) { it.copy(stoppedRelays = JSONArray(listOf(stopped)).toString()) } }
        val qrHosts = listOf("relay-x.example", "relay-y.example")
        val started = runBlocking { outOf(member).start(MoveQr.make(ephemeral(7).publicKey, qrHosts), emptyList()) }
        assertTrue(started is MoveOut.Started.Shown)
        val slot = (member.keys.load() as KeyFile.Load.Ok).data.move as MoveSlot.Out
        assertFalse(stopped in slot.relays)
    }

    @Test
    fun aPendingJoinOnTheOldPhoneSurvivesTheMoveStart() {
        fresh()
        val member = c.phones[1]
        val token = Derive.listIdToken(ByteArray(16) { 9 })
        val join = PendingJoin(ByteArray(16) { 3 }, now + 3600, hosts, c.secretOf(50), "Ana", now, "request")
        member.keys.update { d -> d.copy(joins = d.joins + (token to join)) }
        val started = runBlocking { outOf(member).start(MoveQr.make(ephemeral(8).publicKey, hosts), emptyList()) }
        assertTrue(started is MoveOut.Started.Shown)
        assertTrue((member.keys.load() as KeyFile.Load.Ok).data.joins.containsKey(token))
    }
}
