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
import java.io.File
import kotlin.random.Random

/**
 * A closed invitation whose notice no relay took does not hold a move. The new phone holds the creator key and
 * sends the notice in its first round; the joiner then learns that the invitation is no longer valid.
 */
@RunWith(RobolectricTestRunner::class)
class MoveClosedNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(131))
    private lateinit var c: Cluster
    private val hosts = listOf("relay-a.example", "relay-b.example")

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 131) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aNoticeNoRelayTookIsSentByTheNewPhoneAfterTheMove() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val link = (InviteLink.parse(made.link, ATTACK_NOW) as LinkResult.Ok).link
        // The state that closes the invitation reaches the relays; every notice after it is refused.
        creator.hook = { if (it == "published") relays.relays.values.forEach { r -> r.refuse = true } }
        Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).close(c.listId, made.id, emptyList())
        creator.hook = {}

        // The move: the old phone's last round sends no notice (refused); the relays take the move events again at "code".
        val bytes = c.secretOf(72)
        val n = Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { ATTACK_NOW }, c.rnd)
        val qr = (MoveIn(n.store, n.keys, n.sync, c.rnd).receive(hosts) as MoveIn.Receive.Ready).qr
        val moveOut = MoveOut(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, c.rnd) {
            if (it == "code") relays.relays.values.forEach { r -> r.refuse = false }
            creator.hook(it)
        }
        val started = moveOut.start(qr, emptyList())
        assertTrue("the move starts while no relay took the notice: $started", started is MoveOut.Started.Shown)
        val noticeNow = c.urls.flatMap { u ->
            relays.relay(u).query(Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(link.joinKey))), Random(3)).events
        }
        assertTrue("no relay has the notice before the new phone's round", noticeNow.isEmpty())

        // The new phone confirms the code and runs its first round: it sends the notice itself.
        val code = (started as MoveOut.Started.Shown).code
        assertTrue(MoveIn(n.store, n.keys, n.sync, c.rnd).confirm(code, hosts, emptyList()) is MoveIn.Confirmed.Moved)
        n.sync.round(c.listId, emptyList())

        val joiner = c.freshPhone(tmp.root, relays, 133)
        val state = Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        assertEquals(JoinState.NoLongerValid, state)
    }
}
