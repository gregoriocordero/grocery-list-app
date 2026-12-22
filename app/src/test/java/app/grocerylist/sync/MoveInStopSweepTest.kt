package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.StateMessage
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.shared.AddRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * The new phone is killed after each write of confirm and of resume (key file, database, relays), restarts and resumes.
 * Three lists move: [known] was on the new phone before (it was a plain member; the old phone's membership wins),
 * [creator] was made by the new phone (it keeps its creator key; the old phone's key signs the acknowledgement), and
 * [normal] is new here. The stops are numbered from a run without a kill, so every write of the flow is covered, also
 * those of the rounds that carry the acknowledgement and each relay write (the relay has the event, the phone does not know).
 * After each stop: no rows without keys, no key lost, and an open confirmation is not replaced;
 * After the restart: no acknowledgement before the keys and rows of the list, and everything is finished
 * without the code), then the old phone checks and deletes, and both sides are compared.
 */
@RunWith(RobolectricTestRunner::class)
class MoveInStopSweepTest {
    @get:Rule val tmp = TemporaryFolder()
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private inner class Attempt(tag: String) {
        val relays = FakeRelays(Random(211))
        val c = Cluster(tmp.newFolder(tag), Cluster.ctx(), relays, 211) { ATTACK_NOW }.also { it.setUp() }
        val old = c.phones[1]
        val n = c.phones[2]
        val known = c.listId
        val keyOf = HashMap<String, ByteArray>().apply { put(known, c.k0) }
        val creator = extraList(creator = n, members = listOf(old), seed = 31)
        val normal = extraList(creator = old, members = emptyList(), seed = 32)
        val ids = listOf(known, creator, normal)
        val code: String
        val ack: ByteArray
        val before: Map<String, ByteArray>

        /** Every write of the new phone's flows, in order (the key file, the database, the relays). */
        val log = ArrayList<String>()
        var stopAt: Int? = null
        private val hook: (String) -> Unit = { label -> log += label; if (log.size - 1 == stopAt) throw Crash(label) }

        /** The relays as the new phone sees them: a publish that reached them counts as a write. */
        private val port = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
                relays.publish(urls, event).also { hook("relay") }
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = relays.query(urls, filter)
        }

        init {
            val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr
            ack = Move.ack(MoveQr.parse(qr)!!.ephemeralPub)
            code = (runBlocking { MoveOut(old.store, old.keys, old.sync, { ATTACK_NOW }, c.rnd).start(qr, emptyList()) } as MoveOut.Started.Shown).code
            before = ids.associateWith { old.stateBytes(it) }
        }

        fun moveIn() = MoveIn(n.store, n.keys, Sync(n.store, n.keys, port, { ATTACK_NOW }, c.rnd) { hook(it) }, c.rnd, { ATTACK_NOW }) { hook(it) }

        /** One run of [block] that is killed after write number [at] (null: not killed). Returns the kill, if it came. */
        fun run(at: Int?, block: suspend (MoveIn) -> Any?): Throwable? {
            log.clear()
            stopAt = at
            return runCatching { runBlocking { block(moveIn()) } }.exceptionOrNull()
        }

        fun confirm(at: Int?) = run(at) { it.confirm(code, hosts, emptyList()) }

        fun resume(at: Int?) = run(at) { it.resume(emptyList()) }

        /** A list with [creator] as its creator and [members] as members, on the three relays, on every phone that belongs to it. */
        private fun extraList(creator: Phone, members: List<Phone>, seed: Int): String {
            val nonce = Fixture.nonce(seed)
            val id16 = Fixture.listId(creator.kp, nonce)
            val id = Derive.listIdToken(id16)
            val key = ByteArray(32) { (it * 5 + seed).toByte() }
            val adds = members.mapIndexed { i, m ->
                val inv = Fixture.inv(seed % 7 + i)
                val sig = Hex.encode(Derive.addSignature(creator.kp.secret, id16, 0, m.kp.publicKey, inv, "Member$seed$i", c.rnd))
                AddRecord(m.hex, "Member$seed$i", creator.hex, sig, inv)
            }
            val state = Fixture.state(id16, creator.kp, hi = 5, relays = c.hosts.toSet()).copy(adds = adds.toSet())
            runBlocking {
                for (p in listOf(creator) + members) {
                    p.store.createList(state, LocalList(id, creator.hex, Base64Text.encodeUrl(nonce), p.hex, 0, LocalState.NORMAL))
                    p.keys.update { d -> d.copy(lists = d.lists + (id to ListKeys(p.secret, 0, mapOf(0L to key)))) }
                }
            }
            keyOf[id] = key
            return id
        }

        /** Whether a relay holds a snapshot of the old phone's member key that carries the acknowledgement. */
        fun acknowledgementOnRelays(id: String): Boolean {
            val key = keyOf.getValue(id)
            val id16 = Base64Text.decodeUrl(id)!!
            val found = runBlocking { relays.query(c.urls, Filter(kinds = listOf(GROCERY_KIND), authors = listOf(old.hex), dTags = listOf(Derive.dState(key)))) }
            return found.values.flatMap { it.events }.any { e ->
                (StateMessage.open(e, setOf(old.hex), id16, 0, key) as? StateMessage.Opened.Ok)?.movedAck?.contentEquals(ack) == true
            }
        }

        fun data() = (n.keys.load() as KeyFile.Load.Ok).data

        /** Rules A, B and D at one moment. */
        fun rules(stage: String) {
            val d = data()
            for (l in runBlocking { n.store.allLocal() }) {
                if (l.state != LocalState.LEFT) assertTrue("$stage: the rows of ${l.listId} have a key", d.lists.containsKey(l.listId))
            }
            val slot = d.move
            if (slot is MoveSlot.Ack) {
                // B: every received key is in the file until its list is finished, with the key the old phone gave.
                for ((token, r) in slot.lists) {
                    assertArrayEquals("$stage: key of $token", r.entry.key, d.lists.getValue(token).keys.getValue(0L))
                    if (!r.stored) continue
                    assertNotNull("$stage: $token is marked stored but has no rows", runBlocking { n.store.local(token) })
                }
                assertEquals("$stage: a new code is refused while the confirmation is open", MoveIn.Receive.WaitingForAck, runBlocking { moveIn().receive(hosts) })
                assertTrue("$stage: the slot is still the confirmation", data().move is MoveSlot.Ack)
            }
            // A: the acknowledgement of a list is on a relay only when its keys and rows are here.
            for (id in ids) {
                if (acknowledgementOnRelays(id)) {
                    assertTrue("$stage: $id is acknowledged without a key", d.lists.containsKey(id))
                    assertNotNull("$stage: $id is acknowledged without rows", runBlocking { n.store.local(id) })
                }
            }
        }
    }

    @Test
    fun aKillAfterEachWriteOfConfirmAndOfResumeIsFinishedWithoutTheCode() {
        val dry = Attempt("dry")
        assertNull(dry.confirm(null))
        val writes = dry.log.toList()
        assertTrue("the flow has writes: $writes", writes.size >= 10 && writes[0] == "keys" && "relay" in writes && "ackSent" in writes)

        for (stop in writes.indices) {
            val a = Attempt("kill-$stop")
            assertTrue("stop $stop (${writes[stop]}) was reached", a.confirm(stop) is Crash)
            a.rules("stop $stop (${writes[stop]})")
            restartAndCheck(a, "stop $stop (${writes[stop]})")
        }
    }

    @Test
    fun aSecondKillInsideResumeIsFinishedByTheNextStart() {
        val dry = Attempt("dry2")
        assertTrue(dry.confirm(0) is Crash)
        assertNull(dry.resume(null))
        val writes = dry.log.toList()
        assertTrue("resume has writes: $writes", writes.size >= 8)

        for (stop in writes.indices) {
            val a = Attempt("again-$stop")
            assertTrue(a.confirm(0) is Crash)
            assertTrue("stop $stop (${writes[stop]}) was reached", a.resume(stop) is Crash)
            a.rules("second stop $stop (${writes[stop]})")
            restartAndCheck(a, "second stop $stop (${writes[stop]})")
        }
    }

    /** The next start: resume without the code, then the old phone checks and deletes, then both sides are compared. */
    private fun restartAndCheck(a: Attempt, stage: String) {
        assertNull("$stage: resume at the next start", a.resume(null))
        a.rules("$stage, after the restart")
        assertTrue("$stage: nothing is left open", a.data().move == null)
        for (id in a.ids) assertTrue("$stage: $id is acknowledged", a.acknowledgementOnRelays(id))
        assertEquals("$stage: the old phone is done", MoveOut.Check.Done,
            runBlocking { MoveOut(a.old.store, a.old.keys, a.old.sync, { ATTACK_NOW }, a.c.rnd).checkAgain(emptyList()) })

        // Both sides: the old phone holds nothing, the new phone holds all three lists with the right member keys and the same rows.
        assertTrue("$stage: the old phone has no list", runBlocking { a.old.store.allLocal() }.isEmpty())
        assertTrue("$stage: the old phone has no key", (a.old.keys.load() as KeyFile.Load.Ok).data.lists.isEmpty())
        assertNull("$stage: the old phone has no slot", (a.old.keys.load() as KeyFile.Load.Ok).data.move)
        val own = mapOf(a.known to a.old, a.normal to a.old, a.creator to a.n)
        for (id in a.ids) {
            val local = runBlocking { a.n.store.local(id) }!!
            val member = own.getValue(id)
            assertEquals("$stage: $id state", LocalState.NORMAL, local.state)
            assertEquals("$stage: $id member", member.hex, local.ownMemberPub)
            assertArrayEquals("$stage: $id member key", member.secret, a.data().lists.getValue(id).member)
            assertArrayEquals("$stage: $id list key", a.keyOf.getValue(id), a.data().lists.getValue(id).keys.getValue(0L))
            assertArrayEquals("$stage: $id rows", a.before.getValue(id), a.n.stateBytes(id))
        }
        assertEquals("$stage: no other list", a.ids.toSet(), a.data().lists.keys)
    }
}
