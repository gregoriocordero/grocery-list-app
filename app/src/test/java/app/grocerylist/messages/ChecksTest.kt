package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.ListCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets.UTF_8

/** Checks of B1a-B4 that no other test covered: each refusal and a valid control beside it. */
@RunWith(RobolectricTestRunner::class)
class ChecksTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(3)
    private val eph = Fixture.key(60)
    private val nonce = ByteArray(16) { 7 }
    private val listId = Fixture.listId(alice, nonce)
    private val token = Derive.listIdToken(listId)
    private val j = Fixture.joinKey(9)
    private val k0 = ByteArray(32) { 11 }
    private val k1 = ByteArray(32) { 12 }
    private val roster = setOf(Fixture.hex(alice), Fixture.hex(bob))

    private fun rnd() = Fixture.rnd()

    private fun signed(author: KeyPair, tags: List<List<String>>, content: String) =
        Nostr.sign(author.secret, Fixture.NOW, GROCERY_KIND, tags, content, rnd())

    private fun addOf(approver: KeyPair, member: KeyPair, name: String, inv: Int): AddRecord {
        val sig = Derive.addSignature(approver.secret, listId, 0, member.publicKey, Fixture.inv(inv), name, rnd())
        return AddRecord(Fixture.hex(member), name, Fixture.hex(approver), Hex.encode(sig), Fixture.inv(inv))
    }

    // ---- Welcome (point 5): approver is the author, own add belongs to the joiner, relay hosts

    private fun welcomeWith(eventSigner: KeyPair, add: AddRecord, relays: List<String>): Welcome.Opened {
        val plain = JSONObject().put("purpose", "welcome").put("listId", token).put("epoch", 0)
            .put("key", Hex.encode(k0)).put("creatorPub", Fixture.hex(alice)).put("nonce", Base64Text.encodeUrl(nonce))
            .put("bundle", JSONObject.NULL).put("chain", JSONArray())
            .put("add", JSONArray(listOf(add.member, add.name, add.approver, add.signature, add.invitation)))
            .put("relays", JSONArray(relays)).toString()
        return Welcome.open(Welcome.forge(eventSigner, bob.publicKey, j, plain, Fixture.NOW, rnd()), j, listId, bob)
    }

    private fun reason(o: Welcome.Opened): Welcome.Reason? = (o as? Welcome.Opened.Ignored)?.reason

    @Test
    fun welcomeChecks() {
        assertTrue(welcomeWith(alice, addOf(alice, bob, "Bob", 1), listOf("nos.lol")) is Welcome.Opened.Ok)
        // the approver named in the add is not the author of the event
        assertEquals(Welcome.Reason.BadAdd, reason(welcomeWith(alice, addOf(bob, bob, "Bob", 1), listOf("nos.lol"))))
        // the add is for someone else, not for the joiner
        assertEquals(Welcome.Reason.BadAdd, reason(welcomeWith(alice, addOf(alice, carol, "Cy", 2), listOf("nos.lol"))))
        // relay hosts are checked
        assertEquals(Welcome.Reason.BadRelays, reason(welcomeWith(alice, addOf(alice, bob, "Bob", 3), listOf("not a host!"))))
    }

    // ---- StateMessage (point 5): flag byte

    @Test
    fun stateFlagByte() {
        fun withFlag(flag: Byte): StateMessage.Opened {
            val body = byteArrayOf(flag) + ListCodec.encode(Fixture.state(listId, alice))
            val content = Base64Text.encode(Aead.seal(k0, Aead.aad(listId, 0, "state"), StateMessage.gzip(body), rnd()))
            return StateMessage.open(signed(bob, listOf(listOf("d", Derive.dState(k0))), content), roster, listId, 0, k0)
        }
        assertTrue(withFlag(0) is StateMessage.Opened.Ok)
        assertEquals(StateMessage.Reason.Malformed, (withFlag(2) as StateMessage.Opened.Ignored).reason)
    }

    // ---- Bundle (point 5 and 3): version, list id and epoch in the wrap, names, creator in the roster

    private fun row(key: KeyPair, name: String?, addedBy: KeyPair?) =
        JSONArray(listOf(Fixture.hex(key), name ?: JSONObject.NULL, addedBy?.let { Fixture.hex(it) } ?: JSONObject.NULL))

    /** A bundle for epoch 1 by hand: [wrapToken] and [wrapEpoch] go into the wrap to bob. */
    private fun handBundle(rows: JSONArray, wrapToken: String = token, wrapEpoch: Long = 1, version: Long = 1): NostrEvent {
        val blob = Aead.seal(k1, Aead.aad(listId, 1, "roster"), rows.toString().toByteArray(UTF_8), rnd())
        val plain = JSONObject().put("purpose", "epoch").put("listId", wrapToken).put("epoch", wrapEpoch)
            .put("key", Hex.encode(k1)).toString()
        val wrap = Nip44.encrypt(plain.toByteArray(UTF_8), Nip44.conversationKey(alice.secret, bob.publicKey)!!, rnd())
        val content = JSONObject().put("v", version).put("epoch", 1).put("roster", Base64Text.encode(blob))
            .put("wraps", JSONArray(listOf(wrap))).put("cancelled", JSONArray()).toString()
        return signed(alice, listOf(listOf("d", Derive.dBundle(listId))), content)
    }

    private fun openAsBob(event: NostrEvent) = Bundle.open(event, Fixture.hex(alice), listId, 0, bob)

    @Test
    fun bundleChecks() {
        val good = JSONArray(listOf(row(alice, "Ana", null), row(bob, "Bob", alice)))
        assertTrue(openAsBob(handBundle(good)) is Bundle.Opened.Member)
        // the wrap names another list, or another epoch: no key for bob
        assertTrue(openAsBob(handBundle(good, wrapToken = Derive.listIdToken(Fixture.listId(alice, ByteArray(16) { 9 })))) is Bundle.Opened.NotInList)
        assertTrue(openAsBob(handBundle(good, wrapEpoch = 2)) is Bundle.Opened.NotInList)
        // version
        assertEquals(Bundle.Reason.Malformed, (openAsBob(handBundle(good, version = 2)) as Bundle.Opened.Ignored).reason)
    }

    @Test
    fun bundleRosterNamesAndCreator() {
        fun read(rows: JSONArray) = Bundle.rosterWithKey(handBundle(rows), Fixture.hex(alice), listId, 1, k1)
        assertTrue(read(JSONArray(listOf(row(alice, "Ana", null), row(bob, "Bob", alice)))) is Bundle.RosterRead.Ok)
        // a name with a control character is refused, as JoinRequest.cleanName refuses it
        assertTrue(read(JSONArray(listOf(row(alice, "Ana", null), row(bob, "Bo\u0001b", alice)))) is Bundle.RosterRead.Ignored)
        // a name over 40 code points
        assertTrue(read(JSONArray(listOf(row(alice, "Ana", null), row(bob, "x".repeat(41), alice)))) is Bundle.RosterRead.Ignored)
        // the creator must be in the roster
        assertTrue(read(JSONArray(listOf(row(bob, "Bob", alice)))) is Bundle.RosterRead.Ignored)
        // no member limit on reading: nine members are read
        val nine = (0..8).map { i -> row(Fixture.key(20 + i), "P$i", alice) } + row(alice, "Ana", null)
        assertTrue(read(JSONArray(nine)) is Bundle.RosterRead.Ok)
    }

    // ---- Move (point 5): relays agree, no duplicate list, part count

    private fun movePart(signer: KeyPair, part: Long, parts: Long, relays: List<String>, lists: JSONArray): NostrEvent {
        val plain = JSONObject().put("purpose", "move").put("part", part).put("parts", parts)
            .put("relays", JSONArray(relays)).put("lists", lists).toString().toByteArray(UTF_8)
        val conv = Nip44.conversationKey(signer.secret, eph.publicKey)!!
        return signed(signer, listOf(listOf("d", Derive.dMove(eph.publicKey))), Nip44.encrypt(plain, conv, rnd()))
    }

    private fun listRow() = JSONArray(listOf(JSONObject()
        .put("listId", token).put("member", Base64Text.encodeUrl(bob.secret.bytes())).put("key", Base64Text.encodeUrl(k0))
        .put("epoch", 0).put("creatorPub", Base64Text.encodeUrl(alice.publicKey)).put("nonce", Base64Text.encodeUrl(nonce))))

    private fun openMove(events: List<NostrEvent>) = Move.open(events, eph.secret, eph.publicKey, "AAAAAAAAAAAAAAAA")

    private fun moveReason(o: Move.Opened) = (o as? Move.Opened.Ignored)?.reason

    @Test
    fun moveChecks() {
        val empty = JSONArray()
        // relays differ between parts
        assertEquals(Move.Reason.PartsMismatch, moveReason(openMove(listOf(
            movePart(alice, 1, 2, listOf("nos.lol"), empty), movePart(carol, 2, 2, listOf("relay.damus.io"), empty)))))
        // the same list in two parts
        assertEquals(Move.Reason.DuplicateList, moveReason(openMove(listOf(
            movePart(alice, 1, 2, listOf("nos.lol"), listRow()), movePart(carol, 2, 2, listOf("nos.lol"), listRow())))))
        // the part count is not the number of events
        assertEquals(Move.Reason.PartsMismatch, moveReason(openMove(listOf(
            movePart(alice, 1, 3, listOf("nos.lol"), empty), movePart(carol, 2, 3, listOf("nos.lol"), empty)))))
        // 4294967297 is not 1 (point 4)
        assertEquals(Move.Reason.PartsMismatch, moveReason(openMove(listOf(movePart(alice, 1, 4294967297L, listOf("nos.lol"), empty)))))
    }

    // ---- KeyFile (point 5 and 2): version; old keys and a removed list leave the file

    private fun data() = KeyData(mapOf(token to ListKeys(bob.secret.bytes(), 1, mapOf(0L to k0, 1L to k1))), null, emptyMap())

    @Test
    fun keyFileVersion() {
        val text = String(KeyFile.encode(data()), UTF_8).replace("{\"v\":1", "{\"v\":2")
        assertTrue(KeyFile({ text.toByteArray(UTF_8) }, {}).load() is KeyFile.Load.Damaged)
        assertTrue(KeyFile({ KeyFile.encode(data()) }, {}).load() is KeyFile.Load.Ok)
    }

    @Test
    fun dropEpochsBeforeRemovesOldKeysFromTheFile() {
        var stored: ByteArray? = KeyFile.encode(data())
        val file = KeyFile(read = { stored }, write = { stored = it })
        file.dropEpochsBefore(token, 1)
        val text = String(stored!!, UTF_8)
        assertTrue(!text.contains(Hex.encode(k0)))
        assertTrue(text.contains(Hex.encode(k1)))
    }

    @Test
    fun removeTakesTheListOutOfTheFile() {
        var stored: ByteArray? = KeyFile.encode(data())
        val file = KeyFile(read = { stored }, write = { stored = it })
        file.remove(token)
        val text = String(stored!!, UTF_8)
        assertTrue(!text.contains(Hex.encode(k0)) && !text.contains(Hex.encode(k1)) && !text.contains(token))
    }
}
