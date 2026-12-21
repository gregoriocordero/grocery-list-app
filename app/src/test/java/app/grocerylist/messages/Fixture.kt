package app.grocerylist.messages

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.shared.Field
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import java.security.SecureRandom

/** Invented data only. Keys come from small seeds; randomness is a seeded SHA1PRNG. */
object Fixture {
    const val NOW = 1_800_000_000L
    const val GROCERY = 33217

    fun key(n: Int): KeyPair {
        val b = ByteArray(32) { ((n * 97 + it * 13 + 5) and 0xff).toByte() }
        b[0] = 0
        val sk = SecretKey.fromBytes(b)!!
        return KeyPair(sk, Schnorr.publicKey(sk))
    }

    fun rnd(seed: Long = 1): SecureRandom = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }

    fun hex(k: KeyPair): String = Hex.encode(k.publicKey)

    fun listId(creator: KeyPair, nonce: ByteArray = ByteArray(16) { 7 }): ByteArray = Derive.listId(creator.publicKey, nonce)

    fun nonce(seed: Int): ByteArray = ByteArray(16) { (seed + it * 3).toByte() }

    /** A valid 8-character invitation id. */
    fun inv(n: Int): String = "NVT0000" + ('0' + n)

    fun joinKey(n: Int): ByteArray = ByteArray(16) { (n * 11 + it).toByte() }

    fun state(listId16: ByteArray, creator: KeyPair, hi: Long = 5, relays: Set<String> = setOf("nos.lol")): ListState = ListState(
        id = Derive.listIdToken(listId16),
        hi = hi,
        name = Field(Stamp(1, hex(creator)), "Weekly"),
        creatorName = Field(Stamp(2, hex(creator)), "Ana"),
        categories = emptyMap(),
        items = emptyMap(),
        deletedItems = emptySet(),
        adds = emptySet(),
        invitations = emptyMap(),
        relays = relays,
    )

    /** A signed event, for building forged or odd test input. */
    fun signed(author: KeyPair, createdAt: Long, kind: Int, tags: List<List<String>>, content: String, random: SecureRandom = rnd()): NostrEvent =
        Nostr.sign(author.secret, createdAt, kind, tags, content, random)
}
