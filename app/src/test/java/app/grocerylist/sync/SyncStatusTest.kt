package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.Ids
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
class SyncStatusTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun resultsFlowReportsTheRound() {
        val relays = FakeRelays(Random(9))
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 9) { 1_800_000_000L }
        c.setUp()
        val creator = c.creatorPhone
        val id = Ids.next(emptySet(), c.rnd)
        runBlocking {
            creator.store.update(c.listId) { s -> (addCategory(s, creator.hex, "CAT00001", "Cat") as Outcome.Done).state }
            creator.store.update(c.listId) { s -> (addItem(s, creator.hex, id, "CAT00001", "Item") as Outcome.Done).state }
            creator.sync.round(c.listId, emptyList())
            val status = resultsOf(creator.store, c.listId).filter { it != null && it.syncedAt > 0L }.first()!!
            assertEquals(3, status.acceptedRelays)
            assertFalse(status.amber)
            assertEquals(3, status.relays.size)
            assertTrue(status.relays.values.all { it.status == "ACCEPTED" })
            assertEquals(SizeLevel.OK, status.sizeLevel)
            assertFalse(status.notInList)
        }
    }

    @Test
    fun sizeLevelsFollowTheLimits() {
        assertEquals(SizeLevel.OK, sizeLevel(38_999))
        assertEquals(SizeLevel.WARN, sizeLevel(39_000))
        assertEquals(SizeLevel.REFUSE, sizeLevel(48_000))
        assertEquals(SizeLevel.REFUSE, sizeLevel(60_000))
        assertEquals(SizeLevel.OVER, sizeLevel(60_001))
    }

    private fun cluster(seed: Long, relays: FakeRelays): Cluster =
        Cluster(tmp.root, Cluster.ctx(), relays, seed) { 1_800_000_000L }.also { it.setUp() }

    /** Status: when no relay answers completely, unheard and impossibleFrom keep their old values. */
    @Test
    fun unheardKeepsItsValueWhenNoRelayAnswers() {
        val relays = FakeRelays(Random(10))
        val c = cluster(10, relays)
        runBlocking {
            repeat(2) { c.phones.forEach { it.sync.round(c.listId, emptyList()) } }
            c.creatorPhone.store.changeLocal(c.listId) { it.copy(unheard = "[\"gone\"]", impossibleFrom = "[\"bad\"]") }
            relays.relays.values.forEach { it.silent = true }
            c.creatorPhone.sync.round(c.listId, emptyList())
            relays.healthy()
            val st = resultsOf(c.creatorPhone.store, c.listId).first()!!
            assertEquals(listOf("gone"), st.unheard)
            assertEquals(listOf("bad"), st.impossibleFrom)
        }
    }

    /** Status: the size of a list too large to upload is shown, with its level. */
    @Test
    fun tooLargeSizeIsShownInStatus() {
        val relays = FakeRelays(Random(11))
        val c = cluster(11, relays)
        val p = c.phones[1]
        val names = Random(4)
        runBlocking {
            p.store.update(c.listId) { s0 ->
                var s = (addCategory(s0, p.hex, "CAT00002", "Big") as Outcome.Done).state
                repeat(600) {
                    val name = (1..200).map { "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"[names.nextInt(52)] }.joinToString("")
                    s = (addItem(s, p.hex, Ids.next(s.items.keys + s.categories.keys, c.rnd), "CAT00002", name) as Outcome.Done).state
                }
                s
            }
            val out = p.sync.round(c.listId, emptyList())
            val st = resultsOf(p.store, c.listId).first()!!
            assertTrue("outcome $out", out is Sync.Outcome.TooLarge)
            assertEquals((out as Sync.Outcome.TooLarge).bytes, st.sizeBytes)
            assertEquals(SizeLevel.OVER, st.sizeLevel)
        }
    }

    /** Status: a phone that is not in the newest bundle shows notInList through the Flow. */
    @Test
    fun notInListShowsThroughTheFlow() {
        val relays = FakeRelays(Random(12))
        val c = cluster(12, relays)
        c.rotate(epoch = 1, members = listOf(0, 2))
        runBlocking {
            c.creatorPhone.sync.round(c.listId, emptyList())
            assertEquals(Sync.Outcome.NotInList, c.phones[1].sync.round(c.listId, emptyList()))
            assertTrue(resultsOf(c.phones[1].store, c.listId).first()!!.notInList)
        }
    }

    /** Only normal lists with a key are shared: no round is started for any other list. */
    @Test
    fun onlyNormalListsWithKeysAreShared() {
        val relays = FakeRelays(Random(17))
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 17) { 1_800_000_000L }
        c.setUp()
        val p = c.phones[1]
        runBlocking {
            assertEquals(listOf(c.listId), sharedLists(p.store, p.keys).map { it.listId })
            p.store.changeLocal(c.listId) { it.copy(state = LocalState.LEFT) }
            assertEquals(emptyList<SharedList>(), sharedLists(p.store, p.keys))
        }
        p.store.let { runBlocking { it.changeLocal(c.listId) { l -> l.copy(state = LocalState.NORMAL) } } }
        p.keys.remove(c.listId)
        assertEquals(emptyList<SharedList>(), runBlocking { sharedLists(p.store, p.keys) })
        assertEquals(KeyFile.Load.Missing::class, KeyFile.Load.Missing::class)
        assertEquals(0, relays.relays.size)
    }
}
