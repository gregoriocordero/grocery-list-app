package app.grocerylist.sync

import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.SecureRandom
import kotlin.random.Random

/** Share starts sharing a list that already exists; no new list, no new key. */
@RunWith(RobolectricTestRunner::class)
class ShareTest {
    @get:Rule val tmp = TemporaryFolder()
    private val clock = { 1_800_000_000L }
    private val hosts = listOf("relay-a.example", "relay-b.example")

    private fun phone(relays: FakeRelays, seed: Long, written: (String) -> Unit = {}): Triple<Phone, Share, SecureRandom> {
        val rnd = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }
        val kp = Schnorr.generate(rnd)
        val p = Phone(kp, kp.secret.bytes(), tmp.newFolder("p$seed"), Cluster.ctx(), relays, clock, rnd)
        return Triple(p, Share(p.store, p.keys, p.sync, written), rnd)
    }

    @Test
    fun shareUsesTheListThatExistsAndMakesNoNewListOrKey() = runBlocking {
        val relays = FakeRelays(Random(3)).apply { healthy() }
        val (p, share, rnd) = phone(relays, 3)
        val listId = p.createLocalList("Weekly", rnd)
        val keysBefore = (p.keys.load() as KeyFile.Load.Ok).data.lists.getValue(listId)

        val ok = share.share(listId, "Ana", hosts, emptyList()) as Share.Made.Ok

        assertEquals(listId, ok.listId)
        val round = ok.round as Sync.Outcome.Done
        assertTrue(round.accepted > 0)
        val state = p.store.read(listId)!!
        assertEquals("Weekly", state.name.value)
        assertEquals("Ana", state.creatorName.value)
        assertEquals(hosts.toSet(), state.relays)
        assertEquals(1, p.store.observeOverview().first().size)
        val lists = (p.keys.load() as KeyFile.Load.Ok).data.lists
        assertEquals(setOf(listId), lists.keys)
        assertArrayEquals(keysBefore.member, lists.getValue(listId).member)
        assertArrayEquals(keysBefore.keys.getValue(0L), lists.getValue(listId).keys.getValue(0L))
    }

    @Test
    fun aSecondShareChangesNothingAndOnlyStartsARound() = runBlocking {
        val relays = FakeRelays(Random(4)).apply { healthy() }
        val (p, share, rnd) = phone(relays, 4)
        val listId = p.createLocalList("Weekly", rnd)
        share.share(listId, "Ana", hosts, emptyList())
        val before = p.store.read(listId)!!

        val again = share.share(listId, "Zoe", listOf("relay-c.example"), emptyList()) as Share.Made.Ok

        assertEquals(before, p.store.read(listId))
        assertTrue(again.round is Sync.Outcome.Done)
    }

    @Test
    fun blankCreatorNameStaysEmptyAndBadInputIsRefusedWithData() = runBlocking {
        val relays = FakeRelays(Random(5)).apply { healthy() }
        val (p, share, rnd) = phone(relays, 5)
        val listId = p.createLocalList("Weekly", rnd)
        assertEquals(Share.Made.Refused(SharingRefusal.BadCreatorName), share.share(listId, "x".repeat(41), hosts, emptyList()))
        assertEquals(Share.Made.Refused(SharingRefusal.BadRelays), share.share(listId, null, emptyList(), emptyList()))
        assertEquals(Share.Made.Refused(SharingRefusal.NoList), share.share("AAAAAAAAAAAAAAAAAAAAAA", null, hosts, emptyList()))
        assertTrue(p.store.read(listId)!!.relays.isEmpty())
        share.share(listId, "  ", hosts, emptyList())
        assertEquals(null, p.store.read(listId)!!.creatorName.value)
    }

    @Test
    fun aStopAfterTheDatabaseIsFinishedByTheNextRound() = runBlocking {
        val relays = FakeRelays(Random(6)).apply { healthy() }
        val (p, share, rnd) = phone(relays, 6, written = { if (it == "database") throw Crash(it) })
        val listId = p.createLocalList("Weekly", rnd)
        runCatching { share.share(listId, null, hosts, emptyList()) }
        assertEquals(hosts.toSet(), p.store.read(listId)!!.relays)
        val round = p.sync.round(listId, emptyList())
        assertTrue(round.toString(), round is Sync.Outcome.Done && round.accepted > 0)
    }
}
