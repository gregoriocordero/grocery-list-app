package app.grocerylist.sync

import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.SecretKey
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import java.io.File

/** Clock of the attack tests: one fixed instant, so that expiry and created_at checks are deterministic. */
const val ATTACK_NOW = 1_800_000_000L

/** A phone that is not a member of the test list yet, on the test relays. */
internal fun Cluster.freshPhone(root: File, relays: FakeRelays, n: Int): Phone {
    val bytes = secretOf(n)
    return Phone(keyOf(bytes), bytes, File(root, "phone$n").apply { mkdirs() }, Cluster.ctx(), relays, { ATTACK_NOW }, rnd)
}

/** The member key a joining phone made for its pending join of [listId]. */
internal fun Phone.pendingKeyPair(listId: String): KeyPair {
    val member = (keys.load() as KeyFile.Load.Ok).data.joins.getValue(listId).member
    val sk = SecretKey.fromBytes(member)!!
    return KeyPair(sk, Schnorr.publicKey(sk))
}
