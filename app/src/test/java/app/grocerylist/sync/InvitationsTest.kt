package app.grocerylist.sync

import app.grocerylist.crypto.Nostr
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Make (with or without the one-person flag), close, the 24-hour link. */
@RunWith(RobolectricTestRunner::class)
class InvitationsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private fun cluster(seed: Long): Cluster {
        val relays = FakeRelays(Random(seed)).apply { healthy() }
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), relays, seed) { now }
        c.setUp()
        return c
    }

    private fun creator(c: Cluster) = c.phones[0]

    private fun invitations(p: Phone, c: Cluster) = Invitations(p.store, p.keys, p.sync, { now }, c.rnd)

    @Test
    fun makeWithFlagStoresTheInvitationAndTheLink() = runBlocking {
        val c = cluster(21)
        val creator = c.phones[0]
        val made = invitations(creator, c).make(c.listId, single = true, ownRelays = emptyList()) as Invitations.Made.Ok
        val inv = creator.store.read(c.listId)!!.invitations[made.id]!!
        assertEquals(false, inv.closed)
        assertEquals(true, inv.single)
        assertEquals(22, inv.secret.length)
        assertEquals(now, inv.created)
        assertTrue(made.link.contains(c.listId))
        assertTrue(made.round is Sync.Outcome.Done && (made.round as Sync.Outcome.Done).accepted > 0)
    }

    @Test
    fun anyMemberMakesButOnlyTheCreatorClosesAnInvitation() = runBlocking {
        val c = cluster(22)
        val member = c.phones[1]
        val made = invitations(member, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        assertEquals(false, member.store.read(c.listId)!!.invitations[made.id]!!.closed)
        member.sync.round(c.listId, emptyList())
        creator(c).sync.round(c.listId, emptyList())
        // Closing is the creator's right only: a member may make, not close
        assertEquals(SharingRefusal.NotCreator, (invitations(member, c).close(c.listId, made.id, emptyList()) as Invitations.Closed.Refused).reason)
        assertEquals(false, member.store.read(c.listId)!!.invitations[made.id]!!.closed)
        assertTrue(invitations(creator(c), c).close(c.listId, made.id, emptyList()) is Invitations.Closed.Ok)
        assertEquals(true, creator(c).store.read(c.listId)!!.invitations[made.id]!!.closed)
        assertEquals(SharingRefusal.NoList, (invitations(member, c).make("AAAAAAAAAAAAAAAAAAAAAA", false, emptyList()) as Invitations.Made.Refused).reason)
        assertEquals(SharingRefusal.NoSuchInvitation, (invitations(creator(c), c).close(c.listId, "AAAAAAAA", emptyList()) as Invitations.Closed.Refused).reason)
    }

    @Test
    fun aCloseLeavesTheBundleAloneAndTheNoticeIsRecorded() = runBlocking {
        val c = cluster(25)
        val creator = c.phones[0]
        c.rotate(1)
        c.phones.forEach { it.sync.round(c.listId, emptyList()) } // creator sends the bundle, the others switch
        assertEquals(1L, c.phones[1].store.local(c.listId)!!.epoch)
        val first = Nostr.fromJson(creator.store.local(c.listId)!!.bundle!!)!!
        val member = c.phones[1]
        val id = (invitations(member, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        member.sync.round(c.listId, emptyList())
        creator.sync.round(c.listId, emptyList())
        assertTrue(invitations(creator, c).close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        // Closed invitations travel in the closed notice, not in the bundle: no new bundle, same id
        assertEquals(first.id, Nostr.fromJson(creator.store.local(c.listId)!!.bundle!!)!!.id)
        assertTrue(creator.store.local(c.listId)!!.noticesTaken.contains(id))
        assertEquals(1L, creator.store.local(c.listId)!!.epoch)
    }

    @Test
    fun theLinkNamesTheFirstTwoRelaysThatAcceptedTheLastUpload() = runBlocking {
        val c = cluster(26)
        val creator = c.phones[0]
        fun hostsOf(link: String) = (InviteLink.parse(link, now) as LinkResult.Ok).link.hosts
        val all = invitations(creator, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        assertEquals(listOf("relay-a.example", "relay-b.example"), hostsOf(all.link))
        c.relays.relay(c.urls[0]).silent = true
        val second = invitations(creator, c).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        assertEquals(listOf("relay-b.example", "relay-c.example"), hostsOf(second.link))
    }

    @Test
    fun closeAtEpochZeroSetsTheFlagAndUploads() = runBlocking {
        val c = cluster(23)
        val creator = c.phones[0]
        val inv = invitations(creator, c)
        val id = (inv.make(c.listId, single = false, ownRelays = emptyList()) as Invitations.Made.Ok).id
        val closed = inv.close(c.listId, id, emptyList()) as Invitations.Closed.Ok
        assertTrue(closed.round is Sync.Outcome.Done && (closed.round as Sync.Outcome.Done).accepted > 0)
        assertTrue(creator.store.read(c.listId)!!.invitations[id]!!.closed)
    }

    @Test
    fun closeFromEpochOneLeavesTheBundleAloneAndTheNoticeIsRecorded() = runBlocking {
        val c = cluster(24)
        val creator = c.phones[0]
        c.rotate(1)
        creator.sync.round(c.listId, emptyList()) // publishes the epoch-1 bundle and switches to epoch 1
        assertEquals(1L, creator.store.local(c.listId)!!.epoch)
        val inv = invitations(creator, c)
        val id = (inv.make(c.listId, single = true, ownRelays = emptyList()) as Invitations.Made.Ok).id
        val before = creator.store.local(c.listId)!!.bundle!!
        assertTrue(inv.close(c.listId, id, emptyList()) is Invitations.Closed.Ok)
        assertEquals(before, creator.store.local(c.listId)!!.bundle!!)
        assertTrue(creator.store.local(c.listId)!!.noticesTaken.contains(id))
        assertEquals(1L, creator.store.local(c.listId)!!.epoch)
    }
}
