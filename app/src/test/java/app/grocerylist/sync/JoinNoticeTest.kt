package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.messages.KeyFile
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

/** The joiner's look for the closed notice; a Welcome always wins. */
@RunWith(RobolectricTestRunner::class)
class JoinNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private lateinit var c: Cluster
    private lateinit var joiner: Phone

    private fun setUp(seed: Long) {
        c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        val kp = Schnorr.generate(c.rnd)
        joiner = Phone(kp, kp.secret.bytes(), tmp.newFolder("j$seed"), Cluster.ctx(), c.relays, { now }, c.rnd)
    }

    private fun join(p: Phone = joiner) = Join(p.store, p.keys, p.sync, { now }, c.rnd)
    private fun invitations(p: Phone) = Invitations(p.store, p.keys, p.sync, { now }, c.rnd)
    private fun approve(p: Phone) = Approve(p.store, p.keys, p.sync, { now }, c.rnd)
    private fun pendingJoins() = (joiner.keys.load() as? KeyFile.Load.Ok)?.data?.joins.orEmpty()
    private fun joinerHex(): String = Hex.encode(Schnorr.publicKey(SecretKey.fromBytes(pendingJoins().getValue(c.listId).member)!!))

    private suspend fun link(single: Boolean): Pair<String, String> =
        (invitations(c.phones[0]).make(c.listId, single, emptyList()) as Invitations.Made.Ok).let { it.link to it.id }

    /** The creator's notice for [id], published by hand: a notice that reached the relays before the Welcome. */
    private suspend fun noticeByHand(id: String) {
        val joinKey = Base64Text.decodeUrl(c.phones[0].store.read(c.listId)!!.invitations[id]!!.secret)!!
        c.relays.publish(c.urls, ClosedNotice.make(c.creator, c.nonce, joinKey, now, c.rnd))
    }

    @Test
    fun aNoticeFoundAtTheStartStopsTheJoinBeforeAnyKeyIsMade() = runBlocking {
        setUp(41)
        val (link, id) = link(single = false)
        assertTrue(invitations(c.phones[0]).close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        assertEquals(JoinState.NoLongerValid, join().start(link, "Bob", emptyList()))
        assertTrue(pendingJoins().isEmpty())
    }

    @Test
    fun aNoticeAfterTheRequestKeepsThePendingJoinAndAWelcomeLaterStillWins() = runBlocking {
        setUp(42)
        val (link, id) = link(single = true)
        assertTrue(join().start(link, "Bob", emptyList()) is JoinState.Waiting)
        noticeByHand(id)
        assertEquals(JoinState.NoLongerValid, join().check(c.listId, emptyList()))
        assertTrue("the pending join is kept", pendingJoins().containsKey(c.listId))
        val code = (join().state(c.listId) as JoinState.Waiting).code
        val made = approve(c.phones[0]).approve(c.listId, id, joinerHex(), code, "Bob", emptyList())
        assertTrue(made.toString(), made is Approve.Made.Ok)
        assertEquals(JoinState.Joined(c.listId), join().check(c.listId, emptyList()))
        assertNull(pendingJoins()[c.listId])
    }

    @Test
    fun aWelcomeAndANoticeOnTheRelaysTogetherGiveJoined() = runBlocking {
        setUp(43)
        val (link, id) = link(single = true)
        assertTrue(join().start(link, "Bob", emptyList()) is JoinState.Waiting)
        val code = (join().state(c.listId) as JoinState.Waiting).code
        assertTrue(approve(c.phones[0]).approve(c.listId, id, joinerHex(), code, "Bob", emptyList()) is Approve.Made.Ok)
        noticeByHand(id)
        assertEquals(JoinState.Joined(c.listId), join().check(c.listId, emptyList()))
    }
}
