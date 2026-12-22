package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random
import app.grocerylist.crypto.Hex
import app.grocerylist.shared.MAX_COUNTER

/** The counter limit in Remove and Approve. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class CounterCorrectionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private fun cluster(seed: Long): Cluster {
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        return c
    }

    @Test
    fun removalAtTheLimitSendsTheNoticeAndLeavesTheCounterAlone() = runBlocking {
        val c = cluster(61)
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        creator.store.update(c.listId) { it.copy(hi = MAX_COUNTER) }
        val r = Remove(creator.store, creator.keys, creator.sync, { now }, c.rnd).remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertTrue("$r", r is Remove.Made.Ok)
        assertEquals(MAX_COUNTER, creator.store.read(c.listId)!!.hi)
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations.getValue(made.id).secret)!!
        val notices = c.relays.query(c.urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(joinKey)))).values.flatMap { it.events }
        assertTrue("no closed notice reached a relay", notices.isNotEmpty())
        assertTrue(creator.store.local(c.listId)!!.noticesTaken.contains(made.id))
    }

    @Test
    fun approveAtTheLimitIsRefusedWithItsOwnReasonAndMakesNoWelcome() = runBlocking {
        val c = cluster(62)
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, c.relays, 63)
        Join(joiner.store, joiner.keys, joiner.sync, { now }).start(made.link, "Bob", emptyList())
        val kp = joiner.pendingKeyPair(c.listId)
        creator.store.update(c.listId) { it.copy(hi = MAX_COUNTER) }
        val r = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd)
            .approve(c.listId, made.id, Hex.encode(kp.publicKey), Derive.checkCode(c.listId16, kp.publicKey), "Bob", emptyList())
        assertEquals(Approve.Made.Refused(SharingRefusal.CounterLimit), r)
        assertEquals("{}", creator.store.local(c.listId)!!.pendingWelcomes)
        assertTrue(creator.store.read(c.listId)!!.adds.none { it.member == Hex.encode(kp.publicKey) })
    }
}
