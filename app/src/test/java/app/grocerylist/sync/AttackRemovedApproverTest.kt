package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Welcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** A removed member (knows the first list key and the invitation secret) signs a Welcome for a stranger. */
@RunWith(RobolectricTestRunner::class)
class AttackRemovedApproverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(21))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 21) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aRemovedMemberCannotAdmitAStrangerThroughAnOldEpochWelcome() = runBlocking {
        val creator = c.creatorPhone
        val removed = c.phones[1]
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link

        // The joiner's request is on the relays before the removal, so the joiner is waiting when the invitation is closed.
        val joiner = c.freshPhone(tmp.root, relays, 77)
        val started = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        assertTrue("the joiner waits before the removal: $started", started is JoinState.Waiting)
        val removal = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, removed.hex, emptySet(), emptySet(), emptyList())
        assertTrue("removal must succeed: $removal", removal is Remove.Made.Ok)
        val pub = joiner.pendingKeyPair(c.listId).publicKey

        // The removed member still holds the first list key and the old roster (its own add is in epoch 0). It signs a Welcome for epoch 0.
        val roster0 = Roster.compute(c.listId16, 0, Hex.encode(c.creator.publicKey), null, null, c.adds)
        val welcome = Welcome.approve(
            removed.kp, pub, "Dana", link.joinKey, made.id, c.listId16, 0L, c.k0,
            c.creator.publicKey, c.nonce, roster0, null, c.hosts, ATTACK_NOW, c.rnd,
        ) as Welcome.Made.Ok
        c.urls.forEach { relays.relay(it).publish(welcome.event) }

        val state = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).check(c.listId, emptyList())
        assertFalse("a Welcome from a removed approver must not admit the joiner: got $state", state is JoinState.Joined)
    }
}
