package app.grocerylist.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import kotlin.random.Random

/** BIP-340: the official test-vectors.csv (19 rows, identical to bitcoin/bips bip-0340) plus our own checks. */
class SchnorrTest {
    private val rows: List<Map<String, String>> by lazy {
        val lines = Vectors.text("bip340-test-vectors.csv").lines().filter { it.isNotBlank() }
        val head = lines[0].split(",")
        lines.drop(1).map { head.zip(it.split(",", limit = head.size)).toMap() }
    }

    private val n = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val p = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)

    private fun fixed32(v: BigInteger): ByteArray = Secp256k1.fixed32(v)

    /** The CSV holds upper-case hex; Hex accepts lower case only. */
    private fun csvHex(s: String): ByteArray = Hex.decode(s.lowercase())!!

    @Test fun officialVectorsAllRows() {
        assertEquals(19, rows.size)
        var signed = 0
        var verified = 0
        for (r in rows) {
            val pk = csvHex(r["public key"]!!)
            val msg = csvHex(r["message"]!!)
            val sig = csvHex(r["signature"]!!)
            val expected = r["verification result"] == "TRUE"
            assertEquals("verify row ${r["index"]}", expected, Schnorr.verify(msg, pk, sig))
            verified++
            val sk = r["secret key"]!!
            if (sk.isNotEmpty()) {
                val secret = SecretKey.fromBytes(csvHex(sk))!!
                assertArrayEquals("public key row ${r["index"]}", pk, Schnorr.publicKey(secret))
                assertArrayEquals("sign row ${r["index"]}", sig, Schnorr.signWithAux(msg, secret, csvHex(r["aux_rand"]!!)))
                signed++
            }
        }
        // rows with a secret key in the official file: 0 to 3 and 15 to 18 (8 rows; row 4 has none); each was signed above
        assertEquals(8, rows.count { it["secret key"]!!.isNotEmpty() })
        assertEquals(8, signed)
        assertEquals(19, verified)
    }

    @Test fun variableLengthMessagesSignAndVerify() {
        // rows 15 (empty), 16 (1 byte), 17 (17 bytes), 18 (100 bytes) are in the official file; check the lengths are really there
        val lengths = rows.map { csvHex(it["message"]!!).size }.toSet()
        assertTrue(lengths.containsAll(listOf(0, 1, 17, 100)))
        val rnd = Random(3)
        for (len in listOf(0, 1, 31, 32, 33, 64, 65, 255, 1000)) {
            val secret = SecretKey.random()
            val msg = ByteArray(len).also { rnd.nextBytes(it) }
            val pub = Schnorr.publicKey(secret)
            val sig = Schnorr.sign(msg, secret)
            assertTrue("len $len", Schnorr.verify(msg, pub, sig))
            assertFalse("len $len, one byte more", Schnorr.verify(msg + byteArrayOf(0), pub, sig))
        }
    }

    @Test fun verifyRefusesBadInputWithoutThrowing() {
        val r0 = rows[0]
        val pk = csvHex(r0["public key"]!!)
        val msg = csvHex(r0["message"]!!)
        val sig = csvHex(r0["signature"]!!)
        assertTrue(Schnorr.verify(msg, pk, sig))
        assertFalse(Schnorr.verify(msg, pk.copyOf(31), sig))
        assertFalse(Schnorr.verify(msg, pk, sig.copyOf(63)))
        assertFalse(Schnorr.verify(msg, ByteArray(0), sig))
        assertFalse(Schnorr.verify(msg, pk, ByteArray(0)))
        assertFalse(Schnorr.verify(msg, ByteArray(32) { -1 }, sig))           // x >= p
        assertFalse(Schnorr.verify(msg, pk, fixed32(p) + sig.copyOfRange(32, 64))) // r >= p
        assertFalse(Schnorr.verify(msg, pk, sig.copyOfRange(0, 32) + fixed32(n)))  // s >= n
        assertFalse(Schnorr.verify(msg + byteArrayOf(1), pk, sig))
        assertFalse(Schnorr.verify(msg, pk, sig.copyOf().also { it[63] = (it[63].toInt() xor 1).toByte() }))
        val rnd = Random(11)
        repeat(300) {
            val junk = ByteArray(rnd.nextInt(0, 70)).also { rnd.nextBytes(it) }
            assertFalse(Schnorr.verify(msg, junk.copyOf(32), junk.copyOf(64)))
        }
    }

    @Test fun liftXRejectsNonPointsAndAcceptsEvenY() {
        // x = 0 and x = 5 are not on secp256k1 (y^2 = x^3 + 7 is not a square); x = p is outside the field
        assertNull(Secp256k1.liftX(ByteArray(32)))
        assertNull(Secp256k1.liftX(ByteArray(32).also { it[31] = 5 }))
        assertNull(Secp256k1.liftX(ByteArray(32) { -1 }))
        val p0 = csvHex(rows[0]["public key"]!!)
        assertNotNull(Secp256k1.liftX(p0))
        assertFalse(Secp256k1.liftX(p0)!!.affineYCoord.toBigInteger().testBit(0))
    }

    @Test fun secretKeyRange() {
        assertNull(SecretKey.fromBytes(ByteArray(32)))
        assertNull(SecretKey.fromBytes(fixed32(n)))
        assertNull(SecretKey.fromBytes(ByteArray(31) { 1 }))
        assertNotNull(SecretKey.fromBytes(fixed32(n - BigInteger.ONE)))
    }

    @Test fun secretKeyIsNotPrintedAndComparesInConstantTime() {
        val a = SecretKey.fromBytes(ByteArray(32) { 7 })!!
        val b = SecretKey.fromBytes(ByteArray(32) { 7 })!!
        val c = SecretKey.fromBytes(ByteArray(32) { 8 })!!
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertEquals(a.hashCode(), c.hashCode())
        assertFalse(a.toString().contains("07"))
        assertEquals("SecretKey(redacted)", a.toString())
        val pair = Schnorr.generate()
        assertFalse(pair.toString().contains(Hex.encode(pair.secret.bytes())))
        assertEquals("KeyPair(redacted)", pair.toString())
    }

    @Test fun generatedKeysAreConsistent() {
        repeat(20) {
            val pair = Schnorr.generate()
            assertEquals(32, pair.publicKey.size)
            assertArrayEquals(pair.publicKey, Schnorr.publicKey(pair.secret))
            assertNotNull(Secp256k1.liftX(pair.publicKey))
        }
    }

    @Test fun freshAuxGivesFreshSignatures() {
        val secret = SecretKey.fromBytes(ByteArray(32) { 9 })!!
        val msg = ByteArray(32) { 1 }
        val s1 = Schnorr.sign(msg, secret)
        val s2 = Schnorr.sign(msg, secret)
        assertNotEquals(Hex.encode(s1), Hex.encode(s2))
        assertTrue(Schnorr.verify(msg, Schnorr.publicKey(secret), s1))
        assertTrue(Schnorr.verify(msg, Schnorr.publicKey(secret), s2))
    }

    @Test fun timingOfOneSignAndOneVerify() {
        val secret = SecretKey.fromBytes(ByteArray(32) { 5 })!!
        val pub = Schnorr.publicKey(secret)
        val msg = ByteArray(32)
        val sig = Schnorr.sign(msg, secret)
        repeat(20) { Schnorr.sign(msg, secret); Schnorr.verify(msg, pub, sig) }   // warm up the JIT
        val rounds = 100
        var t = System.nanoTime()
        repeat(rounds) { Schnorr.sign(msg, secret) }
        val signMs = (System.nanoTime() - t) / 1e6 / rounds
        t = System.nanoTime()
        repeat(rounds) { assertTrue(Schnorr.verify(msg, pub, sig)) }
        val verifyMs = (System.nanoTime() - t) / 1e6 / rounds
        println("TIMING JVM (not Android): BIP-340 sign %.3f ms, verify %.3f ms, mean over %d rounds".format(signMs, verifyMs, rounds))
    }
}
