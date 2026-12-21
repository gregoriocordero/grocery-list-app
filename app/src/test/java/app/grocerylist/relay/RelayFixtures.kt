package app.grocerylist.relay

import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey

/** Synthetic events for the relay tests. Keys are random per call unless passed in. */
internal object Fx {
    fun key(): SecretKey = Schnorr.generate().secret

    fun now(): Long = System.currentTimeMillis() / 1000

    fun event(
        secret: SecretKey = key(),
        createdAt: Long = now(),
        kind: Int = GROCERY_KIND,
        d: String? = "list",
        content: String = "x",
    ): NostrEvent {
        val tags = if (d == null) emptyList() else listOf(listOf("d", d))
        return Nostr.sign(secret, createdAt, kind, tags, content)
    }

    private val secretForPaging: SecretKey by lazy { key() }

    /** Regular event for paging tests, signed once per index and reused by every test. */
    private val paged = HashMap<Int, NostrEvent>()

    @Synchronized
    fun pagedEvent(i: Int): NostrEvent = paged.getOrPut(i) {
        event(secretForPaging, createdAt = now() - 1000 - i / 3, kind = 2931, d = null, content = "e$i")
    }

    /** An event whose canonical JSON is exactly [bytes] long (ASCII content). */
    fun eventOfBytes(bytes: Int, secret: SecretKey = key(), createdAt: Long = now()): NostrEvent {
        val base = Nostr.toJson(event(secret, createdAt, content = "")).toByteArray(Charsets.UTF_8).size
        return event(secret, createdAt, content = "a".repeat(bytes - base))
    }
}
