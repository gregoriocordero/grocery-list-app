package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Roster
import app.grocerylist.messages.StateMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** An attacker on the relay: forged or stranger states, a bundle from a member, 5,000 junk events. */
@RunWith(RobolectricTestRunner::class)
class SyncAttackTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(11))
    private lateinit var c: Cluster

    @Before
    fun setUpCluster() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 5) { 1_800_000_000L }
        c.setUp()
    }

    private fun round(p: Phone) = runBlocking { p.sync.round(c.listId, emptyList()) }

    @Test
    fun strangerStateIsNotMerged() {
        val target = c.phones[1]
        val stranger = c.keyOf(c.secretOf(40))
        val before = target.stateBytes(c.listId)
        val s = runBlocking { target.store.read(c.listId)!! }
        val forged = s.copy(name = s.name.copy(value = "Forged"))
        val ev = StateMessage.seal(stranger, forged, c.listId16, 0, c.k0, null, 1_800_000_100L, c.rnd).event
        c.urls.forEach { relays.relay(it).publish(ev) }
        round(target)
        assertTrue(before.contentEquals(target.stateBytes(c.listId)))
        assertTrue(runBlocking { target.store.read(c.listId)!!.name.value } != "Forged")
    }

    @Test
    fun memberForgedBundleDoesNotSwitchEpoch() {
        val forger = c.phones[1]
        val attackerKey = ByteArray(32) { 9 }
        val roster = listOf(
            Roster.Member(c.creatorPhone.hex, null, null),
            Roster.Member(forger.hex, "Member1", c.creatorPhone.hex),
        )
        val ev = Bundle.make(forger.kp, c.listId16, 1, attackerKey, roster, 1_800_000_200L, c.rnd)
        c.urls.forEach { relays.relay(it).publish(ev) }
        val victim = c.phones[2]
        round(victim)
        assertEquals(0L, runBlocking { victim.store.local(c.listId)!!.epoch })
        val lk = (victim.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!
        assertEquals(0L, lk.current)
        assertEquals(setOf(0L), lk.keys.keys)
    }

    @Test
    fun junkEventsDoNotSlowOrChangeTheRound() {
        val target = c.phones[1]
        val before = target.stateBytes(c.listId)
        val r = Random(3)
        c.urls.forEach { url ->
            val rel = relays.relay(url)
            repeat(5_000 / c.urls.size) {
                rel.inject(junk(r))
            }
        }
        val t0 = System.nanoTime()
        round(target)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("round with 5,000 junk events took $ms ms", ms < 5_000)
        assertTrue(before.contentEquals(target.stateBytes(c.listId)))
    }

    private fun junk(r: Random): NostrEvent {
        val author = ByteArray(32) { r.nextInt(256).toByte() }.let { Hex.encode(it) }
        val d = Hex.encode(ByteArray(32) { r.nextInt(256).toByte() })
        return NostrEvent(
            id = Hex.encode(ByteArray(32) { r.nextInt(256).toByte() }),
            pubkey = author,
            createdAt = 1_800_000_000L,
            kind = 33217,
            tags = listOf(listOf("d", d)),
            content = "junk",
            sig = Hex.encode(ByteArray(64)),
        )
    }
}
