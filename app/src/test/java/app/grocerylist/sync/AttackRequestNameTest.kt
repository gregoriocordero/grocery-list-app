package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.LinkResult
import app.grocerylist.crypto.Derive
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

/** The request is changed between the moment the approver sees it and the moment of the approval. */
@RunWith(RobolectricTestRunner::class)
class AttackRequestNameTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(101))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 101) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun theApprovedNameIsTheNameTheApproverSaw() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        val joiner = c.freshPhone(tmp.root, relays, 102)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Bob", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        val joinerHex = Hex.encode(kp.publicKey)

        // The approver's Share page shows "Bob".
        val listed = Requests(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).requests(c.listId, emptyList())
        val shown = (listed as Requests.Listed.Ok).open.invitations.single().requests.single { it.joiner == joinerHex }
        assertEquals("Bob", shown.name)

        // The joiner, who holds the code, publishes a newer request under the same key with another name.
        val renamed = JoinRequest.make(kp, "Alice", c.listId16, link.joinKey, ATTACK_NOW + 1, c.rnd)
        c.urls.forEach { relays.relay(it).publish(renamed) }

        val r = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW })
            .approve(c.listId, made.id, joinerHex, Derive.checkCode(c.listId16, kp.publicKey), shown.name, emptyList())
        // The approver approved the name she saw: the newer request with another name is refused, nothing is written.
        assertEquals(Approve.Made.Refused(SharingRefusal.RequestChanged), r)
        assertTrue("no member was written for the joiner", creator.store.read(c.listId)!!.adds.none { it.member == joinerHex })
    }
}
