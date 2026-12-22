package app.grocerylist.messages

import app.grocerylist.crypto.Crockford
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.Schnorr
import org.json.JSONObject
import java.nio.charset.StandardCharsets.UTF_8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MoveTest {
    private val e = Fixture.key(300)
    private val relays = listOf("nos.lol", "relay.damus.io")

    private fun entries(n: Int): List<Move.Entry> = (0 until n).map { i ->
        val creator = Fixture.key(1000 + i)
        Move.Entry(
            listId16 = Fixture.listId(creator, uniqueNonce(i)),
            member = Fixture.key(5000 + i).secret,
            key = ByteArray(32) { (it + i).toByte() },
            epoch = (i % 3).toLong(),
            creatorPub = creator.publicKey,
            nonce16 = uniqueNonce(i),
        )
    }

    /** Distinct for every i below 2^31 (Fixture.nonce repeats every 256). */
    private fun uniqueNonce(i: Int): ByteArray = ByteArray(16) { if (it < 4) (i ushr (8 * it)).toByte() else 9 }

    @Test
    fun sizesOfOneTenHundredOneEightyAndOneEightyEight() {
        for (n in listOf(1, 10, 100, 180, 188)) {
            val made = Move.make(e.publicKey, relays, entries(n), Fixture.NOW, Fixture.rnd(n.toLong()))
            println("MOVE_SIZE lists=$n events=${made.events.size} bytes=${made.sizes} fits=${made.fits}")
            assertTrue(made.fits)
            assertEquals(n, Move.open(made.events, e.secret, e.publicKey, made.code).let { (it as Move.Opened.Ok).entries.size })
        }
    }

    @Test
    fun eventsAreSplitByBytesAndByCount() {
        // 180 lists of this size do not fit one event: the split is by measured size.
        val made = Move.make(e.publicKey, relays, entries(180), Fixture.NOW, Fixture.rnd())
        assertTrue(made.events.size >= 2)
        assertTrue(made.sizes.all { it <= Limits.RELAY_BYTES })
        for (ev in made.events) assertTrue(Nostr.toJson(ev).toByteArray(UTF_8).size <= Limits.RELAY_BYTES)
        // never more than 180 lists in one event
        val many = Move.make(e.publicKey, relays, entries(400), Fixture.NOW, Fixture.rnd())
        assertTrue(many.fits)
        assertTrue(many.events.size >= 3)
    }

    @Test
    fun roundTripWithTypedCode() {
        val list = entries(3)
        val made = Move.make(e.publicKey, relays, list, Fixture.NOW, Fixture.rnd())
        val typed = made.code.lowercase().replace("-", " ")
        val opened = Move.open(made.events, e.secret, e.publicKey, typed) as Move.Opened.Ok
        assertEquals(relays, opened.relays)
        assertEquals(3, opened.entries.size)
        assertArrayEquals(list[1].key, opened.entries[1].key)
        assertEquals(list[1].epoch, opened.entries[1].epoch)
    }

    @Test
    fun eachEventJsonRoundTripsThroughText() {
        val made = Move.make(e.publicKey, relays, entries(2), Fixture.NOW, Fixture.rnd())
        val again = made.events.map { app.grocerylist.crypto.Nostr.fromJson(app.grocerylist.crypto.Nostr.toJson(it))!! }
        assertTrue(Move.open(again, e.secret, e.publicKey, made.code) is Move.Opened.Ok)
    }

    @Test
    fun wrongCodeNothingMoved() {
        val made = Move.make(e.publicKey, relays, entries(2), Fixture.NOW, Fixture.rnd())
        val wrong = Crockford.group(Crockford.encode80(ByteArray(10) { 1 }))
        assertEquals(Move.Reason.CodeMismatch, (Move.open(made.events, e.secret, e.publicKey, wrong) as Move.Opened.Ignored).reason)
    }

    @Test
    fun payloadForAnotherEphemeralKeyIsWrongD() {
        val made = Move.make(e.publicKey, relays, entries(2), Fixture.NOW, Fixture.rnd())
        val other = Fixture.key(301)
        assertEquals(Move.Reason.WrongD, (Move.open(made.events, other.secret, other.publicKey, made.code) as Move.Opened.Ignored).reason)
    }

    @Test
    fun aListWhoseIdIsNotItsCreatorsHashIsBadList() {
        val bad = entries(1).map { Move.Entry(Fixture.listId(Fixture.key(9)), it.member, it.key, it.epoch, it.creatorPub, it.nonce16) }
        val made = Move.make(e.publicKey, relays, bad, Fixture.NOW, Fixture.rnd())
        assertEquals(Move.Reason.BadList, (Move.open(made.events, e.secret, e.publicKey, made.code) as Move.Opened.Ignored).reason)
    }

    @Test
    fun aBigMoveNeedsAllItsEvents() {
        val list = entries(181)
        val made = Move.make(e.publicKey, relays, list, Fixture.NOW, Fixture.rnd())
        assertTrue(made.events.size >= 2)
        assertTrue(made.fits)
        val opened = Move.open(made.events, e.secret, e.publicKey, made.code) as Move.Opened.Ok
        assertEquals(181, opened.entries.size)
        assertEquals(Move.Reason.PartsMismatch, (Move.open(listOf(made.events[0]), e.secret, e.publicKey, made.code) as Move.Opened.Ignored).reason)
        assertEquals(Move.Reason.RepeatedAuthor, (Move.open(listOf(made.events[0], made.events[0]), e.secret, e.publicKey, made.code) as Move.Opened.Ignored).reason)
    }

    @Test
    fun keysAreBase64UrlWithoutPadding() {
        val made = Move.make(e.publicKey, relays, entries(1), Fixture.NOW, Fixture.rnd())
        val conv = Nip44.conversationKey(e.secret, Hex.decode(made.events[0].pubkey)!!)!!
        val plain = Nip44.decrypt(made.events[0].content, conv)!!
        val list = JSONObject(String(plain, UTF_8)).getJSONArray("lists").getJSONObject(0)
        for (f in listOf("member", "key", "creatorPub")) assertEquals(43, list.getString(f).length)
        assertEquals(22, list.getString("nonce").length)
        assertFalse(list.getString("key").contains("="))
    }

    @Test
    fun ackIsTheFirstEightBytesOfTheHashOfE() {
        val ack = Move.ack(e.publicKey)
        assertEquals(8, ack.size)
        assertEquals(Hex.encode(app.grocerylist.crypto.Hashing.sha256(e.publicKey)).substring(0, 16), Hex.encode(ack))
    }

    @Test
    fun codeIsOverEveryListAndTheMemberKeys() {
        val list = entries(2)
        val c1 = Move.code(e.publicKey, list)
        val c2 = Move.code(e.publicKey, list.reversed())
        assertEquals(c1, c2)
        assertTrue(Schnorr.publicKey(list[0].member).size == 32)
        assertTrue(c1 != Move.code(e.publicKey, listOf(list[0])))
    }

    /** A stranger's list: its own creator, member key and key, so its code is not the real one. */
    private fun forged(i: Int): List<Move.Entry> = listOf(
        Move.Entry(
            listId16 = Fixture.listId(Fixture.key(2000 + i), uniqueNonce(i)),
            member = Fixture.key(6000 + i).secret,
            key = ByteArray(32) { (it + 7 * i).toByte() },
            epoch = 0,
            creatorPub = Fixture.key(2000 + i).publicKey,
            nonce16 = uniqueNonce(i),
        ),
    )

    @Test
    fun twoForgedOnePartEventsAndTheRealOneOpenInEveryOrder() {
        val real = Move.make(e.publicKey, relays, entries(2), Fixture.NOW, Fixture.rnd(7))
        val f1 = Move.make(e.publicKey, relays, forged(1), Fixture.NOW, Fixture.rnd(8))
        val f2 = Move.make(e.publicKey, relays, forged(2), Fixture.NOW, Fixture.rnd(9))
        assertEquals(1, real.events.size)
        val all = listOf(real.events[0], f1.events[0], f2.events[0])
        val orders = listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))
        for (order in orders) {
            val opened = Move.open(order.map { all[it] }, e.secret, e.publicKey, real.code)
            assertTrue("order $order: $opened", opened is Move.Opened.Ok)
        }
    }
}
