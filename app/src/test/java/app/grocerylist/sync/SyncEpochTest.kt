package app.grocerylist.sync

import app.grocerylist.messages.KeyData
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.relay.Filter
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Ids
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class SyncEpochTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(7))
    private lateinit var c: Cluster

    private fun fresh(): Cluster {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 3) { now }
        c.setUp()
        return c
    }

    private fun round(p: Phone): Sync.Outcome = runBlocking { p.sync.round(c.listId, emptyList()) }

    private fun quiet() = repeat(2) { c.phones.forEach { round(it) } }

    /** The creator adds a category and an item, shared to everyone. */
    private fun seedItem(): String {
        val creator = c.creatorPhone
        val id = Ids.next(emptySet(), c.rnd)
        runBlocking {
            creator.store.update(c.listId) { s -> (addCategory(s, creator.hex, "CAT00001", "Cat") as Outcome.Done).state }
            creator.store.update(c.listId) { s -> (addItem(s, creator.hex, id, "CAT00001", "Item") as Outcome.Done).state }
        }
        quiet()
        return id
    }

    private fun plusBy(p: Phone, id: String): Boolean = runBlocking {
        var ok = false
        p.store.update(c.listId) { s -> plus(s, p.hex, id).let { if (it is Outcome.Done) { ok = true; it.state } else s } }
        ok
    }

    private fun assertConverged(plusCount: Long, id: String) {
        val bytes = c.phones.map { it.stateBytes(c.listId) }
        assertTrue("phones differ", bytes.all { it.contentEquals(bytes[0]) })
        val s = runBlocking { c.phones[0].store.read(c.listId)!! }
        assertEquals(plusCount, stock(s, id).total)
        c.phones.forEach { p ->
            val lk = (p.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!
            assertEquals(setOf(1L), lk.keys.keys)
            assertEquals(1L, lk.current)
        }
    }

    /** A crash after each write of a round, then a clean start: nothing lost, nothing counted twice. */
    @Test
    fun crashAtEachStepThenRestart() {
        val steps = listOf("keys", "switch", "sealed", "published", "dropped", "relay")
        for (step in steps) {
            if (step == steps.first()) fresh() else { c.reset(); c.setUp() }
            val id = seedItem()
            var plus = 0L
            if (plusBy(c.phones[1], id)) plus++
            quiet()
            c.rotate()
            if (step != "bundle") round(c.creatorPhone)
            val crashing = if (step == "bundle") c.creatorPhone else c.phones[1]
            var crashed = false
            if (step == "relay") {
                relays.crashAfterPublish = true
            } else {
                crashing.hook = { if (it == step && !crashed) { crashed = true; throw Crash(it) } }
            }
            try { round(crashing) } catch (e: Crash) { crashed = true }
            crashing.hook = {}
            relays.crashAfterPublish = false
            assertTrue("step $step was not reached", crashed)
            if (plusBy(c.phones[2], id)) plus++
            quiet()
            assertConverged(plus, id)
        }
    }

    /** The creator's bundle fails to upload: no new-epoch state goes out; the retry uses the same key. */
    @Test
    fun creatorRetriesBundleWithSameKey() {
        fresh()
        val id = seedItem()
        val newKey = ByteArray(32) { (it * 5 + 1).toByte() }
        relays.relays.values.forEach { it.silent = true }
        c.rotate(newKey = newKey)
        val pending = runBlocking { c.creatorPhone.store.local(c.listId)!!.pendingBundle }
        assertTrue(round(c.creatorPhone) is Sync.Outcome.Stopped)
        assertTrue(runBlocking { c.phones[1].store.local(c.listId)!!.epoch == 0L })
        relays.healthy()
        assertEquals(pending, runBlocking { c.creatorPhone.store.local(c.listId)!!.pendingBundle })
        quiet()
        assertTrue(runBlocking { c.creatorPhone.store.local(c.listId)!!.pendingBundle == null })
        val lk = (c.creatorPhone.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!
        assertTrue(lk.keys[1L]!!.contentEquals(newKey))
        assertEquals(1L, runBlocking { c.creatorPhone.store.local(c.listId)!!.epoch })
        assertTrue(plusBy(c.phones[1], id))
        quiet()
        assertConverged(1, id)
    }

    /** A phone that is offline during the change reads the bundle later, merges its own old edits, and switches. */
    @Test
    fun offlineMemberSwitchesLater() {
        fresh()
        val id = seedItem()
        val offline = c.phones[2]
        var plus = 0L
        if (plusBy(offline, id)) plus++
        // The edit reaches the relays before the change.
        round(offline)
        c.rotate()
        c.phones.filter { it !== offline }.forEach { round(it) }
        if (plusBy(c.phones[1], id)) plus++
        c.phones.filter { it !== offline }.forEach { round(it) }
        quiet()
        assertEquals(1L, runBlocking { offline.store.local(c.listId)!!.epoch })
        assertConverged(plus, id)
    }

    /** A removed member's phone is told it is not in the list; it does not publish. */
    @Test
    fun removedMemberStaysReadOnly() {
        fresh()
        val id = seedItem()
        val removed = c.phones[2]
        c.rotate(members = listOf(0, 1))
        round(c.creatorPhone)
        val before = countBy(removed.hex)
        assertEquals(Sync.Outcome.NotInList, round(removed))
        quiet()
        assertEquals(before, countBy(removed.hex))
        assertTrue(runBlocking { removed.store.local(c.listId)!!.epoch == 0L })
        val states = c.phones.take(2).map { it.stateBytes(c.listId) }
        assertTrue(states[0].contentEquals(states[1]))
        assertTrue(id.isNotEmpty())
    }

    private fun countBy(hex: String): Int = relays.relays.values.sumOf { it.countBy(hex) }

    /** An edit made offline, a removal meanwhile, then the phone comes back: the edit reaches everyone. */
    @Test
    fun offlineEditSurvivesRemovalMeanwhile() {
        fresh()
        val id = seedItem()
        val offline = c.phones[2]
        val removed = c.phones[1]
        var plus = 0L
        if (plusBy(offline, id)) plus++
        c.rotate(epoch = 1, members = listOf(0, 2))
        round(c.creatorPhone)
        assertEquals(Sync.Outcome.NotInList, round(removed))
        round(offline)
        assertEquals(1L, runBlocking { offline.store.local(c.listId)!!.epoch })
        quiet()
        val left = listOf(c.creatorPhone, offline).map { it.stateBytes(c.listId) }
        assertTrue(left[0].contentEquals(left[1]))
        assertEquals(plus, stock(runBlocking { c.creatorPhone.store.read(c.listId)!! }, id).total)
    }

    /** Two rotations with no edit between them: the newest epoch's state still goes out under its own key. */
    @Test
    fun secondRotationWithoutEditsStillPublishesUnderNewKey() {
        fresh()
        seedItem()
        c.rotate(1); quiet()
        c.rotate(2, members = listOf(0, 1)); round(c.creatorPhone)
        val got = runBlocking {
            relays.query(c.urls, Filter(kinds = listOf(GROCERY_KIND), authors = listOf(c.creatorPhone.hex), dTags = listOf(Derive.dState(c.keyFor(2)))))
        }.values.sumOf { it.events.size }
        assertTrue("no state event under the epoch-2 key", got > 0)
    }

    /** The key file lost the key of the epoch the database is in: the key comes from the bundle; a broken file changes nothing. */
    @Test
    fun currentEpochKeyComesFromBundleWhenKeyFileIsOld() {
        fresh()
        seedItem()
        c.rotate(1); quiet()
        val p = c.phones[1]
        val keyFile = File(tmp.root, "p2/keys.json")
        val before = (p.keys.load() as KeyFile.Load.Ok).data
        p.keys.update { KeyData(mapOf(c.listId to ListKeys(before.lists[c.listId]!!.member, 0, mapOf(0L to c.k0))), null, emptyMap()) }
        assertTrue(round(p) is Sync.Outcome.Done)
        val lk = (p.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!
        assertEquals(1L, lk.current)
        assertTrue(lk.keys.containsKey(1L))
        keyFile.writeText("{broken")
        assertTrue(round(p) is Sync.Outcome.Stopped)
        assertEquals("{broken", keyFile.readText())
        keyFile.delete()
        assertTrue(round(p) is Sync.Outcome.Stopped)
        assertFalse(keyFile.exists())
    }
}
