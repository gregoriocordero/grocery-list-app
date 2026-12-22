package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClosedNoticeTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(4)
    private val nonce = Fixture.nonce(3)
    private val listId = Derive.listId(alice.publicKey, nonce)
    private val j = Fixture.joinKey(5)

    private fun open(e: NostrEvent, id: ByteArray = listId, joinKey: ByteArray = j) = ClosedNotice.open(e, id, joinKey)

    /** An event with any signer, nonce and list id in the AAD: what a forger can make with J. */
    private fun forged(signer: KeyPair, plainNonce: ByteArray, aadList: ByteArray, joinKey: ByteArray, d: String = Derive.dClosed(joinKey)): NostrEvent {
        val content = Base64Text.encode(Aead.seal(Derive.closedKey(joinKey), Aead.aad(aadList, 0, "closed"), plainNonce, Fixture.rnd()))
        return Nostr.sign(signer.secret, Fixture.NOW, GROCERY_KIND, listOf(listOf("d", d)), content, Fixture.rnd())
    }

    @Test
    fun theCreatorsNoticeIsAccepted() {
        val e = ClosedNotice.make(alice, nonce, j, Fixture.NOW, Fixture.rnd())
        assertEquals(ClosedNotice.Opened.Ok, open(e))
    }

    @Test
    fun aNoticeSignedByAnotherMemberIsIgnored() {
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.WrongCreator), open(forged(bob, nonce, listId, j)))
    }

    @Test
    fun aNoticeMadeByALinkHolderWithJIsIgnored() {
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.WrongCreator), open(forged(carol, nonce, listId, j)))
    }

    @Test
    fun aNoticeWithAWrongNonceIsIgnored() {
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.WrongCreator), open(forged(alice, Fixture.nonce(9), listId, j)))
    }

    @Test
    fun aNoticeForAnotherListIsIgnored() {
        val other = ClosedNotice.make(alice, Fixture.nonce(8), j, Fixture.NOW, Fixture.rnd())
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.Undecryptable), open(other))
    }

    @Test
    fun aNoticeWithAWrongDTagIsIgnored() {
        val e = forged(alice, nonce, listId, j, d = Derive.dClosed(Fixture.joinKey(6)))
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.WrongD), open(e))
    }

    @Test
    fun aNoticeThatIsNotSignedAsItSaysIsIgnored() {
        val e = ClosedNotice.make(alice, nonce, j, Fixture.NOW, Fixture.rnd())
        val tampered = e.copy(content = e.content.dropLast(2) + "AA")
        assertEquals(ClosedNotice.Opened.Ignored(ClosedNotice.Reason.BadSignature), open(tampered))
    }
}
