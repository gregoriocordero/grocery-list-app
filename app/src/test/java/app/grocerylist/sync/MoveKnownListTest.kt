package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.data.LocalState
import app.grocerylist.shared.AddRecord
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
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
import kotlin.random.Random

/**
 * The new phone already knows the list: a read-only copy or a normal membership gives way to the old
 * phone's membership; the creator keeps its own key and the acknowledgement is signed with the old key; a newer epoch
 * comes with its own adds, bundle and key. Invented names and keys only.
 */
@RunWith(RobolectricTestRunner::class)
class MoveKnownListTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(41))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    /** Passes everything on, except publishes by [author] while [refuse] is set: a relay that does not take that author. */
    private class Refusing(val inner: RelayPort) : RelayPort {
        @Volatile var refuse = false
        @Volatile var author: String? = null
        override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
            if (refuse && event.pubkey == author) urls.associateWith { PublishResult(PublishStatus.UNREACHABLE) } else inner.publish(urls, event)
        override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = inner.query(urls, filter)
    }

    private fun fresh() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 11) { now }
        c.setUp()
    }

    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }

    private fun inOf(p: Phone, port: RelayPort = relays) = MoveIn(p.store, p.keys, Sync(p.store, p.keys, port, { now }, c.rnd), c.rnd, { now }) { p.hook(it) }

    @Test
    fun aReadOnlyCopyBecomesANormalMemberOfTheOldPhone() {
        fresh()
        val old = c.phones[1]
        val n = c.phones[2]
        runBlocking {
            n.store.changeLocal(c.listId) {
                it.copy(state = LocalState.LEFT, notInList = true, publishedHash = "00".repeat(32), pendingEvent = "{}", pendingHash = "ab", lastEvent = "{}", lastCreatedAt = 99)
            }
        }
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        // This phone's own entry is replaced by the old phone's: it stays in the member list.
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true, oldEntryStays = true), runBlocking { inOf(n).confirm(code, hosts, emptyList()) })
        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(LocalState.NORMAL, local.state)
        assertEquals(false, local.notInList)
        assertEquals(old.hex, local.ownMemberPub)
        // The old phone's record is gone; the round after the move wrote this phone's own record with the old key.
        assertTrue(local.publishedHash != "00".repeat(32))
        assertTrue(local.lastEvent != "{}")
        assertNull(local.pendingEvent)
        assertNull(local.pendingHash)
        assertTrue("created_at past the stale 99: ${local.lastCreatedAt}", local.lastCreatedAt > 99)
        assertArrayEquals(old.secret, (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId).member)
    }

    @Test
    fun theCreatorKeepsItsKeyAndTheAcknowledgementWaitsForAnAcceptingRelay() {
        fresh()
        val old = c.phones[1]
        val creator = c.creatorPhone
        val port = Refusing(relays).apply { refuse = true; author = old.hex }
        val qr = (runBlocking { MoveIn(creator.store, creator.keys, Sync(creator.store, creator.keys, port, { now }, c.rnd), c.rnd, { now }).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        val inCreator = MoveIn(creator.store, creator.keys, Sync(creator.store, creator.keys, port, { now }, c.rnd), c.rnd, { now })

        // No relay takes the acknowledgement: not acknowledged, the confirmation stays open, the creator keeps its key.
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = false), runBlocking { inCreator.confirm(code, hosts, emptyList()) })
        assertTrue((creator.keys.load() as KeyFile.Load.Ok).data.move is MoveSlot.Ack)
        assertEquals(creator.hex, runBlocking { creator.store.local(c.listId)!!.ownMemberPub })
        assertArrayEquals(c.creatorBytes, (creator.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId).member)

        // Resume sends it again, without a new code; the old phone sees it and finishes.
        port.refuse = false
        assertTrue(runBlocking { inCreator.resume(emptyList()) })
        assertNull((creator.keys.load() as KeyFile.Load.Ok).data.move)
        assertEquals(MoveOut.Check.Done, runBlocking { outOf(old).checkAgain(emptyList()) })
    }

    @Test
    fun aNewerEpochComesWithItsOwnAddsBundleAndKey() {
        fresh()
        val old = c.phones[1]
        c.rotate(epoch = 1, members = listOf(0, 1, 2))
        runBlocking { c.creatorPhone.sync.round(c.listId, emptyList()) } // publishes the epoch 1 bundle
        runBlocking { old.sync.round(c.listId, emptyList()) }
        val oldLocal = runBlocking { old.store.local(c.listId)!! }
        assertEquals(1L, oldLocal.epoch)

        val n = c.phones[2] // still at epoch 0
        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        assertTrue(runBlocking { inOf(n).confirm(code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        val local = runBlocking { n.store.local(c.listId)!! }
        assertEquals(1L, local.epoch)
        assertEquals(oldLocal.bundle, local.bundle)
        val lk = (n.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
        assertEquals(1L, lk.current)
        assertArrayEquals(c.keyFor(1), lk.keys.getValue(1L))
    }

    @Test
    fun onlyTheNewerEpochsAddsComeAlong() {
        fresh()
        val old = c.phones[1]
        c.rotate(epoch = 1, members = listOf(0, 1, 2))
        runBlocking { c.creatorPhone.sync.round(c.listId, emptyList()) }
        runBlocking { old.sync.round(c.listId, emptyList()) }
        val theirs = AddRecord("dd".repeat(32), "New add", "ee".repeat(32), "ff".repeat(64), "BBBBBBBB")
        runBlocking { old.store.update(c.listId) { it.copy(adds = setOf(theirs)) } }
        val n = c.phones[2] // still at epoch 0, with an add of its own from that epoch
        val mine = AddRecord("aa".repeat(32), "Old add", "bb".repeat(32), "cc".repeat(64), "AAAAAAAA")
        runBlocking { n.store.update(c.listId) { it.copy(adds = setOf(mine)) } }

        val qr = (runBlocking { inOf(n).receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { outOf(old).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        assertTrue(runBlocking { inOf(n).confirm(code, hosts, emptyList()) } is MoveIn.Confirmed.Moved)
        assertEquals(setOf(theirs), runBlocking { n.store.read(c.listId)!!.adds })
    }
}
