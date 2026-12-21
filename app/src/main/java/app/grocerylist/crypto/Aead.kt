package app.grocerylist.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM on the platform. Output: IV (12 bytes) || ciphertext || tag (16 bytes). */
object Aead {
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16

    /** B1a: listId16 || epoch (8 bytes, big-endian) || purpose (ASCII). */
    fun aad(listId16: ByteArray, epoch: Long, purpose: String): ByteArray =
        listId16 + Derive.epochBytes(epoch) + purpose.toByteArray(Charsets.US_ASCII)

    fun seal(key: ByteArray, aad: ByteArray, plain: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        return sealWithIv(key, iv, aad, plain)
    }

    internal fun sealWithIv(key: ByteArray, iv: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray {
        require(key.size == 32 && iv.size == IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, iv))
        cipher.updateAAD(aad)
        return iv + cipher.doFinal(plain)
    }

    /** The plain text, or null if the key, AAD, or any byte of the input is wrong. */
    fun open(key: ByteArray, aad: ByteArray, blob: ByteArray): ByteArray? {
        if (key.size != 32 || blob.size < IV_BYTES + TAG_BYTES) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, blob.copyOf(IV_BYTES)))
            cipher.updateAAD(aad)
            cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
        } catch (e: Exception) {
            null
        }
    }
}
