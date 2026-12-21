package app.grocerylist.crypto

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.SecureRandom

@RunWith(RobolectricTestRunner::class)
class RfcAndAeadTest {
    private fun hex(s: String): ByteArray = Hex.decode(s)!!

    @Test fun hmacSha256Rfc4231() {
        val cases = JSONObject(Vectors.text("rfc4231-hmac-sha256.json")).getJSONArray("cases")
        assertEquals(6, cases.length())
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = Hashing.hmac(hex(c.getString("key")), hex(c.getString("data")))
            assertEquals("RFC 4231 test ${c.getInt("n")}", c.getString("hmac_sha256"), Hex.encode(got))
        }
    }

    @Test fun hkdfSha256Rfc5869() {
        val cases = JSONObject(Vectors.text("rfc5869-hkdf.json")).getJSONArray("cases")
        assertEquals(3, cases.length())
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val ikm = hex(c.getString("ikm"))
            val salt = hex(c.getString("salt"))
            val info = hex(c.getString("info"))
            val prk = Hashing.hkdfExtract(salt, ikm)
            assertEquals(c.getString("prk"), Hex.encode(prk))
            assertEquals(c.getString("okm"), Hex.encode(Hashing.hkdfExpand(prk, info, c.getInt("L"))))
        }
    }

    @Test fun sha256KnownAnswers() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hex.encode(Hashing.sha256("abc".toByteArray())))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hex.encode(Hashing.sha256(ByteArray(0))))
    }

    @Test fun nistGcmAes256() {
        val cases = JSONObject(Vectors.text("nist-gcm-256.json")).getJSONArray("cases")
        assertEquals(3, cases.length())
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val key = hex(c.getString("key"))
            val iv = hex(c.getString("iv"))
            val aad = hex(c.getString("aad"))
            val pt = hex(c.getString("pt"))
            val expected = iv + hex(c.getString("ct")) + hex(c.getString("tag"))
            assertArrayEquals("seal case $i", expected, Aead.sealWithIv(key, iv, aad, pt))
            assertArrayEquals("open case $i", pt, Aead.open(key, aad, expected))
            // wrong key, wrong AAD, wrong IV, cut content, flipped content, flipped tag
            assertNull(Aead.open(key.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }, aad, expected))
            assertNull(Aead.open(key, aad + byteArrayOf(0), expected))
            assertNull(Aead.open(key, aad.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }, expected))
            assertNull(Aead.open(key, aad, expected.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }))
            assertNull(Aead.open(key, aad, expected.copyOfRange(0, expected.size - 1)))
            assertNull(Aead.open(key, aad, expected.copyOf().also { it[12] = (it[12].toInt() xor 1).toByte() }))
            assertNull(Aead.open(key, aad, expected.copyOf().also { it[expected.size - 1] = (it[expected.size - 1].toInt() xor 1).toByte() }))
        }
    }

    @Test fun aeadRoundTripAndAad() {
        val key = ByteArray(32) { 3 }
        val aad = Aead.aad(ByteArray(16) { 1 }, 258L, "state")
        assertEquals(16 + 8 + 5, aad.size)
        assertEquals("0000000000000102", Hex.encode(aad.copyOfRange(16, 24)))
        assertEquals("state", String(aad.copyOfRange(24, 29), Charsets.US_ASCII))
        val a = Aead.seal(key, aad, "hello".toByteArray(), SecureRandom())
        val b = Aead.seal(key, aad, "hello".toByteArray(), SecureRandom())
        assertEquals(12 + 5 + 16, a.size)
        assertEquals(false, a.copyOf(12).contentEquals(b.copyOf(12)))    // random IV
        assertArrayEquals("hello".toByteArray(), Aead.open(key, aad, a))
        assertNull(Aead.open(key, Aead.aad(ByteArray(16) { 1 }, 259L, "state"), a))   // other epoch
        assertNull(Aead.open(key, Aead.aad(ByteArray(16) { 1 }, 258L, "roster"), a))  // other purpose
        assertNull(Aead.open(ByteArray(31) { 3 }, aad, a))
        assertNull(Aead.open(key, aad, ByteArray(10)))
    }
}
