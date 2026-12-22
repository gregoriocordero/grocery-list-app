package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.messages.Limits
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The closed notice goes to every usable relay of the list until each has it, and is forgotten after 24 hours. */
@RunWith(RobolectricTestRunner::class)
class ClosedNoticeRelaysTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(141))
    private lateinit var c: Cluster
    private var now = ATTACK_NOW

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 141) { now }
        c.setUp()
    }

    private fun noticeOn(url: String, joinKey: ByteArray): Boolean =
        relays.relay(url).query(Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(joinKey))), Random(7)).events.isNotEmpty()

    @Test
    fun aRelayThatMissedTheNoticeGetsItInTheNextRoundAndTheEntryIsForgottenAfter24Hours() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { now }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joinKey = app.grocerylist.crypto.Base64Text.decodeUrl(made.link.substringAfter("#v1.").split('.')[1])!!
        relays.relay("wss://relay-b.example/").silent = true
        Invitations(creator.store, creator.keys, creator.sync, { now }).close(c.listId, made.id, emptyList())
        relays.relay("wss://relay-b.example/").silent = false

        val taken = JSONObject(creator.store.local(c.listId)!!.noticesTaken)
        assertEquals(listOf("relay-a.example", "relay-c.example"), taken.getJSONArray(made.id).let { a -> (0 until a.length()).map { a.getString(it) }.sorted() })
        assertTrue(!noticeOn("wss://relay-b.example/", joinKey))

        creator.sync.round(c.listId, emptyList())
        assertTrue("the next round reaches relay-b", noticeOn("wss://relay-b.example/", joinKey))
        val all = JSONObject(creator.store.local(c.listId)!!.noticesTaken).getJSONArray(made.id)
        assertEquals(3, all.length())

        now += Limits.INVITATION_SECONDS + 1
        creator.sync.round(c.listId, emptyList())
        assertEquals("{}", creator.store.local(c.listId)!!.noticesTaken)
    }
}
