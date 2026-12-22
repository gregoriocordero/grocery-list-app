package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Relays, clocks, rounds at the same time, a week without network. */
@RunWith(RobolectricTestRunner::class)
class AttackWiringTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(401))
    private var t = ATTACK_NOW
    private lateinit var c: Cluster

    private fun fresh() { c = Cluster(tmp.root, Cluster.ctx(), relays, 401) { t }; c.setUp() }

    /** A week without network: the link has expired. The phone must not send the request again at every start, and the pending join must go. */
    @Test
    fun anExpiredPendingJoinSendsNothingAndDoesNotStayForever() = runBlocking {
        fresh()
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { t }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 402)
        val join = Join(joiner.store, joiner.keys, joiner.sync, { t })
        assertTrue(join.start(made.link, "Bob", emptyList()) is JoinState.Waiting)
        val hex = Hex.encode(joiner.pendingKeyPair(c.listId).publicKey)
        t += 8 * 86_400
        c.urls.forEach { relays.relay(it).clearOwn(hex) } // retention dropped it
        assertEquals(JoinState.Expired, join.check(c.listId, emptyList()))
        val sentAgain = c.urls.sumOf { relays.relay(it).countBy(hex) }
        assertEquals("the expired join sent its request again to $sentAgain relays", 0, sentAgain)
        assertEquals(JoinState.Cancelled, join.cancel(c.listId)) // The message stays until the user closes it
        assertTrue("the expired join is still in the key file at every start: ${join.pending()}", join.pending().isEmpty())
    }

    /** The joiner's phone is 60 s behind the creator's: a request made in the first minute is older than the invitation and is never shown. */
    @Test
    fun aJoinerWhoseClockIsAMinuteBehindIsStillShown() = runBlocking {
        fresh()
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { t }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 403)
        val join = Join(joiner.store, joiner.keys, joiner.sync, { t - 60 })
        join.start(made.link, "Bob", emptyList())
        val listed = Requests(creator.store, creator.keys, creator.sync, { t }).requests(c.listId, emptyList())
        val shown = (listed as Requests.Listed.Ok).open.invitations.flatMap { it.requests }
        assertEquals("requests shown to the approver", 1, shown.size)
    }

    /** A relay that does not check created_at takes an event dated a day ahead (clock wrong). After the fix of the clock the phone's changes must still reach it. */
    @Ignore("A known limit, written as a comment at the floor in Sync.run; kept as the proof of the limit")
    @Test
    fun aDayAheadClockOnALenientRelayDoesNotBlockLaterChangesForADay() = runBlocking {
        fresh()
        relays.relayNow = null
        val p = c.phones[2]
        t = ATTACK_NOW + 86_400
        p.store.update(c.listId) { (addCategory(it, p.hex, "CAT00001", "Fruit") as Outcome.Done).state }
        val first = p.sync.round(c.listId, emptyList()) as Sync.Outcome.Done
        t = ATTACK_NOW + 60
        p.store.update(c.listId) { (addCategory(it, p.hex, "CAT00002", "Bread") as Outcome.Done).state }
        val second = p.sync.round(c.listId, emptyList()) as Sync.Outcome.Done
        assertTrue("first=$first second=$second", first.accepted > 0 && second.accepted > 0)
    }

    /** The app's round and the 15-minute work's round for one list at once (two Sync objects, one store). */
    @Test
    fun twoRoundsOfOneListAtOnceLeaveOneConsistentEventPerRelay() = runBlocking {
        fresh()
        val p = c.phones[2]
        val other = Sync(p.store, p.keys, relays, { t }, c.rnd)
        p.store.update(c.listId) { (addCategory(it, p.hex, "CAT00001", "Fruit") as Outcome.Done).state }
        val results = listOf(
            async(Dispatchers.Default) { p.sync.round(c.listId, emptyList()) },
            async(Dispatchers.Default) { other.round(c.listId, emptyList()) },
            async(Dispatchers.Default) { p.sync.round(c.listId, emptyList()) },
        ).awaitAll()
        assertTrue("$results", results.all { it is Sync.Outcome.Done })
        c.urls.forEach { assertEquals(1, relays.relay(it).countBy(p.hex)) }
        assertTrue(p.store.read(c.listId)!!.categories.containsKey("CAT00001"))
    }
}
