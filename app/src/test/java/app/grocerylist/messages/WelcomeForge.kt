package app.grocerylist.messages

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom

/** A Welcome built by hand, for the tests of the refusal rules: no checks are made. */
internal fun Welcome.forge(approver: KeyPair, joinerPub: ByteArray, joinKey: ByteArray, plain: String, createdAt: Long, random: SecureRandom): NostrEvent {
    val conv = Nip44.conversationKey(approver.secret, joinerPub) ?: throw IllegalArgumentException("joiner")
    return Nostr.sign(
        approver.secret, createdAt, GROCERY_KIND,
        listOf(listOf("d", Derive.dWelcome(joinKey, joinerPub))), Nip44.encrypt(plain.toByteArray(UTF_8), conv, random), random,
    )
}
