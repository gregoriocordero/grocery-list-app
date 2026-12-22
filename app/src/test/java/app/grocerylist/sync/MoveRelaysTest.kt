package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.Move
import app.grocerylist.relay.Filter
import app.grocerylist.relay.connectionOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/**
 * The relays named in the move payload: the two QR hosts and one relay per list that accepted its last
 * snapshot. Invented names and keys only. Relay names: relay-a.example .. relay-j.example.
 */
@RunWith(RobolectricTestRunner::class)
class MoveRelaysTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(31))
    private lateinit var c: Cluster

    private fun r(i: Int): String = "relay-${'a' + i}.example"
    private val ten = (0 until 10).map { r(it) }

    /** A phone that is the creator of one list per entry of [sets], each list on those relays and with keys. */
    private fun creatorWithLists(sets: List<List<String>>): Phone {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 9) { now }
        val p = Phone(c.creator, c.creatorBytes, File(tmp.root, "old").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
        val creatorHex = Hex.encode(c.creator.publicKey)
        runBlocking {
            sets.forEachIndexed { i, rs ->
                val nonce = Fixture.nonce(40 + i)
                val l16 = Fixture.listId(c.creator, nonce)
                val token = Derive.listIdToken(l16)
                p.store.createList(
                    Fixture.state(l16, c.creator, relays = rs.toSet()),
                    LocalList(token, creatorHex, Base64Text.encodeUrl(nonce), creatorHex, 0, LocalState.NORMAL),
                )
                p.keys.update { d ->
                    d.copy(lists = d.lists + (token to ListKeys(c.creatorBytes, 0, mapOf(0L to ByteArray(32) { (it + i).toByte() }))))
                }
            }
        }
        return p
    }

    private fun start(p: Phone, qrHosts: List<String>, e: app.grocerylist.crypto.KeyPair): MoveOut.Started =
        runBlocking { MoveOut(p.store, p.keys, p.sync, { now }, c.rnd).start(MoveQr.make(e.publicKey, qrHosts), emptyList()) }

    @Test
    fun sixListsOnTenRelaysNameTheHostsAndOneAcceptingRelayEach() {
        val sets = listOf(
            listOf(r(0), r(1)), listOf(r(2), r(3)), listOf(r(4), r(5)),
            listOf(r(6), r(7)), listOf(r(8), r(9)), listOf(r(0), r(5)),
        )
        val p = creatorWithLists(sets)
        val e = c.keyOf(c.secretOf(70))
        val shown = start(p, listOf(r(0), r(1)), e) as? MoveOut.Started.Shown ?: throw AssertionError("the move starts")
        assertTrue(shown.sent)

        val events = runBlocking {
            relays.query(connectionOrder(ten, emptyList()), Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(e.publicKey))))
                .values.flatMap { it.events }.distinctBy { it.id }
        }
        val opened = Move.open(events, e.secret, e.publicKey, shown.code) as? Move.Opened.Ok ?: throw AssertionError("the code opens the move")
        // Hosts r0 r1; list 1 adds r2, list 2 adds r4, list 3 adds r6, list 4 adds r8; lists 0 and 5 reuse r0 or r1.
        assertEquals(setOf(r(0), r(1), r(2), r(4), r(6), r(8)), opened.relays.toSet())
        assertEquals(6, opened.relays.size)
    }

    @Test
    fun moreThanEightRelaysNeededIsRefusedAndEverythingUnlocks() {
        val sets = (0 until 8).map { listOf(r(it)) }
        val p = creatorWithLists(sets)
        val e = c.keyOf(c.secretOf(71))
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.TooManyRelays), start(p, listOf(r(8), r(9)), e))
        val locals = runBlocking { p.store.allLocal() }
        assertTrue(locals.all { it.state == LocalState.NORMAL && it.moveCode == null })
        assertEquals(null, (p.keys.load() as app.grocerylist.messages.KeyFile.Load.Ok).data.move)
    }
}
