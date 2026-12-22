package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.relay.Filter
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

/** The closed notice is taken by one relay; the joiner reads only the two relays of the link. */
@RunWith(RobolectricTestRunner::class)
class AttackNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(31))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 31) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aJoinerWhoReadsOnlyTheLinkHostsSeesNoticeWhenOnlyAnotherRelayTookIt() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        assertEquals(listOf("relay-a.example", "relay-b.example"), link.hosts)

        // relay-a and relay-b are unreachable while the creator closes the invitation: only relay-c takes state and notice.
        relays.relay("wss://relay-a.example/").silent = true
        relays.relay("wss://relay-b.example/").silent = true
        Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).close(c.listId, made.id, emptyList())
        relays.relays.values.forEach { it.silent = false }
        // The creator's next round sends the notice to the relays that have not taken it yet.
        creator.sync.round(c.listId, emptyList())

        val onC = relays.relay("wss://relay-c.example/")
            .query(Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(link.joinKey))), Random(5)).events
        assertTrue("the notice is on relay-c", onC.isNotEmpty())

        val joiner = c.freshPhone(tmp.root, relays, 78)
        val state = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        assertEquals("the joiner must learn that the invitation is closed", JoinState.NoLongerValid, state)
    }
}
