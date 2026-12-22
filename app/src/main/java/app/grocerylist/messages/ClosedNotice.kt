package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import java.security.SecureRandom

/**
 * The closed notice: the creator's signed event that tells a joiner an invitation is
 * closed. Plaintext: the 16-byte nonce of the list, under HMAC(J, "closed-key"), AAD listId16 || epoch 0 || "closed".
 * Only the creator can make one: the joiner checks that SHA-256("grocery/v1" || author || nonce) is the list id.
 */
object ClosedNotice {
    enum class Reason { BadSignature, WrongKind, WrongD, Undecryptable, Malformed, WrongCreator }

    sealed interface Opened {
        data object Ok : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /** The creator's side. The list id is derived from the creator's key and [nonce16]. */
    fun make(creator: KeyPair, nonce16: ByteArray, joinKey: ByteArray, createdAt: Long, random: SecureRandom = SecureRandom()): NostrEvent {
        val listId16 = Derive.listId(creator.publicKey, nonce16)
        val content = Base64Text.encode(
            Aead.seal(Derive.closedKey(joinKey), Aead.aad(listId16, 0, "closed"), nonce16, random),
        )
        return Nostr.sign(
            creator.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dClosed(joinKey))), content, random,
        )
    }

    /** Checks in order: signature, kind, d tag, decryption (the list id is in the AAD), the author is the creator. */
    fun open(event: NostrEvent, listId16: ByteArray, joinKey: ByteArray): Opened {
        if (!Nostr.verify(event)) return Opened.Ignored(Reason.BadSignature)
        if (event.kind != GROCERY_KIND) return Opened.Ignored(Reason.WrongKind)
        val d = event.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != Derive.dClosed(joinKey)) return Opened.Ignored(Reason.WrongD)
        val author = Hex.decode(event.pubkey) ?: return Opened.Ignored(Reason.Malformed)
        val blob = Base64Text.decode(event.content) ?: return Opened.Ignored(Reason.Malformed)
        val nonce = Aead.open(Derive.closedKey(joinKey), Aead.aad(listId16, 0, "closed"), blob)
            ?: return Opened.Ignored(Reason.Undecryptable)
        if (nonce.size != 16 || !Derive.listId(author, nonce).contentEquals(listId16)) return Opened.Ignored(Reason.WrongCreator)
        return Opened.Ok
    }
}
