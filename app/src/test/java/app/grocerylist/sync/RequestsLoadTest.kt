package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.JoinRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.SecureRandom
import kotlin.random.Random

/** 600 requests from 600 keys, and 600 requests from one key, on the Share page's read. */
@RunWith(RobolectricTestRunner::class)
class RequestsLoadTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(221))

    private fun setUp(tag: String): Triple<Cluster, String, ByteArray> {
        val c = Cluster(tmp.newFolder(tag), Cluster.ctx(), relays, 221) { ATTACK_NOW }.also { it.setUp() }
        val creator = c.creatorPhone
        val made = runBlocking { Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) } as Invitations.Made.Ok
        val joinKey = Base64Text.decodeUrl(runBlocking { creator.store.read(c.listId) }!!.invitations.getValue(made.id).secret)!!
        return Triple(c, made.id, joinKey)
    }

    private fun readAt(c: Cluster, at: Long): Requests.Listed =
        runBlocking { Requests(c.creatorPhone.store, c.creatorPhone.keys, c.creatorPhone.sync) { at }.requests(c.listId, emptyList()) }

    @Test
    fun sixHundredKeysGiveSixHundredPeopleAndTheFloodWarning() {
        val (c, _, joinKey) = setUp("keys")
        val rnd = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(222) }
        for (i in 0 until 600) {
            val kp = Schnorr.generate(rnd)
            runBlocking { c.relays.publish(c.urls, JoinRequest.make(kp, "P$i", c.listId16, joinKey, ATTACK_NOW + i % 300, rnd)) }
        }
        val listed = readAt(c, ATTACK_NOW + 600)
        assertTrue("the read answers: $listed", listed is Requests.Listed.Ok)
        val inv = (listed as Requests.Listed.Ok).open.invitations.single()
        assertEquals(600, inv.requests.size)
        assertEquals(600, inv.requests.map { it.joiner }.toSet().size)
        assertTrue("more than 10 requests show the flood warning", inv.flood)
    }

    @Test
    fun sixHundredRequestsFromOneKeyGiveOnePersonWithTheNewestName() {
        val (c, _, joinKey) = setUp("one")
        val rnd = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(223) }
        val kp = Schnorr.generate(rnd)
        for (i in 0 until 600) {
            runBlocking { c.relays.publish(c.urls, JoinRequest.make(kp, "P$i", c.listId16, joinKey, ATTACK_NOW + i, rnd)) }
        }
        val listed = readAt(c, ATTACK_NOW + 600) as Requests.Listed.Ok
        val inv = listed.open.invitations.single()
        assertEquals(1, inv.requests.size)
        assertEquals("P599", inv.requests.single().name)
        assertFalse("one person is no flood", inv.flood)
    }
}
