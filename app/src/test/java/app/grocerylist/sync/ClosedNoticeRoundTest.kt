package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The creator's rounds publish the closed notices. */
@RunWith(RobolectricTestRunner::class)
class ClosedNoticeRoundTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L

    private fun cluster(seed: Long): Cluster {
        val relays = FakeRelays(Random(seed)).apply { healthy() }
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), relays, seed) { now }
        c.setUp()
        return c
    }

    private fun invitations(p: Phone, c: Cluster) = Invitations(p.store, p.keys, p.sync, { now }, c.rnd)

    /** The notices on the relays for one invitation of the list (looked up by its d tag, as a joiner does). */
    private suspend fun noticesFor(c: Cluster, id: String): List<NostrEvent> {
        val joinKey = Base64Text.decodeUrl(c.phones[0].store.read(c.listId)!!.invitations[id]!!.secret)!!
        val filter = Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(joinKey)))
        return c.relays.query(c.urls, filter).values.flatMap { it.events }.distinctBy { it.id }
    }

    @Test
    fun theCreatorsRoundPublishesANoticeForAClosedInvitationAndRecordsIt() = runBlocking {
        val c = cluster(31)
        val creator = c.phones[0]
        val id = (invitations(creator, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        assertTrue(invitations(creator, c).close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        val found = noticesFor(c, id)
        assertEquals(1, found.size)
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations[id]!!.secret)!!
        assertEquals(ClosedNotice.Opened.Ok, ClosedNotice.open(found[0], c.listId16, joinKey))
        assertTrue(creator.store.local(c.listId)!!.noticesTaken.contains(id))
    }

    @Test
    fun aMembersRoundPublishesNoNotice() = runBlocking {
        val c = cluster(32)
        val id = (invitations(c.phones[0], c).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        assertTrue(invitations(c.phones[0], c).close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        val member = c.phones[1]
        member.sync.round(c.listId, emptyList())
        assertEquals(1, noticesFor(c, id).size)
        assertEquals("{}", member.store.local(c.listId)!!.noticesTaken)
    }

    @Test
    fun aNoticeThatNoRelayTookIsSentInALaterRound() = runBlocking {
        val c = cluster(33)
        val creator = c.phones[0]
        val id = (invitations(creator, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        c.urls.forEach { c.relays.relay(it).silent = true }
        invitations(creator, c).close(c.listId, id, emptyList())
        assertTrue(noticesFor(c, id).isEmpty())
        assertFalse(creator.store.local(c.listId)!!.noticesTaken.contains(id))
        c.urls.forEach { c.relays.relay(it).silent = false }
        creator.sync.round(c.listId, emptyList())
        assertEquals(1, noticesFor(c, id).size)
        assertTrue(creator.store.local(c.listId)!!.noticesTaken.contains(id))
    }

    @Test
    fun noNoticeIsMadeForAnInvitationOlderThan24Hours() = runBlocking {
        val c = cluster(34)
        val creator = c.phones[0]
        val id = (invitations(creator, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        now += 86_401
        assertTrue(invitations(creator, c).close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        assertTrue(noticesFor(c, id).isEmpty())
    }
}
