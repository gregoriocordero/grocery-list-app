package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.Decoded
import app.grocerylist.shared.ListState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A member's snapshot (B1a, B6): gzip, then AES-GCM with purpose "state", in a signed event. */
object StateMessage {
    /** The event as built, with its JSON and the measured size of that JSON in bytes. */
    class Sealed(val event: NostrEvent, val json: String, val size: Int)

    enum class Reason { BadSignature, WrongKind, WrongD, NotInRoster, Undecryptable, TooLarge, Malformed, WrongList }

    sealed interface Opened {
        data class Ok(val state: ListState, val movedAck: ByteArray?) : Opened
        /** A counter, hi, tally or number above 2^53 (M1). The author is named on the page. */
        data class ImpossibleCounter(val author: String) : Opened
        data class NewerVersion(val version: Long) : Opened
        data class Ignored(val reason: Reason) : Opened
    }

    /** movedAck is 8 bytes or null. The event is signed by [author]; its d tag is HMAC(key, "inbox"). */
    fun seal(
        author: KeyPair,
        state: ListState,
        listId16: ByteArray,
        epoch: Long,
        key: ByteArray,
        movedAck: ByteArray?,
        createdAt: Long,
        random: SecureRandom = SecureRandom(),
    ): Sealed {
        require(state.id == Derive.listIdToken(listId16)) { "state id is not this list" }
        require(movedAck == null || movedAck.size == 8)
        val body = byteArrayOf(if (movedAck == null) 0 else 1) + (movedAck ?: ByteArray(0)) + ListCodec.encode(state)
        val content = Base64Text.encode(Aead.seal(key, Aead.aad(listId16, epoch, "state"), gzip(body), random))
        val event = Nostr.sign(
            author.secret, createdAt, GROCERY_KIND, listOf(listOf("d", Derive.dState(key))), content, random,
        )
        val json = Nostr.toJson(event)
        return Sealed(event, json, json.toByteArray(UTF_8).size)
    }

    /** Reads the JSON text of an event first; anything that is not an event is Malformed. */
    fun openJson(text: String, roster: Set<String>, listId16: ByteArray, epoch: Long, key: ByteArray): Opened {
        val event = Nostr.fromJson(text) ?: return Opened.Ignored(Reason.Malformed)
        return open(event, roster, listId16, epoch, key)
    }

    /** The checks of B1a, in this order. Never throws. */
    fun open(event: NostrEvent, roster: Set<String>, listId16: ByteArray, epoch: Long, key: ByteArray): Opened {
        if (!Nostr.verify(event)) return Opened.Ignored(Reason.BadSignature)
        if (event.kind != GROCERY_KIND) return Opened.Ignored(Reason.WrongKind)
        val d = event.tags.filter { it.firstOrNull() == "d" }
        if (d.size != 1 || d[0].size != 2 || d[0][1] != Derive.dState(key)) return Opened.Ignored(Reason.WrongD)
        if (event.pubkey !in roster) return Opened.Ignored(Reason.NotInRoster)
        val blob = Base64Text.decode(event.content) ?: return Opened.Ignored(Reason.Malformed)
        val gz = Aead.open(key, Aead.aad(listId16, epoch, "state"), blob)
            ?: return Opened.Ignored(Reason.Undecryptable)
        val body = when (val u = gunzip(gz)) {
            is Unpacked.Bytes -> u.bytes
            Unpacked.Big -> return Opened.Ignored(Reason.TooLarge)
            Unpacked.Broken -> return Opened.Ignored(Reason.Malformed)
        }
        if (body.isEmpty() || (body[0] != 0.toByte() && body[0] != 1.toByte())) return Opened.Ignored(Reason.Malformed)
        val ackSize = if (body[0] == 1.toByte()) 8 else 0
        if (body.size < 1 + ackSize) return Opened.Ignored(Reason.Malformed)
        val ack = if (ackSize == 8) body.copyOfRange(1, 9) else null
        return when (val d2 = ListCodec.decode(body.copyOfRange(1 + ackSize, body.size))) {
            is Decoded.Ok ->
                if (d2.state.id != Derive.listIdToken(listId16)) Opened.Ignored(Reason.WrongList)
                else Opened.Ok(d2.state, ack)
            is Decoded.ImpossibleCounter -> Opened.ImpossibleCounter(event.pubkey)
            is Decoded.NewerVersion -> Opened.NewerVersion(d2.version)
            is Decoded.Malformed -> Opened.Ignored(Reason.Malformed)
        }
    }

    /** gzip with no file name and no time stamp: the header's MTIME is 0 (Java writes 0). */
    internal fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private sealed interface Unpacked {
        class Bytes(val bytes: ByteArray) : Unpacked
        data object Big : Unpacked
        data object Broken : Unpacked
    }

    /** Stops at MAX_UNPACKED bytes: a gzip bomb costs at most one buffer over the limit. */
    private fun gunzip(gz: ByteArray): Unpacked = try {
        GZIPInputStream(ByteArrayInputStream(gz)).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var result: Unpacked? = null
            while (result == null) {
                val n = input.read(buf)
                if (n < 0) {
                    result = Unpacked.Bytes(out.toByteArray())
                } else if (out.size() + n > Limits.MAX_UNPACKED) {
                    result = Unpacked.Big
                } else {
                    out.write(buf, 0, n)
                }
            }
            result
        }
    } catch (e: IOException) {
        Unpacked.Broken
    }
}
