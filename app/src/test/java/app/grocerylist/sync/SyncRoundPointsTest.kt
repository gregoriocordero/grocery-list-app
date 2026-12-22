package app.grocerylist.sync

import app.grocerylist.crypto.Nostr
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.StateMessage
import app.grocerylist.shared.stock
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.shared.Ids
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.plus
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Sync checks: one test per point, written before its fix. */
@RunWith(RobolectricTestRunner::class)
class SyncRoundPointsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(21))
    private var now = 1_800_000_000L
    private lateinit var c: Cluster

    @Before
    fun setUpCluster() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 21) { now }
        c.setUp()
    }

    private fun round(p: Phone): Sync.Outcome = runBlocking { p.sync.round(c.listId, emptyList()) }
    private fun quiet() = repeat(2) { c.phones.forEach { round(it) } }
    private fun local(p: Phone) = runBlocking { p.store.local(c.listId)!! }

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

    private fun plusBy(p: Phone, id: String) = runBlocking {
        p.store.update(c.listId) { s -> (plus(s, p.hex, id) as? Outcome.Done)?.state ?: s }
    }

    /** The created_at of the newest event of [p] that the relay holds. */
    private fun relayCreatedAt(p: Phone): Long =
        relays.relay(c.urls[0]).let { r -> r.newestCreatedAt(p.hex) }

    /** A joiner at epoch 1 is not in the bundle of epoch 1; that is no reason to stop. */
    @Test
    fun joinerAtEpochOneIsNotStoppedByOlderBundle() {
        c.rotate(epoch = 1, members = listOf(0, 1))
        round(c.creatorPhone)
        val joiner = c.phones[2]
        val bundle1 = local(c.creatorPhone).bundle
        runBlocking {
            joiner.keys.update { d ->
                val l = d.lists[c.listId]!!
                d.copy(lists = d.lists + (c.listId to ListKeys(l.member, 1, l.keys + (1L to c.keyFor(1)))))
            }
            joiner.store.changeLocal(c.listId) { it.copy(epoch = 1, bundle = bundle1) }
        }
        assertTrue(round(joiner) !is Sync.Outcome.NotInList)
        // A later bundle that holds the joiner: the joiner learns epoch 2 normally.
        c.rotate(epoch = 2, members = listOf(0, 1, 2))
        round(c.creatorPhone)
        round(joiner)
        assertEquals(2L, local(joiner).epoch)
    }

    /** A sealed event whose answer was lost must not be followed by one with the same second. */
    @Test
    fun eventAfterLostAnswerIsNewer() {
        val id = seedItem()
        val p = c.phones[1]
        plusBy(p, id)
        relays.crashAfterPublish = true
        try { round(p) } catch (e: Crash) { }
        relays.crashAfterPublish = false
        plusBy(p, id)
        round(p)
        assertTrue("created_at ${relayCreatedAt(p)}", relayCreatedAt(p) >= now + 2)
    }

    /** Point 2b: our own newest event on the relays (after a move, or a clock set back) is the floor. */
    @Test
    fun ownNewestEventSeenOnRelaysIsTheFloor() {
        val id = seedItem()
        val p = c.phones[1]
        val s = runBlocking { p.store.read(c.listId)!! }
        val ahead = StateMessage.seal(p.kp, s, c.listId16, 0, c.k0, null, now + 100, c.rnd).event
        c.urls.forEach { relays.relay(it).publish(ahead) }
        plusBy(p, id)
        round(p)
        assertTrue("created_at ${relayCreatedAt(p)}", relayCreatedAt(p) > now + 100)
    }

    /** A round where every relay gave NO_ANSWER is not a sync. */
    @Test
    fun noAnswerIsNotSynced() {
        val p = c.phones[1]
        c.urls.forEach { relays.relay(it).dropQueries = true }
        round(p)
        assertEquals(0L, local(p).syncedAt)
        relays.healthy()
        round(p)
        assertTrue(local(p).syncedAt > 0L)
    }

    /** Above 60,000 bytes nothing is uploaded, and the outcome says how big it is. */
    @Test
    fun tooLargeIsNotUploaded() {
        val p = c.phones[1]
        val names = Random(4)
        runBlocking {
            p.store.update(c.listId) { s0 ->
                var s = (addCategory(s0, p.hex, "CAT00002", "Big") as Outcome.Done).state
                repeat(600) { n ->
                    val name = (1..200).map { "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"[names.nextInt(52)] }.joinToString("")
                    s = (addItem(s, p.hex, Ids.next(s.items.keys + s.categories.keys, c.rnd), "CAT00002", name) as Outcome.Done).state
                }
                s
            }
        }
        val before = relays.relay(c.urls[0]).countBy(p.hex)
        val out = round(p)
        assertTrue("outcome $out", out is Sync.Outcome.TooLarge && out.bytes > 60_000)
        assertEquals(before, relays.relay(c.urls[0]).countBy(p.hex))
    }

    /** State reads carry a since filter; a relay that lost our last event gets it again. */
    @Test
    fun stateReadsUseSinceAndResendStillWorks() {
        val id = seedItem()
        val p = c.phones[1]
        round(p)
        relays.asked.clear()
        round(p)
        val stateAsks = relays.asked.filter { it.kinds == listOf(GROCERY_KIND) && it.dTags != null && it.since != null }
        assertTrue("no since in ${relays.asked.size} filters", stateAsks.isNotEmpty())
        // A relay that lost our event gets it again on the next round, with since in place.
        relays.relay(c.urls[0]).clearOwn(p.hex)
        round(p)
        assertTrue(relays.relay(c.urls[0]).countBy(p.hex) >= 1)
        assertTrue(id.isNotEmpty())
    }

    /** A created_at seen far ahead on the relays is never the floor: our event is sealed at most 5 min ahead and waits. */
    @Test
    fun futureCreatedAtIsCappedAtFiveMinutes() {
        val id = seedItem()
        val p = c.phones[1]
        val s = runBlocking { p.store.read(c.listId)!! }
        val far = StateMessage.seal(p.kp, s, c.listId16, 0, c.k0, null, now + 10_000, c.rnd).event
        c.urls.forEach { relays.relay(it).publish(far) }
        val saved = local(p).lastCreatedAt
        plusBy(p, id)
        round(p)
        assertEquals(now + 301, Nostr.fromJson(local(p).pendingEvent!!)!!.createdAt)
        assertEquals(saved, local(p).lastCreatedAt)
    }

    /** A clock a day ahead, then corrected. Its edit is refused; the next edit and the 15-minute round reach everyone. */
    @Test
    fun clockOneDayAheadThenCorrectedReachesEveryone() = clockScenario(86_400L)

    /** A clock 14 minutes ahead is accepted by the relays, but the next edit waits until the clock has caught up. */
    @Test
    fun clockFourteenMinutesAheadThenCorrectedReachesEveryone() = clockScenario(840L)

    private fun clockScenario(ahead: Long) {
        val id = seedItem()
        val x = c.phones[2]
        plusBy(x, id)
        runBlocking { Sync(x.store, x.keys, relays, { now + ahead }, c.rnd).round(c.listId, emptyList()) }
        plusBy(x, id)
        round(x)
        now += 900
        quiet()
        val states = c.phones.map { it.stateBytes(c.listId) }
        assertTrue(states.all { it.contentEquals(states[0]) })
        assertEquals(2L, stock(runBlocking { c.creatorPhone.store.read(c.listId)!! }, id).total)
    }

    private fun keysOf(p: Phone) = (p.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!.keys

    /** Planted bug 1: an unchanged state is neither sealed nor uploaded again. */
    @Test
    fun unchangedStateIsNotUploadedAgain() {
        seedItem()
        val p = c.phones[1]
        val before = local(p).lastEvent
        assertNotNull(before)
        var sent = 0
        val counting = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> {
                sent += urls.size
                return relays.publish(urls, event)
            }
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = relays.query(urls, filter)
        }
        runBlocking { Sync(p.store, p.keys, counting, { now }, c.rnd).round(c.listId, emptyList()) }
        assertEquals(0, sent)
        assertEquals(before, local(p).lastEvent)
    }

    /** Planted bug 2: the old key goes only after a snapshot of the new epoch was accepted by a relay. */
    @Test
    fun oldKeyStaysUntilTheNewEpochIsAccepted() {
        seedItem()
        c.rotate(1)
        round(c.creatorPhone)
        val p = c.phones[1]
        val refusing = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
                urls.associateWith { PublishResult(PublishStatus.UNREACHABLE) }
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> = relays.query(urls, filter)
        }
        runBlocking { Sync(p.store, p.keys, refusing, { now }, c.rnd).round(c.listId, emptyList()) }
        assertEquals(1L, local(p).epoch)
        assertTrue(keysOf(p).containsKey(0L))
        round(p)
        assertFalse(keysOf(p).containsKey(0L))
    }

    /** Planted bug 3: last heard keeps the newest created_at of a member, also when an older event comes back from a relay. */
    @Test
    fun lastHeardKeepsTheNewestTime() {
        seedItem()
        val p = c.phones[1]
        val other = c.phones[2]
        val seen = ArrayList<NostrEvent>()
        val recording = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent) = relays.publish(urls, event)
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
                val r = relays.query(urls, filter)
                r.values.forEach { res -> seen += res.events.filter { it.pubkey == other.hex } }
                return r
            }
        }
        plusBy(other, seedId())
        round(other)
        runBlocking { Sync(p.store, p.keys, recording, { now }, c.rnd).round(c.listId, emptyList()) }
        plusBy(other, seedId())
        round(other)
        round(p)
        val newest = relays.relay(c.urls[0]).newestCreatedAt(other.hex)
        val old = seen.minBy { it.createdAt }
        assertTrue(old.createdAt < newest)
        val replay = object : RelayPort {
            override suspend fun publish(urls: List<String>, event: NostrEvent) = relays.publish(urls, event)
            override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
                urls.associateWith { QueryResult(QueryStatus.COMPLETE, listOf(old)) }
        }
        runBlocking { Sync(p.store, p.keys, replay, { now }, c.rnd).round(c.listId, emptyList()) }
        assertEquals(newest, JSONObject(local(p).heard).getLong(other.hex))
    }

    /** The id of the item seeded by [seedItem], for plusBy. */
    private fun seedId(): String = runBlocking { c.creatorPhone.store.read(c.listId)!!.items.keys.first() }

    /** Planted bug 4: a relay that already holds the event answers DUPLICATE, which counts as accepted; a crashed upload is retried with the same event. */
    @Test
    fun duplicateCountsAsAcceptedOnRetry() {
        val id = seedItem()
        val p = c.phones[1]
        plusBy(p, id)
        relays.crashAfterPublish = true
        try { round(p) } catch (e: Crash) { }
        assertNotNull(local(p).pendingEvent)
        val waiting = local(p).pendingEvent!!
        relays.healthy()
        val out = round(p)
        assertTrue("outcome $out", out is Sync.Outcome.Done && out.accepted == 3)
        assertEquals(null, local(p).pendingEvent)
        assertEquals(Nostr.fromJson(waiting)!!.id, Nostr.fromJson(local(p).lastEvent!!)!!.id)
    }

    /** An edit made between the writes of a running round is neither lost nor doubled. */
    @Test
    fun editBetweenWritesOfARunningRound() {
        val id = seedItem()
        val p = c.phones[1]
        plusBy(p, id)
        var done = false
        p.hook = { w -> if (w == "sealed" && !done) { done = true; plusBy(p, id) } }
        round(p)
        p.hook = {}
        quiet()
        assertTrue(done)
        val states = c.phones.map { it.stateBytes(c.listId) }
        assertTrue(states.all { it.contentEquals(states[0]) })
        assertEquals(2L, stock(runBlocking { c.creatorPhone.store.read(c.listId)!! }, id).total)
    }
}
