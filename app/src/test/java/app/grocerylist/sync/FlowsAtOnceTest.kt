package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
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
 * Two sharing flows at once on one phone (both orders of starting them). The invariant: no exception, and the
 * list is either in one flow's result or in the other's, never half of both.
 */
@RunWith(RobolectricTestRunner::class)
class FlowsAtOnceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(171))
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun cluster(tag: String, seed: Long): Cluster =
        Cluster(tmp.newFolder(tag), Cluster.ctx(), relays, seed) { ATTACK_NOW }.also { it.setUp() }

    /** Both calls run on their own threads; [aFirst] says which one is started first. */
    private suspend fun <A, B> atOnce(aFirst: Boolean, a: suspend () -> A, b: suspend () -> B): Pair<A, B> = coroutineScope {
        val (x, y) = if (aFirst) {
            val x = async(Dispatchers.Default) { a() }
            x to async(Dispatchers.Default) { b() }
        } else {
            val y = async(Dispatchers.Default) { b() }
            async(Dispatchers.Default) { a() } to y
        }
        x.await() to y.await()
    }

    @Test
    fun approveAndRemoveAtOnceInEitherOrder() = runBlocking {
        for ((i, aFirst) in listOf(true, false).withIndex()) {
            val c = cluster("ar$i", 172L + i)
            val creator = c.creatorPhone
            val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
            val joiner = c.freshPhone(tmp.root, relays, 180 + i)
            Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
            val pub = joiner.pendingKeyPair(c.listId).publicKey
            val code = app.grocerylist.crypto.Derive.checkCode(c.listId16, pub)

            val (approved, removed) = atOnce(aFirst,
                { Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).approve(c.listId, made.id, Hex.encode(pub), code, "Dana", emptyList()) },
                { Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, c.phones[2].hex, emptySet(), emptySet(), emptyList()) })
            assertTrue("order $aFirst: removal $removed", removed is Remove.Made.Ok)
            // The removal closes the open invitation: the approval is either first (and kept) or refused, nothing between.
            assertTrue("order $aFirst: approval $approved",
                approved is Approve.Made.Ok || approved == Approve.Made.Refused(SharingRefusal.InvitationClosed))
            val members = runBlocking { Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).members(c.listId) }!!.rows.map { it.key }
            assertEquals("order $aFirst: the removed person is out", false, c.phones[2].hex in members)
            assertEquals("order $aFirst: the approved person is in exactly when approved", approved is Approve.Made.Ok, Hex.encode(pub) in members)
            assertEquals("order $aFirst: the list is at epoch 1", 1L, creator.store.local(c.listId)!!.epoch)
            assertTrue("order $aFirst: an ordinary round after both", runBlocking { c.phones[1].sync.round(c.listId, emptyList()) } is Sync.Outcome.Done)
        }
    }

    @Test
    fun removeAndMoveAtOnceInEitherOrder() = runBlocking {
        for ((i, aFirst) in listOf(true, false).withIndex()) {
            val c = cluster("rm$i", 190L + i)
            val creator = c.creatorPhone
            val qr = MoveQr.make(Schnorr.generate(c.rnd).publicKey, hosts)
            val (removed, moved) = atOnce(aFirst,
                { Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, c.phones[2].hex, emptySet(), emptySet(), emptyList()) },
                { MoveOut(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, c.rnd).start(qr, emptyList()) })
            // Whatever won, the phone is consistent: a moving list is locked, a removal is on the relays and in the key file.
            val local = creator.store.local(c.listId)
            assertTrue("order $aFirst: list still here", local != null)
            if (moved is MoveOut.Started.Shown) assertEquals("order $aFirst: moving", LocalState.MOVING, local!!.state)
            if (removed is Remove.Made.Ok) assertEquals("order $aFirst: removal epoch", 1L, local!!.epoch)
        }
    }

    @Test
    fun aMemberLeavesAtOnceWithAnIncomingRound() = runBlocking {
        for ((i, aFirst) in listOf(true, false).withIndex()) {
            val c = cluster("lr$i", 200L + i)
            c.phones.forEach { runBlocking { it.sync.round(c.listId, emptyList()) } }
            val leaver = c.phones[1]
            val (left, round) = atOnce(aFirst,
                { Leave(leaver.store, leaver.keys).leave(c.listId) },
                { leaver.sync.round(c.listId, emptyList()) })
            assertEquals("order $aFirst: leave", LeaveResult.LEFT, left)
            assertNull("order $aFirst: no key of the list stays after leaving", (leaver.keys.load() as KeyFile.Load.Ok).data.lists[c.listId])
            assertEquals("order $aFirst: the list is read-only here", LocalState.LEFT, leaver.store.local(c.listId)!!.state)
            assertTrue("order $aFirst: the round ends without an exception: $round", round is Sync.Outcome)
        }
    }
}
