package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.data.LocalState
import app.grocerylist.relay.Filter
import app.grocerylist.relay.connectionOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/**
 * Two operations of the old phone against each other, with the second one started at each write of the first.
 * After every pair one of two things holds: the lists are locked and the move is open, or the lists are unlocked,
 * no code is held, and no move event with content is on a relay.
 */
@RunWith(RobolectricTestRunner::class)
class MovePairsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private var runNo = 0
    private lateinit var relays: FakeRelays
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private enum class Op { START, CANCEL, CHECK_AGAIN, DELETE_HERE, COMPLETE_DELETION }

    /** A new set of phones, relays and keys for every scenario. */
    private fun fresh() {
        runNo++
        relays = FakeRelays(Random(runNo))
        c = Cluster(File(tmp.root, "run$runNo"), Cluster.ctx(), relays, 60L + runNo) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd)

    private fun newPhone(): Phone {
        val bytes = c.secretOf(120 + runNo)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new$runNo").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun receive(n: Phone): String =
        (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) } as MoveIn.Receive.Ready).qr

    private fun perform(op: Op, o: MoveOut, qr: String) {
        runBlocking {
            when (op) {
                Op.START -> o.start(qr, emptyList())
                Op.CANCEL -> o.cancel()
                Op.CHECK_AGAIN -> o.checkAgain(emptyList())
                Op.DELETE_HERE -> o.deleteHere()
                Op.COMPLETE_DELETION -> o.completeDeletion()
            }
        }
    }

    private class Run(val writes: List<String>, val old: Phone, val qr: String)

    /**
     * One run: [first] on the old phone, with [second] started at its write number [at] (null: none). A move that is
     * open first is started before [first] when [first] is not a start. Returns the writes of [first] in order.
     */
    private fun scenario(first: Op, second: Op, at: Int?): Run {
        fresh()
        val old = c.phones[1]
        val n = newPhone()
        val qr = receive(n)
        if (first != Op.START) runBlocking { outOf(old).start(qr, emptyList()) }
        val writes = ArrayList<String>()
        old.hook = { name ->
            if (at != null && writes.size == at) {
                // The second operation's own refusals and stops are its answer: only the state after the pair is checked.
                try { perform(second, outOf(old), qr) } catch (e: Exception) { }
            }
            writes += name
        }
        try { perform(first, outOf(old), qr) } catch (e: Exception) { }
        old.hook = {}
        return Run(writes, old, qr)
    }

    private fun assertOneOfTwoStates(old: Phone, qr: String, what: String) {
        val locals = runBlocking { old.store.allLocal() }.filter { it.listId == c.listId }
        val status = runBlocking { outOf(old).status() }
        if (locals.any { it.state == LocalState.MOVING }) {
            assertTrue("$what: locked, but the move is not open: $status", status is MoveOut.Status.Waiting || status is MoveOut.Status.Interrupted)
        } else {
            assertEquals("$what: unlocked, status", MoveOut.Status.Idle, status)
            assertTrue("$what: a code is held while unlocked", locals.all { it.moveCode == null })
            val ePub = MoveQr.parse(qr)!!.ephemeralPub
            val events = runBlocking {
                old.sync.query(connectionOrder(hosts, emptyList()), Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(ePub))))
            }.values.flatMap { it.events }
            assertTrue("$what: an event with content is on a relay", events.all { it.content.isEmpty() })
        }
    }

    @Test
    fun everyPairOfOperationsLeavesOneOfTwoStates() {
        for (first in Op.values()) for (second in Op.values()) {
            val writes = scenario(first, second, null).writes
            for (at in writes.indices) {
                val r = scenario(first, second, at)
                assertOneOfTwoStates(r.old, r.qr, "$first with $second at write ${writes[at]} ($at)")
            }
        }
    }
}
