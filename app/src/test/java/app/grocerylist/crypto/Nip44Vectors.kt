package app.grocerylist.crypto

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue

/**
 * Every line of a NIP-44 vector file in the layout of paulmillr/nip44 (groups under "v2"):
 * the same checks run on our own file and, when a path is given, on the official file.
 */
internal object Nip44Vectors {
    class Counts(val valid: Int, val invalid: Int)

    private fun hex(s: String): ByteArray = Hex.decode(s)!!

    /** Runs every group; a failing line fails the test with its group and index. Returns the number of rows per side. */
    fun check(v2: JSONObject): Counts {
        val valid = v2.getJSONObject("valid")
        val invalid = v2.getJSONObject("invalid")

        val gk = valid.getJSONArray("get_conversation_key")
        for (i in 0 until gk.length()) {
            val r = gk.getJSONObject(i)
            val secret = SecretKey.fromBytes(hex(r.getString("sec1")))!!
            assertArrayEquals("get_conversation_key $i", hex(r.getString("conversation_key")), Nip44.conversationKey(secret, hex(r.getString("pub2"))))
        }

        val mk = valid.getJSONObject("get_message_keys")
        val ck = hex(mk.getString("conversation_key"))
        val keys = mk.getJSONArray("keys")
        for (i in 0 until keys.length()) {
            val k = keys.getJSONObject(i)
            val m = Nip44.messageKeys(ck, hex(k.getString("nonce")))
            assertArrayEquals("chacha key $i", hex(k.getString("chacha_key")), m.chachaKey)
            assertArrayEquals("chacha nonce $i", hex(k.getString("chacha_nonce")), m.chachaNonce)
            assertArrayEquals("hmac key $i", hex(k.getString("hmac_key")), m.hmacKey)
        }

        val pl = valid.getJSONArray("calc_padded_len")
        for (i in 0 until pl.length()) {
            val row = pl.getJSONArray(i)
            assertEquals("calc_padded_len $i", row.getInt(1), Nip44.paddedLength(row.getInt(0)))
        }

        val ed = valid.getJSONArray("encrypt_decrypt")
        for (i in 0 until ed.length()) {
            val c = ed.getJSONObject(i)
            val sec1 = SecretKey.fromBytes(hex(c.getString("sec1")))!!
            val sec2 = SecretKey.fromBytes(hex(c.getString("sec2")))!!
            val key = hex(c.getString("conversation_key"))
            assertArrayEquals("encrypt_decrypt key $i", key, Nip44.conversationKey(sec1, Schnorr.publicKey(sec2)))
            assertArrayEquals("encrypt_decrypt reverse key $i", key, Nip44.conversationKey(sec2, Schnorr.publicKey(sec1)))
            val plain = c.getString("plaintext").toByteArray(Charsets.UTF_8)
            assertEquals("encrypt $i", c.getString("payload"), Nip44.encryptWithNonce(plain, key, hex(c.getString("nonce"))))
            assertArrayEquals("decrypt $i", plain, Nip44.decrypt(c.getString("payload"), key))
        }

        val lm = valid.getJSONArray("encrypt_decrypt_long_msg")
        for (i in 0 until lm.length()) {
            val c = lm.getJSONObject(i)
            val pattern = c.getString("pattern").toByteArray(Charsets.UTF_8)
            val repeat = c.getInt("repeat")
            val plain = ByteArray(pattern.size * repeat) { pattern[it % pattern.size] }
            assertEquals("long plaintext sha $i", c.getString("plaintext_sha256"), Hex.encode(Hashing.sha256(plain)))
            val key = hex(c.getString("conversation_key"))
            val payload = Nip44.encryptWithNonce(plain, key, hex(c.getString("nonce")))
            assertEquals("long payload sha $i", c.getString("payload_sha256"), Hex.encode(Hashing.sha256(payload.toByteArray(Charsets.UTF_8))))
            assertArrayEquals("long decrypt $i", plain, Nip44.decrypt(payload, key))
        }

        val el = invalid.getJSONArray("encrypt_msg_lengths")
        for (i in 0 until el.length()) {
            val len = el.get(i).toString().toLong()
            assertTrue("length $len is outside 1..${Nip44.MAX_PLAINTEXT}", len !in 1..Nip44.MAX_PLAINTEXT)
            assertThrows("length $len", IllegalArgumentException::class.java) {
                Nip44.encryptWithNonce(ByteArray(len.toInt()), ByteArray(32), ByteArray(32))
            }
        }

        val igk = invalid.getJSONArray("get_conversation_key")
        for (i in 0 until igk.length()) {
            val c = igk.getJSONObject(i)
            // a secret out of range is refused when it is made; a public key that is not on the curve gives null
            val secret = SecretKey.fromBytes(hex(c.getString("sec1")))
            if (secret != null) assertNull("invalid get_conversation_key $i", Nip44.conversationKey(secret, hex(c.getString("pub2"))))
        }

        val id = invalid.getJSONArray("decrypt")
        for (i in 0 until id.length()) {
            val c = id.getJSONObject(i)
            assertNull("invalid decrypt $i (${c.optString("note")})", Nip44.decrypt(c.getString("payload"), hex(c.getString("conversation_key"))))
        }

        return Counts(
            valid = gk.length() + keys.length() + pl.length() + ed.length() + lm.length(),
            invalid = el.length() + igk.length() + id.length(),
        )
    }
}
