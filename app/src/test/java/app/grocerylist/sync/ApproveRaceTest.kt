package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.Welcome
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Two approvals at the same moment, and an approval stopped after each write. */
@RunWith(RobolectricTestRunner::class)
class ApproveRaceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private class Person(val kp: KeyPair, val name: String, val hex: String, val code: String)

    private fun cluster(seed: Long): Cluster {
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        return c
    }

    private suspend fun person(c: Cluster, joinKey: ByteArray, name: String, seed: Long): Person {
        val kp = Schnorr.generate(java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) })
        c.relays.publish(c.urls, JoinRequest.make(kp, name, c.listId16, joinKey, now, c.rnd))
        return Person(kp, name, Hex.encode(kp.publicKey), Derive.checkCode(c.listId16, kp.publicKey))
    }

    private fun approve(c: Cluster, p: Phone, written: (String) -> Unit = {}) = Approve(p.store, p.keys, p.sync, { now }, c.rnd, written)

    private suspend fun welcomeOpens(c: Cluster, joinKey: ByteArray, who: Person): Boolean =
        c.relays.query(c.urls, Filter(dTags = listOf(Derive.dWelcome(joinKey, who.kp.publicKey)))).values.flatMap { it.events }
            .any { Welcome.open(it, joinKey, c.listId16, who.kp) is Welcome.Opened.Ok }

    @Test
    fun twoMembersApproveTwoPeopleWithOneSingleUseInvitationAtTheSameMomentAndBothStay() = runBlocking {
        val c = cluster(71)
        val (alice, member) = c.phones[0] to c.phones[1]
        val id = (Invitations(alice.store, alice.keys, alice.sync, { now }, c.rnd).make(c.listId, true, emptyList()) as Invitations.Made.Ok).id
        member.sync.round(c.listId, emptyList())
        val joinKey = Base64Text.decodeUrl(alice.store.read(c.listId)!!.invitations[id]!!.secret)!!
        val bob = person(c, joinKey, "Bob", 72)
        val carol = person(c, joinKey, "Carol", 73)

        // The member's whole approval of Carol runs while Alice's phone waits for the relay, after Alice's checks.
        c.relays.beforeQuery = { assertTrue(approve(c, member).approve(c.listId, id, carol.hex, carol.code, "Carol", emptyList()) is Approve.Made.Ok) }
        assertTrue(approve(c, alice).approve(c.listId, id, bob.hex, bob.code, "Bob", emptyList()) is Approve.Made.Ok)

        repeat(2) { c.phones.forEach { it.sync.round(c.listId, emptyList()) } }
        for (p in c.phones) {
            val state = p.store.read(c.listId)!!
            assertEquals(setOf(bob.hex, carol.hex), state.adds.map { it.member }.toSet() - c.phones.map { it.hex }.toSet())
            assertTrue(state.invitations[id]!!.closed)
        }
        assertTrue(welcomeOpens(c, joinKey, bob))
        assertTrue(welcomeOpens(c, joinKey, carol))
        // a third person is refused now that both phones know
        val dave = person(c, joinKey, "Dave", 74)
        val refused = approve(c, alice).approve(c.listId, id, dave.hex, dave.code, "Dave", emptyList())
        assertTrue(refused.toString(), refused is Approve.Made.Refused && refused.reason is SharingRefusal.AlreadyUsed)
    }

    @Test
    fun anApprovalStoppedAfterEachWriteIsFinishedWithoutADoubleEffect() = runBlocking {
        for ((n, stop) in listOf("database", "sealed", "published", "welcome").withIndex()) {
            val c = cluster(80L + n)
            val alice = c.phones[0]
            val id = (Invitations(alice.store, alice.keys, alice.sync, { now }, c.rnd).make(c.listId, true, emptyList()) as Invitations.Made.Ok).id
            val joinKey = Base64Text.decodeUrl(alice.store.read(c.listId)!!.invitations[id]!!.secret)!!
            val bob = person(c, joinKey, "Bob", 90L + n)

            alice.hook = { if (it == stop) throw Crash(it) }
            val stopped = runCatching { approve(c, alice) { if (it == stop) throw Crash(it) }.approve(c.listId, id, bob.hex, bob.code, "Bob", emptyList()) }
            assertTrue("stop at $stop: ${stopped.getOrNull()}", stopped.exceptionOrNull() is Crash)
            alice.hook = {}

            // started again: the same approval, or only the next round; both finish it
            val again = approve(c, alice).approve(c.listId, id, bob.hex, bob.code, "Bob", emptyList())
            assertTrue("after $stop: $again", again is Approve.Made.Ok || (again as Approve.Made.Refused).reason == SharingRefusal.AlreadyMember || again.reason is SharingRefusal.AlreadyUsed)
            alice.sync.round(c.listId, emptyList())

            val state = alice.store.read(c.listId)!!
            assertEquals("stop at $stop", 1, state.adds.count { it.member == bob.hex })
            assertEquals("{}", alice.store.local(c.listId)!!.pendingWelcomes)
            assertTrue("stop at $stop: the Welcome is out", welcomeOpens(c, joinKey, bob))
        }
    }
}
