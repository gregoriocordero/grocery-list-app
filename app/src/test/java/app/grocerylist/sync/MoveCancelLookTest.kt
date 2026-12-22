package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.Fixture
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

/** "Cancel move" looks first whether the new phone has finished. Invented data only. */
@RunWith(RobolectricTestRunner::class)
class MoveCancelLookTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(29))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private val urlLate = "wss://relay-late.example/"

    private fun fresh() { c = Cluster(tmp.root, Cluster.ctx(), relays, 9) { now }; c.setUp() }
    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }
    private fun slot(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.move
    private fun keyed(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.lists.keys
    private fun states(p: Phone) = runBlocking { p.store.allLocal() }.map { it.state }

    private fun newPhone(): Phone {
        val bytes = c.secretOf(85)
        return Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
    }

    /** Starts the move of [old]; returns the new phone and the code. */
    private fun started(old: Phone): Pair<Phone, String> {
        val n = newPhone()
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        return n to (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
    }

    private fun confirm(n: Phone, code: String) = runBlocking { inOf(n).confirm(code, hosts, emptyList()) }

    /** A second shared list of [old], on a relay of its own. */
    private fun addSecondList(old: Phone) {
        val share = Share(old.store, old.keys, old.sync) { old.hook(it) }
        val nonce = Fixture.nonce(91)
        val listId16 = Fixture.listId(old.kp, nonce)
        val id = Derive.listIdToken(listId16)
        runBlocking { old.store.createList(Fixture.state(listId16, old.kp, hi = 5, relays = emptySet()), LocalList(id, old.hex, Base64Text.encodeUrl(nonce), old.hex, 0, LocalState.NORMAL)) }
        old.keys.update { d -> d.copy(lists = d.lists + (id to ListKeys(old.secret, 0, mapOf(0L to c.k0)))) }
        runBlocking { share.share(id, null, listOf("relay-late.example"), emptyList()) } as Share.Made.Ok
    }

    private fun assertUntouched(old: Phone, lists: Int) {
        assertEquals(List(lists) { LocalState.MOVING }, states(old))
        assertEquals(lists, keyed(old).size)
        assertTrue(slot(old) is MoveSlot.Out)
    }

    @Test
    fun anAckOnEveryListFinishesTheMoveInsteadOfCancelling() {
        fresh()
        val old = c.phones[1]
        val (n, code) = started(old)
        confirm(n, code)
        val before = relays.relay(c.urls[0]).newestCreatedAt(old.hex)
        now += 100
        val result = runBlocking { outOf(old).cancelResult() }
        assertEquals(emptyList<LocalState>(), states(old))
        assertEquals(emptySet<String>(), keyed(old))
        assertNull(slot(old))
        assertEquals(MoveOut.Cancelled.NewPhoneFinished, result)
        // Nothing was published as the member after the look.
        assertTrue(relays.relay(c.urls[0]).newestCreatedAt(old.hex) <= maxOf(before, now - 100))
    }

    @Test
    fun aPartialAckKeepsTheOldPhoneLockedUntilCancelAnyway() {
        fresh()
        val old = c.phones[1]
        addSecondList(old)
        val (n, code) = started(old)
        confirm(n, code)
        relays.relay(urlLate).clearOwn(old.hex) // the second list's acknowledgement is not there
        assertEquals(MoveOut.Cancelled.NewPhoneFinishing, runBlocking { outOf(old).cancelResult() })
        assertUntouched(old, 2)
        assertEquals(MoveOut.Cancelled.Final, runBlocking { outOf(old).cancelResult(anyway = true) })
        assertEquals(List(2) { LocalState.NORMAL }, states(old))
    }

    @Test
    fun noRelayMeansUnknownAndCancelAnywayStillWorksOffline() {
        fresh()
        val old = c.phones[1]
        started(old)
        (c.urls + hosts.map { "wss://$it/" }).forEach { relays.relay(it).silent = true }
        assertEquals(MoveOut.Cancelled.Unknown, runBlocking { outOf(old).cancelResult() })
        assertUntouched(old, 1)
        assertEquals(MoveOut.Cancelled.RelaysNotInformed, runBlocking { outOf(old).cancelResult(anyway = true) })
        assertEquals(listOf(LocalState.NORMAL), states(old))
    }

    @Test
    fun aRelayThatDoesNotAnswerCompletelyIsUnknown() {
        fresh()
        val old = c.phones[1]
        started(old)
        (c.urls + hosts.map { "wss://$it/" }).forEach { relays.relay(it).dropQueries = true }
        assertEquals(MoveOut.Cancelled.Unknown, runBlocking { outOf(old).cancelResult() })
        assertUntouched(old, 1)
    }

    @Test
    fun cancelAnywayStillFinishesWhenEveryAckIsThere() {
        fresh()
        val old = c.phones[1]
        val (n, code) = started(old)
        confirm(n, code)
        assertEquals(MoveOut.Cancelled.NewPhoneFinished, runBlocking { outOf(old).cancelResult(anyway = true) })
        assertEquals(emptySet<String>(), keyed(old))
    }

    @Test
    fun relaysThatAnswerWithoutAnAckCancel() {
        fresh()
        val old = c.phones[1]
        started(old)
        assertEquals(MoveOut.Cancelled.Final, runBlocking { outOf(old).cancelResult() })
        assertEquals(listOf(LocalState.NORMAL), states(old))
    }

    @Test
    fun killedAfterTheLookNothingIsChanged() {
        fresh()
        val old = c.phones[1]
        val (n, code) = started(old)
        confirm(n, code)
        old.hook = { if (it == "looked") throw Crash(it) }
        val crashed = try { runBlocking { outOf(old).cancelResult() }; false } catch (e: Crash) { true }
        assertTrue("no stop after the look", crashed)
        assertUntouched(old, 1)
        old.hook = {}
        assertEquals(MoveOut.Cancelled.NewPhoneFinished, runBlocking { outOf(old).cancelResult() })
    }
}
