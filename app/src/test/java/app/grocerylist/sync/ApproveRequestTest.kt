package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.messages.Limits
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

/** An approval of an invitation older than 24 hours is refused, and nothing is written. */
@RunWith(RobolectricTestRunner::class)
class ApproveRequestTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(161))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 161) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun anInvitationOlderThan24HoursIsNotApprovedAndNothingIsWritten() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 162)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        val pub = joiner.pendingKeyPair(c.listId).publicKey
        val before = creator.store.read(c.listId)!!.adds

        val late = ATTACK_NOW + Limits.INVITATION_SECONDS + 1
        val r = Approve(creator.store, creator.keys, creator.sync, { late })
            .approve(c.listId, made.id, Hex.encode(pub), Derive.checkCode(c.listId16, pub), "Dana", emptyList())
        assertEquals(Approve.Made.Refused(SharingRefusal.InvitationClosed), r)
        assertEquals(before, creator.store.read(c.listId)!!.adds)
        assertTrue(c.urls.all { relays.relay(it).query(
            app.grocerylist.relay.Filter(kinds = listOf(app.grocerylist.crypto.GROCERY_KIND), dTags = listOf(Derive.dWelcome(
                (joiner.keys.load() as app.grocerylist.messages.KeyFile.Load.Ok).data.joins.getValue(c.listId).joinKey, pub))),
            kotlin.random.Random(4)).events.isEmpty() })
    }
}
