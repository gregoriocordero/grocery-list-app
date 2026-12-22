package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.shared.MAX_COUNTER
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addCategory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** A member writes the counter just below 2^53. What do the others still do? */
@RunWith(RobolectricTestRunner::class)
class AttackCounterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(301))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 301) { ATTACK_NOW }
        c.setUp()
    }

    private suspend fun poison(p: Phone, hi: Long) { p.store.update(c.listId) { it.copy(hi = hi) } }

    @Test
    fun belowTheLimitOneEditIsLeftThenTheListIsBlocked() = runBlocking {
        val p = c.phones[2]
        poison(p, MAX_COUNTER - 1)
        val s = p.store.read(c.listId)!!
        val first = addCategory(s, p.hex, "CAT00001", "Fruit")
        assertTrue("$first", first is Outcome.Done)
        val second = addCategory((first as Outcome.Done).state, p.hex, "CAT00002", "Bread")
        assertEquals(Outcome.Refused(Refusal.COUNTER_LIMIT), second)
    }

    /** Approve at the limit: the Welcome goes out; the approver's own state must hold the add record, or the approval must be refused. */
    @Test
    fun approveAtTheCounterLimitDoesNotSendAWelcomeWithoutRecordingTheAdd() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 302)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Bob", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        poison(creator, MAX_COUNTER)
        val r = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, c.rnd)
            .approve(c.listId, made.id, Hex.encode(kp.publicKey), Derive.checkCode(c.listId16, kp.publicKey), "Bob", emptyList())
        val recorded = creator.store.read(c.listId)!!.adds.any { it.member == Hex.encode(kp.publicKey) }
        assertTrue("approve said $r but the add record is recorded=$recorded", r is Approve.Made.Refused || recorded)
    }

    /** A removal "closes every open invitation". At the counter limit the edit is refused: the invitation must still be closed. */
    @Test
    fun removalAtTheCounterLimitStillClosesTheOpenInvitations() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        poison(creator, MAX_COUNTER)
        val r = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertTrue("$r", r is Remove.Made.Ok)
        assertTrue("invitation still open after the removal", creator.store.read(c.listId)!!.invitations.getValue(made.id).closed)
    }
}
