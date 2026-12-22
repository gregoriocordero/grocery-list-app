package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.JoinRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The requests the Share page shows. */
@RunWith(RobolectricTestRunner::class)
class RequestsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private lateinit var c: Cluster
    private lateinit var joinKey: ByteArray
    private lateinit var invId: String
    private var n = 0

    private fun setUp(seed: Long) {
        c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        runBlocking {
            val p = c.phones[0]
            invId = (Invitations(p.store, p.keys, p.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
            joinKey = Base64Text.decodeUrl(p.store.read(c.listId)!!.invitations[invId]!!.secret)!!
        }
        now += 600 // ten minutes after the invitation was made
    }

    private fun requests(p: Phone = c.phones[0]) = Requests(p.store, p.keys, p.sync) { now }

    /** A request as a joiner's phone would post it; returns the joiner's key in hex. */
    private suspend fun post(name: String, at: Long = now, key: ByteArray = joinKey): String {
        val kp = Schnorr.generate(java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(100L + n++) })
        c.relays.publish(c.urls, JoinRequest.make(kp, name, c.listId16, key, at, c.rnd))
        return Hex.encode(kp.publicKey)
    }

    private fun open(p: Phone = c.phones[0]): OpenRequests =
        (runBlocking { requests(p).requests(c.listId, emptyList()) } as Requests.Listed.Ok).open

    @Test
    fun listsThePeopleOldestFirstWithAgeAndWithoutThoseWhoDoNotBelong() = runBlocking {
        setUp(61)
        val bob = post("Bob", now - 120)
        val carol = post("Carol", now - 60)
        post("Early", now - 7200)                       // before the invitation was made: `since`
        post("Ahead", now + 1_000)                      // more than 15 minutes ahead
        val member = c.phones[1].hex
        c.relays.publish(c.urls, JoinRequest.make(c.phones[1].kp, "Member1", c.listId16, joinKey, now - 30, c.rnd))
        val inv = open().invitations.single()
        assertEquals(invId, inv.invitationId)
        assertEquals(listOf(bob, carol), inv.requests.map { it.joiner })
        assertEquals(listOf("Bob", "Carol"), inv.requests.map { it.name })
        assertEquals(listOf(120L, 60L), inv.requests.map { it.ageSeconds })
        assertFalse(member in inv.requests.map { it.joiner })
        assertFalse(inv.flood)
    }

    @Test
    fun noRequestComesLaterThan24HoursAfterTheInvitationAndOldOrClosedInvitationsAreSkipped() = runBlocking {
        setUp(62)
        val bob = post("Bob")
        now += 86_400 - 1_200                            // 10 minutes before the invitation ends
        post("Late", now + 700)                          // inside the 15 minutes ahead, after creation + 24 hours
        assertEquals(listOf(bob), open().invitations.single().requests.map { it.joiner })
        now += 601                                       // the invitation is older than 24 hours
        assertTrue(open().invitations.isEmpty())
        now -= 601
        val p = c.phones[0]
        Invitations(p.store, p.keys, p.sync, { now }, c.rnd).close(c.listId, invId, emptyList())
        assertTrue(open().invitations.isEmpty())
    }

    @Test
    fun morethanTenRequestsRaiseTheFloodNoticeAndHideIsLocalAndReversible() = runBlocking {
        setUp(63)
        val first = post("P0")
        repeat(10) { post("P${it + 1}") }
        val inv = open().invitations.single()
        assertTrue(inv.flood)
        assertEquals(11, inv.requests.size)
        val me = c.phones[0]
        requests().hide(c.listId, first)
        val hidden = open().invitations.single()
        assertEquals(listOf(first), hidden.hidden.map { it.joiner })
        assertEquals(10, hidden.requests.size)
        // local: another member's phone still shows the person
        c.phones[1].sync.round(c.listId, emptyList()) // learns the invitation
        assertEquals(11, open(c.phones[1]).invitations.single().requests.size)
        requests().unhide(c.listId, first)
        assertEquals(11, open().invitations.single().requests.size)
        assertTrue(me.store.local(c.listId)!!.hiddenRequests == "[]")
    }

    @Test
    fun anApprovedPersonLeavesTheListAndTheInvitationNamesWhoUsedIt() = runBlocking {
        setUp(64)
        val bob = post("Bob")
        post("Carol")
        val p = c.phones[0]
        val code = app.grocerylist.crypto.Derive.checkCode(c.listId16, Hex.decode(bob)!!)
        Approve(p.store, p.keys, p.sync, { now }, c.rnd).approve(c.listId, invId, bob, code, "Bob", emptyList())
        val inv = open().invitations.single()
        assertEquals(listOf("Bob"), inv.usedBy)
        assertEquals(listOf("Carol"), inv.requests.map { it.name })
    }

    @Test
    fun aListThatIsNotThereIsRefusedWithData() = runBlocking {
        setUp(65)
        assertEquals(Requests.Listed.Refused(SharingRefusal.NoList), requests().requests("AAAAAAAAAAAAAAAAAAAAAA", emptyList()))
    }
}
