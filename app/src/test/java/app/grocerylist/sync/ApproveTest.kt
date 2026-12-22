package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.messages.Fixture
import app.grocerylist.relay.Filter
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addAdd
import app.grocerylist.shared.closeInvitation
import org.junit.Assert.assertFalse
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.JoinRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Approve with the code, the one-person flag, a wrong code. */
@RunWith(RobolectricTestRunner::class)
class ApproveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private fun cluster(seed: Long): Cluster {
        val relays = FakeRelays(Random(seed)).apply { healthy() }
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), relays, seed) { now }
        c.setUp()
        return c
    }

    /** A joiner's request, posted to the fake relays as the joiner's phone would. */
    private suspend fun request(c: Cluster, joinKey: ByteArray, name: String, seed: Long): Triple<String, ByteArray, String> {
        val rnd = java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }
        val kp = Schnorr.generate(rnd)
        val ev = JoinRequest.make(kp, name, c.listId16, joinKey, now, rnd)
        c.relays.publish(c.urls, ev)
        val code = Derive.checkCode(c.listId16, kp.publicKey)
        return Triple(app.grocerylist.crypto.Hex.encode(kp.publicKey), kp.publicKey, code)
    }

    @Test
    fun approveWithTheCodeAddsThePersonAndAOneUseInvitationStaysClosedAfterwards() = runBlocking {
        val c = cluster(41)
        val creator = c.phones[0]
        val inv = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val id = (inv.make(c.listId, single = true, ownRelays = emptyList()) as Invitations.Made.Ok).id
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations[id]!!.secret)!!
        val approve = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd)

        val (bobHex, _, bobCode) = request(c, joinKey, "Bob", 42)
        val first = approve.approve(c.listId, id, bobHex, bobCode, "Bob", emptyList())
        assertTrue(first.toString(), first is Approve.Made.Ok)
        val state = creator.store.read(c.listId)!!
        assertTrue(state.adds.any { it.member == bobHex && it.name == "Bob" && it.invitation == id })
        assertTrue(state.invitations[id]!!.closed)
        assertEquals("{}", creator.store.local(c.listId)!!.pendingWelcomes)

        val (carolHex, _, carolCode) = request(c, joinKey, "Carol", 43)
        assertEquals(Approve.Made.Refused(SharingRefusal.AlreadyUsed("Bob")), approve.approve(c.listId, id, carolHex, carolCode, "Carol", emptyList()))
    }

    @Test
    fun aWrongCodeIsRefusedAndNothingIsWritten() = runBlocking {
        val c = cluster(44)
        val creator = c.phones[0]
        val inv = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val id = (inv.make(c.listId, single = false, ownRelays = emptyList()) as Invitations.Made.Ok).id
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations[id]!!.secret)!!
        val (daveHex, _, _) = request(c, joinKey, "Dave", 45)
        val before = creator.store.read(c.listId)!!.adds.size
        val made = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd).approve(c.listId, id, daveHex, "AAAA-AAAA-AAAA-AAAA", "Dave", emptyList())
        assertEquals(Approve.Made.Refused(SharingRefusal.CodeMismatch), made)
        assertEquals(before, creator.store.read(c.listId)!!.adds.size)
    }

    private fun approve(c: Cluster, p: Phone = c.phones[0]) = Approve(p.store, p.keys, p.sync, { now }, c.rnd)

    private suspend fun openInvitation(c: Cluster, p: Phone = c.phones[0], single: Boolean = false): Pair<String, ByteArray> {
        val id = (Invitations(p.store, p.keys, p.sync, { now }, c.rnd).make(c.listId, single, emptyList()) as Invitations.Made.Ok).id
        return id to Base64Text.decodeUrl(p.store.read(c.listId)!!.invitations[id]!!.secret)!!
    }

    @Test
    fun approvingASecondPersonWhileAWelcomeWaitsSendsThatPersonsWelcomeAndKeepsTheFirst() = runBlocking {
        val c = cluster(46)
        val creator = c.phones[0]
        val (id, joinKey) = openInvitation(c)
        val (bobHex, bobPub, bobCode) = request(c, joinKey, "Bob", 47)
        val (carolHex, carolPub, carolCode) = request(c, joinKey, "Carol", 48)
        c.urls.forEach { c.relays.relay(it).refuse = true }
        val first = approve(c).approve(c.listId, id, bobHex, bobCode, "Bob", emptyList()) as Approve.Made.Ok
        assertEquals(bobHex, first.joiner)
        assertEquals(setOf(bobHex), org.json.JSONObject(creator.store.local(c.listId)!!.pendingWelcomes).keys().asSequence().toSet())

        c.relays.healthy()
        val second = approve(c).approve(c.listId, id, carolHex, carolCode, "Carol", emptyList()) as Approve.Made.Ok
        assertEquals(carolHex, second.joiner)
        assertTrue(creator.store.read(c.listId)!!.adds.any { it.member == carolHex })

        creator.sync.round(c.listId, emptyList())
        for (pub in listOf(bobPub, carolPub)) {
            val found = c.relays.query(c.urls, Filter(dTags = listOf(Derive.dWelcome(joinKey, pub)))).values.flatMap { it.events }
            assertTrue("a Welcome for each person", found.isNotEmpty())
        }
        assertEquals("{}", creator.store.local(c.listId)!!.pendingWelcomes)
    }

    @Test
    fun theDecisionIsCheckedAgainInsideTheWritingTransaction() = runBlocking {
        suspend fun refusedWith(seed: Long, single: Boolean, change: suspend (Cluster, Phone, String) -> Unit): Pair<Approve.Made, Boolean> {
            val c = cluster(seed)
            val creator = c.phones[0]
            val (id, joinKey) = openInvitation(c, single = single)
            val (bobHex, _, bobCode) = request(c, joinKey, "Bob", seed + 1)
            c.relays.beforeQuery = { change(c, creator, id) }
            val made = approve(c).approve(c.listId, id, bobHex, bobCode, "Bob", emptyList())
            return made to creator.store.read(c.listId)!!.adds.any { it.member == bobHex }
        }
        // used by someone else while the request was read
        val (used, usedAdded) = refusedWith(50, true) { c, p, id ->
            p.store.update(c.listId) { s -> (addAdd(s, p.hex, AddRecord("a".repeat(64), "Zed", p.hex, "b".repeat(128), id)) as Outcome.Done).state }
        }
        assertEquals(Approve.Made.Refused(SharingRefusal.AlreadyUsed("Zed")), used)
        assertFalse(usedAdded)
        // closed meanwhile
        val (closed, closedAdded) = refusedWith(52, false) { c, p, id ->
            p.store.update(c.listId) { s -> (closeInvitation(s, p.hex, id) as Outcome.Done).state }
        }
        assertEquals(Approve.Made.Refused(SharingRefusal.InvitationClosed), closed)
        assertFalse(closedAdded)
        // five more people came in meanwhile: 8 members
        val (full, fullAdded) = refusedWith(54, false) { c, p, _ ->
            for (n in 3..7) {
                val member = Schnorr.generate(c.rnd).publicKey
                val sig = Hex.encode(Derive.addSignature(c.creator.secret, c.listId16, 0, member, Fixture.inv(n), "M$n", c.rnd))
                p.store.update(c.listId) { s -> (addAdd(s, p.hex, AddRecord(Hex.encode(member), "M$n", Hex.encode(c.creator.publicKey), sig, Fixture.inv(n))) as Outcome.Done).state }
            }
        }
        assertEquals(Approve.Made.Refused(SharingRefusal.ListFull), full)
        assertFalse(fullAdded)
        // the epoch changed meanwhile
        val (moved, movedAdded) = refusedWith(56, false) { c, p, _ -> p.store.changeLocal(c.listId) { it.copy(epoch = 1) } }
        assertEquals(Approve.Made.Refused(SharingRefusal.EpochChanged), moved)
        assertFalse(movedAdded)
    }

    @Test
    fun approveTakesTheRequestThatTheListShowsNotTheLastOneFound() = runBlocking {
        val c = cluster(51)
        val creator = c.phones[0]
        val id = (Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, single = false, ownRelays = emptyList()) as Invitations.Made.Ok).id
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations[id]!!.secret)!!
        // One person, two requests on two relays: the list shows the newer one, whatever the order of the answers
        val rnd = java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(52) }
        val kp = Schnorr.generate(rnd)
        val older = JoinRequest.make(kp, "Bob", c.listId16, joinKey, now + 10, rnd)
        val newer = JoinRequest.make(kp, "Bobby", c.listId16, joinKey, now + 60, rnd)
        c.relays.relay(c.urls[1]).publish(older, now + 120)
        c.relays.relay(c.urls[0]).publish(newer, now + 120)
        val bobHex = app.grocerylist.crypto.Hex.encode(kp.publicKey)
        val made = Approve(creator.store, creator.keys, creator.sync, { now + 120 }, c.rnd).approve(c.listId, id, bobHex, Derive.checkCode(c.listId16, kp.publicKey), "Bobby", emptyList())
        assertTrue(made.toString(), made is Approve.Made.Ok)
        assertTrue(creator.store.read(c.listId)!!.adds.any { it.member == bobHex && it.name == "Bobby" })
    }
}
