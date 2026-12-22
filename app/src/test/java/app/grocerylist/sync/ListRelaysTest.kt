package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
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

/** Stop using a relay for one list on this phone. */
@RunWith(RobolectricTestRunner::class)
class ListRelaysTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(17))
    private lateinit var c: Cluster

    private fun round(p: Phone): Sync.Outcome = runBlocking { p.sync.round(c.listId, emptyList()) }

    private fun quiet() = repeat(2) { c.phones.forEach { round(it) } }

    private fun countOn(host: String): Int = relays.relay("wss://$host/").countBy(c.creatorPhone.hex)

    @Test
    fun `a stopped relay is neither read nor written by this phone, the last one cannot be stopped`() {
        c = Cluster(tmp.newFolder(), Cluster.ctx(), relays, 7) { now }
        c.setUp(); quiet()
        val lr = ListRelays(c.creatorPhone.store)
        val hosts = c.hosts
        runBlocking { c.creatorPhone.store.update(c.listId) { s -> (addCategory(s, c.creatorPhone.hex, "CAT00001", "One") as Outcome.Done).state } }
        quiet()
        val lines = runBlocking { lr.relays(c.listId)!! }
        assertEquals(hosts.sorted(), lines.map { it.host })
        assertTrue(lines.all { it.status == PublishStatus.ACCEPTED && !it.stopped })

        assertEquals(RelayChange.CHANGED, runBlocking { lr.stopUsing(c.listId, hosts[0]) })
        assertTrue(runBlocking { lr.relays(c.listId)!! }.first { it.host == hosts[0] }.stopped)
        val before = countOn(hosts[0])
        runBlocking { c.creatorPhone.store.update(c.listId) { s -> (addCategory(s, c.creatorPhone.hex, "CAT00002", "Two") as Outcome.Done).state } }
        round(c.creatorPhone); round(c.creatorPhone)
        assertEquals(before, countOn(hosts[0]))
        assertTrue(countOn(hosts[1]) > 0)

        assertEquals(RelayChange.CHANGED, runBlocking { lr.stopUsing(c.listId, hosts[1]) })
        assertEquals(RelayChange.LAST_ONE_LEFT, runBlocking { lr.stopUsing(c.listId, hosts[2]) })
        assertEquals(RelayChange.NOT_A_RELAY_OF_THIS_LIST, runBlocking { lr.stopUsing(c.listId, "other.example") })

        assertEquals(RelayChange.CHANGED, runBlocking { lr.useAgain(c.listId, hosts[0]) })
        assertTrue(runBlocking { lr.relays(c.listId)!! }.none { it.host == hosts[0] && it.stopped })
    }

    @Test
    fun `a stopped relay is left out of the round, the link and the requests`() {
        c = Cluster(tmp.newFolder(), Cluster.ctx(), relays, 8) { now }
        c.setUp(); quiet()
        val creator = c.creatorPhone
        val stopped = c.hosts[0]
        assertEquals(RelayChange.CHANGED, runBlocking { ListRelays(creator.store).stopUsing(c.listId, stopped) })
        // the link names two relays of the list, none of them stopped here
        val made = runBlocking { Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) } as Invitations.Made.Ok
        val hosts = (InviteLink.parse(made.link, now) as LinkResult.Ok).link.hosts
        assertFalse(hosts.contains(stopped))
        // the round and the requests ask only the other relays
        val asked = ArrayList<List<String>>()
        val recording = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> { asked += urls; return relays.publish(urls, event) }
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> { asked += urls; return relays.query(urls, filter) }
        }
        val sync = Sync(creator.store, creator.keys, recording, { now }, c.rnd)
        runBlocking { sync.round(c.listId, emptyList()) }
        runBlocking { Requests(creator.store, creator.keys, sync, { now }).requests(c.listId, emptyList()) }
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.none { "wss://$stopped/" in it })
    }
}
