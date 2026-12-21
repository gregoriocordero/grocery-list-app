package app.grocerylist.crypto

import org.bouncycastle.crypto.engines.ChaCha7539Engine
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import java.security.SecureRandom

/**
 * NIP-44 version 2. Plaintext and output are bytes; the caller does the UTF-8.
 * [decrypt] returns null for every failure, and checks the MAC in constant time before it decrypts.
 */
object Nip44 {
    private const val VERSION: Byte = 2

    /**
     * 65535 bytes, as in the official vector file (README: max_plaintext_size 65535, invalid lengths 65536 and up).
     * The current NIP text allows more with a 6-byte prefix; this app never sends that much.
     */
    const val MAX_PLAINTEXT = 65535

    private const val MIN_PAYLOAD_CHARS = 132
    private const val MAX_PAYLOAD_CHARS = 87472
    private const val MIN_DATA_BYTES = 99

    /** Conversation key: HKDF-extract with salt "nip44-v2" over the shared x coordinate. Null for an invalid peer key. */
    fun conversationKey(secret: SecretKey, peerX: ByteArray): ByteArray? =
        Ecdh.sharedX(secret, peerX)?.let { Hashing.hkdfExtract("nip44-v2".toByteArray(Charsets.UTF_8), it) }

    fun encrypt(plain: ByteArray, conversationKey: ByteArray, random: SecureRandom = SecureRandom()): String {
        val nonce = ByteArray(32).also { random.nextBytes(it) }
        return encryptWithNonce(plain, conversationKey, nonce)
    }

    internal fun encryptWithNonce(plain: ByteArray, conversationKey: ByteArray, nonce: ByteArray): String {
        require(conversationKey.size == 32 && nonce.size == 32)
        require(plain.size in 1..MAX_PLAINTEXT) { "plaintext length" }
        val k = messageKeys(conversationKey, nonce)
        val ct = chacha(k, pad(plain))
        val mac = Hashing.hmac(k.hmacKey, nonce, ct)
        return Base64Text.encode(byteArrayOf(VERSION) + nonce + ct + mac)
    }

    fun decrypt(payload: String, conversationKey: ByteArray): ByteArray? {
        if (conversationKey.size != 32 || payload.length < MIN_PAYLOAD_CHARS || payload.length > MAX_PAYLOAD_CHARS) return null
        val data = Base64Text.decode(payload) ?: return null
        if (data.size < MIN_DATA_BYTES || data[0] != VERSION) return null
        val nonce = data.copyOfRange(1, 33)
        val ct = data.copyOfRange(33, data.size - 32)
        val mac = data.copyOfRange(data.size - 32, data.size)
        val k = messageKeys(conversationKey, nonce)
        if (!Hashing.constantTimeEquals(Hashing.hmac(k.hmacKey, nonce, ct), mac)) return null
        val padded = chacha(k, ct)
        val len = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        if (len < 1 || len > MAX_PLAINTEXT) return null
        if (padded.size != 2 + paddedLength(len)) return null
        return padded.copyOfRange(2, 2 + len)
    }

    /** calc_padded_len of NIP-44. */
    internal fun paddedLength(unpadded: Int): Int {
        if (unpadded <= 32) return 32
        val nextPower = 1 shl (32 - Integer.numberOfLeadingZeros(unpadded - 1))
        val chunk = if (nextPower <= 256) 32 else nextPower / 8
        return chunk * ((unpadded - 1) / chunk + 1)
    }

    internal class MessageKeys(val chachaKey: ByteArray, val chachaNonce: ByteArray, val hmacKey: ByteArray)

    internal fun messageKeys(conversationKey: ByteArray, nonce: ByteArray): MessageKeys {
        val okm = Hashing.hkdfExpand(conversationKey, nonce, 76)
        return MessageKeys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 44), okm.copyOfRange(44, 76))
    }

    private fun pad(plain: ByteArray): ByteArray {
        val n = plain.size
        val out = ByteArray(2 + paddedLength(n))
        out[0] = (n shr 8).toByte()
        out[1] = n.toByte()
        plain.copyInto(out, 2)
        return out
    }

    /** ChaCha20 (RFC 8439 layout, counter from 0). Encryption and decryption are the same operation. */
    private fun chacha(k: MessageKeys, data: ByteArray): ByteArray {
        val engine = ChaCha7539Engine()
        engine.init(true, ParametersWithIV(KeyParameter(k.chachaKey), k.chachaNonce))
        val out = ByteArray(data.size)
        engine.processBytes(data, 0, data.size, out, 0)
        return out
    }
}
