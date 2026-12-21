package app.grocerylist.messages

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.shared.Field
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.AddRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One JVM, four phones: Alice creates, Bob joins through Carol, Alice removes Carol and keeps Bob. */
@RunWith(RobolectricTestRunner::class)
class StoryTest {
    private val alice = Fixture.key(1)
    private val carol = Fixture.key(3)
    private val bob = Fixture.key(2)
    private val nonce = ByteArray(16) { 42 }
    private val listId = Fixture.listId(alice, nonce)
    private val k0 = ByteArray(32) { 21 }
    private val k1 = ByteArray(32) { 22 }
    private val now = Fixture.NOW

    private fun roster(adds: List<AddRecord>) = Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, adds)

    @Test
    fun aliceCarolBobStory() {
        // 1. Alice invites Carol; Carol's request is approved with the code she reads out.
        val joinKeyC = Fixture.joinKey(31)
        val reqC = JoinRequest.make(carol, "Carol", listId, joinKeyC, now, Fixture.rnd())
        val reqCOpened = JoinRequest.open(reqC, listId, joinKeyC) as JoinRequest.Opened.Ok
        val shownC = JoinRequest.shown(listOf(reqCOpened.request), now + 5, now).requests.single()
        assertTrue(JoinRequest.matches(shownC, listId, Derive.checkCode(listId, carol.publicKey)))
        val welcomeC = Welcome.approve(
            alice, carol.publicKey, "Carol", joinKeyC, Fixture.inv(1), listId, 0, k0, alice.publicKey, nonce,
            roster(emptyList()), null, listOf("nos.lol"), now, Fixture.rnd(),
        ) as Welcome.Made.Ok
        val carolJoined = (Welcome.open(welcomeC.event, joinKeyC, listId, carol) as Welcome.Opened.Ok).joined
        assertEquals(setOf(Fixture.hex(alice), Fixture.hex(carol)), carolJoined.roster.members.keys)

        // 2. Carol invites Bob (her own invitation): Alice's add is in Carol's chain.
        val joinKeyB = Fixture.joinKey(32)
        val reqB = JoinRequest.make(bob, "Bob", listId, joinKeyB, now + 10, Fixture.rnd())
        val bobReq = (JoinRequest.open(reqB, listId, joinKeyB) as JoinRequest.Opened.Ok).request
        assertTrue(JoinRequest.matches(bobReq, listId, Derive.checkCode(listId, bob.publicKey)))
        val carolRoster = Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, listOf(welcomeC.add))
        val welcomeB = Welcome.approve(
            carol, bob.publicKey, "Bob", joinKeyB, Fixture.inv(2), listId, 0, k0, alice.publicKey, nonce,
            carolRoster, null, listOf("nos.lol"), now + 11, Fixture.rnd(),
        ) as Welcome.Made.Ok
        val bobJoined = (Welcome.open(welcomeB.event, joinKeyB, listId, bob) as Welcome.Opened.Ok).joined
        assertEquals(setOf(Fixture.hex(alice), Fixture.hex(carol), Fixture.hex(bob)), bobJoined.roster.members.keys)

        // 3. Snapshots at epoch 0: Bob and Carol write, Alice reads.
        val state = Fixture.state(listId, alice)
        val bobSnap = StateMessage.seal(bob, state, listId, 0, k0, null, now + 20, Fixture.rnd())
        val rosterAt0 = setOf(Fixture.hex(alice), Fixture.hex(carol), Fixture.hex(bob))
        assertTrue(StateMessage.openJson(bobSnap.json, rosterAt0, listId, 0, k0) is StateMessage.Opened.Ok)
        val carolOld = StateMessage.seal(carol, state, listId, 0, k0, null, now + 21, Fixture.rnd())

        // 4. Alice removes Carol and keeps the people Carol added (Bob).
        val aliceRoster = roster(listOf(welcomeC.add, welcomeB.add))
        val remaining = Roster.afterRemoval(aliceRoster, Fixture.hex(carol), keepAddedBy = true)!!
        assertEquals(setOf(Fixture.hex(alice), Fixture.hex(bob)), remaining.map { it.key }.toSet())
        val bundle = Bundle.make(alice, listId, 1, k1, remaining, emptyList(), now + 30, Fixture.rnd())

        // 5. Bob opens the bundle and is in the new list; Carol is not.
        val bobNew = Bundle.open(bundle, Fixture.hex(alice), listId, 0, bob)
        assertTrue(bobNew is Bundle.Opened.Member)
        assertTrue(k1.contentEquals((bobNew as Bundle.Opened.Member).key))
        assertEquals(Bundle.Opened.NotInList, Bundle.open(bundle, Fixture.hex(alice), listId, 0, carol))

        // 6. Bob writes with the new key; Alice's phone (now at epoch 1) accepts it.
        val rosterAt1 = remaining.map { it.key }.toSet()
        val bobNewSnap = StateMessage.seal(bob, state, listId, 1, k1, null, now + 40, Fixture.rnd())
        assertTrue(StateMessage.openJson(bobNewSnap.json, rosterAt1, listId, 1, k1) is StateMessage.Opened.Ok)

        // 7. Carol's later snapshot, written with the old key, is refused by a phone that has switched.
        val refused = StateMessage.openJson(carolOld.json, rosterAt1, listId, 1, k1)
        assertEquals(StateMessage.Reason.WrongD, (refused as StateMessage.Opened.Ignored).reason)
        // and her old event is still refused by the old phones' rules? Not needed: the epoch-0 key is gone from the switched phones.
        assertTrue(Nostr.verify(carolOld.event))
        assertEquals(Hex.encode(carol.publicKey), carolOld.event.pubkey)
    }
}
