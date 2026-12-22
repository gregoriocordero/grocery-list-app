package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** A list deleted while an action runs; a real error reported as a deletion. */
@RunWith(RobolectricTestRunner::class)
class AttackDeletedListTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(41))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 41) { ATTACK_NOW }
        c.setUp()
    }

    /** Approve: the list is deleted while the approver waits for the relays (its request read). */
    @Test
    fun approveWhileTheListIsDeletedRefusesInsteadOfThrowing() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 79)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        val code = Derive.checkCode(c.listId16, kp.publicKey)

        relays.beforeQuery = { creator.store.deleteList(c.listId) }
        val r = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW })
            .approve(c.listId, made.id, Hex.encode(kp.publicKey), code, "Dana", emptyList())
        assertTrue("a deleted list must give a refusal, got $r", r is Approve.Made.Refused)
    }

    /** Remove: the list is deleted between the key write and the database transaction of the removal. */
    @Test
    fun removeWhileTheListIsDeletedRefusesInsteadOfThrowing() = runBlocking {
        val creator = c.creatorPhone
        val remove = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, written = { step ->
            if (step == "keys") runBlocking { creator.store.deleteList(c.listId) }
        })
        val r = remove.remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertTrue("a deleted list must give a refusal, got $r", r is Remove.Made.Refused)
    }

    /** Sync.round turns every NoSuchElementException into "list deleted here", also one from a bug in the relay reply. */
    @Test
    fun aBugInTheRelayLayerIsNotReportedAsADeletedList() = runBlocking {
        val m = c.phones[1]
        relays.beforeQuery = { throw NoSuchElementException("bad page in a relay reply") }
        // Only ListGone means a deleted list: any other error reaches the caller unchanged.
        val thrown = runCatching { m.sync.round(c.listId, emptyList()) }.exceptionOrNull()
        assertTrue("the bug must reach the caller, not become a deletion: $thrown", thrown is NoSuchElementException)
        assertNotNull("the list still exists", m.store.read(c.listId))
    }
}
