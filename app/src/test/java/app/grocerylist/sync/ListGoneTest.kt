package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.sync.MoveQr
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.Filter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** A list deleted while a sharing step runs gives its refusal; nothing is left half written. */
@RunWith(RobolectricTestRunner::class)
class ListGoneTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(151))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 151) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun shareOfASharedListDeletedDuringItsRoundRefusesAndRecreatesNothing() = runBlocking {
        val creator = c.creatorPhone
        relays.beforeQuery = { creator.store.deleteList(c.listId) }
        val r = Share(creator.store, creator.keys, creator.sync)
            .share(c.listId, null, listOf("relay-a.example"), emptyList())
        assertEquals(Share.Made.Refused(SharingRefusal.NoList), r)
        assertNull(creator.store.read(c.listId))
    }

    @Test
    fun removeOfAListDeletedAfterTheKeyWriteRefusesAndKeepsNoKeyHere() = runBlocking {
        val creator = c.creatorPhone
        val remove = Remove(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, written = { step ->
            if (step == "keys") runBlocking { creator.store.deleteList(c.listId) }
        })
        val r = remove.remove(c.listId, c.phones[1].hex, emptySet(), emptySet(), emptyList())
        assertEquals(Remove.Made.Refused(RemoveRefusal.NO_LIST), r)
        assertNull((creator.keys.load() as KeyFile.Load.Ok).data.lists[c.listId])
    }

    @Test
    fun approveOfAListDeletedDuringTheRequestReadRefusesAndSendsNoWelcome() = runBlocking {
        val creator = c.creatorPhone
        val made = Invitations(creator.store, creator.keys, creator.sync, { ATTACK_NOW }).make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val joiner = c.freshPhone(tmp.root, relays, 152)
        Join(joiner.store, joiner.keys, joiner.sync, { ATTACK_NOW }).start(made.link, "Dana", emptyList())
        val pub = joiner.pendingKeyPair(c.listId).publicKey
        val joinKey = (joiner.keys.load() as KeyFile.Load.Ok).data.joins.getValue(c.listId).joinKey
        relays.beforeQuery = { creator.store.deleteList(c.listId) }
        val r = Approve(creator.store, creator.keys, creator.sync, { ATTACK_NOW })
            .approve(c.listId, made.id, Hex.encode(pub), Derive.checkCode(c.listId16, pub), "Dana", emptyList())
        assertEquals(Approve.Made.Refused(SharingRefusal.NoList), r)
        val welcomes = c.urls.flatMap { u ->
            relays.relay(u).query(Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dWelcome(joinKey, pub))), Random(9)).events
        }
        assertTrue("no Welcome for a deleted list: ${welcomes.size}", welcomes.isEmpty())
    }

    @Test
    fun aMoveOfAListDeletedDuringItsRoundRefusesAndLocksNothing() = runBlocking {
        val creator = c.creatorPhone
        relays.beforeQuery = { creator.store.deleteList(c.listId) }
        val qr = MoveQr.make(Schnorr.generate(c.rnd).publicKey, c.hosts.take(2))
        val r = MoveOut(creator.store, creator.keys, creator.sync, { ATTACK_NOW }, c.rnd).start(qr, emptyList())
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.NoList), r)
        assertNull((creator.keys.load() as KeyFile.Load.Ok).data.move)
        assertTrue(creator.store.allLocal().none { it.listId == c.listId })
    }
}
