package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Welcome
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

/** An old Welcome of a removed member and the valid Welcome of the newer epoch are both on the relays. */
@RunWith(RobolectricTestRunner::class)
class JoinBundleEpochTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(111))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 111) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun theValidNewerWelcomeGivesTheJoinEvenWhenAnOldOneIsOnTheRelays() = runBlocking {
        val creator = c.creatorPhone
        val removed = c.phones[1]
        // The creator removes a member first: epoch 1, and every invitation open then is closed. A new invitation follows.
        val removal = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).remove(c.listId, removed.hex, emptySet(), emptySet(), emptyList())
        assertTrue("removal must succeed: $removal", removal is Remove.Made.Ok)
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val joiner = c.freshPhone(tmp.root, relays, 112)
        val join = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW })
        assertTrue(join.start(made.link, "Dana", emptyList()) is JoinState.Waiting)
        val pub = joiner.pendingKeyPair(c.listId).publicKey
        val code = Derive.checkCode(c.listId16, pub)

        // The removed member's old Welcome (epoch 0, the key it still holds) for the same joiner, on the same relays.
        val roster0 = Roster.compute(c.listId16, 0, Hex.encode(c.creator.publicKey), null, null, c.adds)
        val old = Welcome.approve(
            removed.kp, pub, "Dana", link.joinKey, made.id, c.listId16, 0L, c.k0,
            c.creator.publicKey, c.nonce, roster0, null, c.hosts, ATTACK_NOW, c.rnd,
        ) as Welcome.Made.Ok
        c.urls.forEach { relays.relay(it).publish(old.event) }

        // The creator's approval: a valid Welcome of epoch 1 with the bundle.
        val approved = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW })
            .approve(c.listId, made.id, Hex.encode(pub), code, "Dana", emptyList())
        assertTrue("approval must succeed: $approved", approved is Approve.Made.Ok)

        assertEquals(JoinState.Joined(c.listId), join.check(c.listId, emptyList()))
        assertEquals(1L, joiner.store.local(c.listId)!!.epoch)
    }
}
