package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Passes everything on and counts the publishes. */
class PublishCounter(private val inner: RelayPort) : RelayPort {
    var publishes = 0
    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> { publishes++; return inner.publish(urls, event) }
    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = inner.query(urls, filter)
}

/** [Join.look] shows a closed invitation when a link is opened, and sends and stores nothing. */
@RunWith(RobolectricTestRunner::class)
class JoinLookTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val c by lazy { Cluster(tmp.newFolder("c"), Cluster.ctx(), FakeRelays(Random(51)).apply { healthy() }, 51) { now }.also { it.setUp() } }
    private val counting by lazy { PublishCounter(c.relays) }
    private val dir by lazy { tmp.newFolder("j") }
    private val joiner: Phone by lazy { Phone(c.keyOf(c.secretOf(60)), c.secretOf(60), dir, Cluster.ctx(), counting, { now }, c.rnd) }

    private fun join(p: Phone = joiner) = Join(p.store, p.keys, p.sync, { now }, c.rnd)
    private fun invitations() = Invitations(c.phones[0].store, c.phones[0].keys, c.phones[0].sync, { now }, c.rnd)
    private suspend fun made() = invitations().make(c.listId, false, emptyList()) as Invitations.Made.Ok
    private fun files() = dir.walkTopDown().filter { it.isFile }.associate { it.path to it.readBytes().toList() }

    @Test
    fun aClosedInvitationIsNoLongerValidAtOnceAndNothingIsSentOrStored() = runBlocking {
        val m = made()
        assertTrue(invitations().close(c.listId, m.id, emptyList()) is Invitations.Closed.Ok)
        val bytes = files()
        assertEquals(JoinState.NoLongerValid, join().look(m.link, emptyList()))
        assertEquals("no event published", 0, counting.publishes)
        assertEquals("key file bytes unchanged", bytes, files())
        assertTrue((joiner.keys.load() as? KeyFile.Load.Ok)?.data?.joins.orEmpty().isEmpty())
    }

    @Test
    fun anOpenInvitationAndAnUnreachableRelayKnowNothingAgainstIt() = runBlocking {
        val m = made()
        val bytes = files()
        assertNull(join().look(m.link, emptyList()))
        assertEquals("no event published", 0, counting.publishes)
        assertEquals("key file bytes unchanged", bytes, files())
        assertTrue(invitations().close(c.listId, m.id, emptyList()) is Invitations.Closed.Ok)
        c.relays.relays.values.forEach { it.silent = true }
        assertNull(join().look(m.link, emptyList()))
    }

    @Test
    fun aMemberIsToldAndTextWithoutAValidLinkGivesNothing() = runBlocking {
        val m = made()
        assertEquals(JoinState.AlreadyMember, join(c.phones[1]).look(m.link, emptyList()))
        assertNull(join().look(m.link.dropLast(5), emptyList()))
    }

    @Test
    fun aListThatIsMovingIsToldBeforeAnyRelayIsAsked() = runBlocking {
        val m = made()
        val entry = app.grocerylist.messages.Move.Entry(c.listId16, app.grocerylist.crypto.SecretKey.fromBytes(c.secretOf(5))!!, ByteArray(32), 0, ByteArray(32), ByteArray(16))
        joiner.keys.update { d -> d.copy(move = app.grocerylist.messages.MoveSlot.Ack(ByteArray(8), lists = mapOf(c.listId to app.grocerylist.messages.Received(entry, false)))) }
        assertEquals(JoinState.ListMoving, join().look(m.link, emptyList()))
        assertEquals(0, counting.publishes)
    }
}
