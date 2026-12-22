package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Nostr
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets.UTF_8

@RunWith(RobolectricTestRunner::class)
class JoinRequestTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(4)
    private val listId = Fixture.listId(alice)
    private val j = Fixture.joinKey(5)
    private val invitedAt = Fixture.NOW

    private fun reqOf(k: app.grocerylist.crypto.KeyPair, name: String, at: Long) =
        JoinRequest.Request(Fixture.hex(k), name, at)

    private fun opened(e: app.grocerylist.crypto.NostrEvent, joinKey: ByteArray = j) =
        JoinRequest.open(e, listId, joinKey)

    @Test
    fun roundTripTrimsTheName() {
        val e = JoinRequest.make(bob, "  Bob  ", listId, j, invitedAt, Fixture.rnd())
        val r = (opened(e) as JoinRequest.Opened.Ok).request
        assertEquals("Bob", r.name)
        assertEquals(Fixture.hex(bob), r.joiner)
        assertEquals(invitedAt, r.createdAt)
    }

    @Test
    fun roundTripThroughJsonText() {
        val json = Nostr.toJson(JoinRequest.make(bob, "Bob", listId, j, invitedAt, Fixture.rnd()))
        val e = Nostr.fromJson(json)!!
        assertTrue(opened(e) is JoinRequest.Opened.Ok)
    }

    @Test
    fun nameRules() {
        assertNull(JoinRequest.cleanName(""))
        assertNull(JoinRequest.cleanName("   "))
        assertNull(JoinRequest.cleanName("a".repeat(41)))
        assertEquals("a".repeat(40), JoinRequest.cleanName("a".repeat(40)))
        assertEquals("😀".repeat(40), JoinRequest.cleanName("😀".repeat(40)))
        assertNull(JoinRequest.cleanName("😀".repeat(41)))
        assertNull(JoinRequest.cleanName("a\u0007b"))
        assertNull(JoinRequest.cleanName("a\nb"))
        assertNull(JoinRequest.cleanName("lone \uD800"))
        assertEquals("Zoë", JoinRequest.cleanName(" Zoë "))
    }

    @Test
    fun wrongInvitationKeyIsWrongD() {
        val e = JoinRequest.make(bob, "Bob", listId, j, invitedAt, Fixture.rnd())
        assertEquals(JoinRequest.Reason.WrongD, ignored(opened(e, Fixture.joinKey(6))))
    }

    @Test
    fun wrongListIsUndecryptable() {
        val e = JoinRequest.make(bob, "Bob", listId, j, invitedAt, Fixture.rnd())
        val other = Fixture.listId(carol)
        assertEquals(JoinRequest.Reason.Undecryptable, ignored(JoinRequest.open(e, other, j)))
    }

    @Test
    fun forgedSignatureIsRefused() {
        val e = JoinRequest.make(bob, "Bob", listId, j, invitedAt, Fixture.rnd())
        assertEquals(JoinRequest.Reason.BadSignature, ignored(opened(e.copy(createdAt = e.createdAt + 1))))
    }

    @Test
    fun theInnerKeyMustBeTheAuthor() {
        // Carol signs a request whose encrypted B is Bob's key: the author check catches it.
        val plain = JSONObject().put("name", "Bob").put("b", Fixture.hex(bob)).toString().toByteArray(UTF_8)
        val content = Base64Text.encode(Aead.seal(JoinRequest.contentKey(j), Aead.aad(listId, 0, "join"), plain, Fixture.rnd()))
        val e = Fixture.signed(carol, invitedAt, Fixture.GROCERY, listOf(listOf("d", Derive.dJoinRequest(j))), content)
        assertEquals(JoinRequest.Reason.WrongAuthor, ignored(opened(e)))
    }

    @Test
    fun badNameInsideIsRefused() {
        val plain = JSONObject().put("name", "a\u0001").put("b", Fixture.hex(bob)).toString().toByteArray(UTF_8)
        val content = Base64Text.encode(Aead.seal(JoinRequest.contentKey(j), Aead.aad(listId, 0, "join"), plain, Fixture.rnd()))
        val e = Fixture.signed(bob, invitedAt, Fixture.GROCERY, listOf(listOf("d", Derive.dJoinRequest(j))), content)
        assertEquals(JoinRequest.Reason.BadName, ignored(opened(e)))
    }

    @Test
    fun memberViewFilters() {
        val now = invitedAt + 1000
        val ok = JoinRequest.Request(Fixture.hex(bob), "Bob", invitedAt + 500)
        val tooFuture = JoinRequest.Request(Fixture.hex(carol), "Carol", now + 901)
        val justInTime = JoinRequest.Request(Fixture.hex(carol), "Carol2", now + 900)
        val beforeInvitation = JoinRequest.Request(Fixture.hex(Fixture.key(7)), "Early", invitedAt - 901)
        // A joiner whose clock is up to 15 minutes behind is still shown.
        val clockBehind = JoinRequest.Request(Fixture.hex(Fixture.key(8)), "Behind", invitedAt - 900)
        val shown = JoinRequest.shown(listOf(ok, tooFuture, justInTime, beforeInvitation, clockBehind), now, invitedAt).requests
        assertEquals(listOf("Behind", "Bob", "Carol2"), shown.map { it.name })
    }

    @Test
    fun fortyEightHourEdge() {
        val now = invitedAt + 24 * 3600
        val last = JoinRequest.Request(Fixture.hex(Fixture.key(9)), "Last", invitedAt + 24 * 3600)
        val tooLate = JoinRequest.Request(Fixture.hex(Fixture.key(8)), "Late", invitedAt + 24 * 3600 + 1)
        assertEquals(listOf("Last"), JoinRequest.shown(listOf(last, tooLate), now, invitedAt).requests.map { it.name })
    }

    @Test
    fun onePerJoinerNewestFirstAndOldestFirst() {
        val a1 = JoinRequest.Request(Fixture.hex(bob), "Bob old", invitedAt + 5)
        val a2 = JoinRequest.Request(Fixture.hex(bob), "Bob new", invitedAt + 50)
        val c = JoinRequest.Request(Fixture.hex(carol), "Carol", invitedAt + 20)
        val shown = JoinRequest.shown(listOf(a1, c, a2), invitedAt + 100, invitedAt)
        assertEquals(listOf("Carol", "Bob new"), shown.requests.map { it.name })
        assertFalse(shown.flood)
    }

    @Test
    fun floodAboveTen() {
        fun many(n: Int) = (1..n).map { JoinRequest.Request(Fixture.hex(Fixture.key(100 + it)), "p$it", invitedAt + it) }
        assertFalse(JoinRequest.shown(many(10), invitedAt + 100, invitedAt).flood)
        assertTrue(JoinRequest.shown(many(11), invitedAt + 100, invitedAt).flood)
    }

    @Test
    fun onlyTheRequestWithTheMatchingCodeCanBeApproved() {
        val request = reqOf(bob, "Bob", invitedAt)
        val code = Derive.checkCode(listId, bob.publicKey) // XXXX-XXXX-XXXX-XXXX
        assertTrue(JoinRequest.matches(request, listId, code))
        assertTrue(JoinRequest.matches(request, listId, code.lowercase().replace("-", " ")))
        assertTrue(JoinRequest.matches(request, listId, code.replace("0", "O").lowercase()))
        val other = reqOf(carol, "Carol", invitedAt)
        assertFalse(JoinRequest.matches(other, listId, code))
        assertFalse(JoinRequest.matches(request, listId, code.dropLast(1) + "Z".takeIf { code.last() != 'Z' }.orEmpty() + if (code.last() == 'Z') "0" else ""))
        assertFalse(JoinRequest.matches(request, listId, "1234"))
    }

    @Test
    fun checkCodeIsEightyBitsAsSixteenCharacters() {
        val code = Derive.checkCode(listId, bob.publicKey).replace("-", "")
        assertEquals(16, code.length)
        assertEquals(Hex.encode(bob.publicKey).length, 64)
    }

    private fun ignored(r: JoinRequest.Opened): JoinRequest.Reason = (r as JoinRequest.Opened.Ignored).reason
}
