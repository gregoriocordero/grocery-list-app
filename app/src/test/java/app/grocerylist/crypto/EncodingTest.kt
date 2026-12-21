package app.grocerylist.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class EncodingTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun hexRoundTripAndStrictness() {
        assertEquals("00ff10", Hex.encode(bytes(0, 255, 16)))
        assertArrayEquals(bytes(0, 255, 16), Hex.decode("00ff10"))
        assertNull(Hex.decode("00FF10"))   // upper case refused
        assertNull(Hex.decode("00ff1"))    // odd length
        assertNull(Hex.decode("00ff1g"))   // not hex
        assertNull(Hex.decode(" 00ff10"))  // space
        assertArrayEquals(ByteArray(0), Hex.decode(""))
    }

    @Test fun base64IsCanonicalOnly() {
        assertEquals("Zg==", Base64Text.encode(bytes(102)))
        assertArrayEquals(bytes(102), Base64Text.decode("Zg=="))
        assertNull(Base64Text.decode("Zg"))      // padding required
        assertNull(Base64Text.decode("Zh=="))    // non-zero unused bits
        assertNull(Base64Text.decode("Zg=\n"))   // line break
        assertNull(Base64Text.decode("Z-=="))    // URL alphabet in the standard codec
    }

    @Test fun base64UrlWithoutPadding() {
        assertEquals("-_8", Base64Text.encodeUrl(bytes(251, 255)))
        assertArrayEquals(bytes(251, 255), Base64Text.decodeUrl("-_8"))
        assertNull(Base64Text.decodeUrl("-_8="))  // padding refused
        assertNull(Base64Text.decodeUrl("+/8"))   // standard alphabet refused
        assertNull(Base64Text.decodeUrl("-_9"))   // unused bits set
        assertNull(Base64Text.decodeUrl("A"))     // impossible length
    }

    @Test fun crockfordEncodesAndDecodes() {
        assertEquals("0000000000000000", Crockford.encode80(ByteArray(10)))
        assertEquals("ZZZZZZZZZZZZZZZZ", Crockford.encode80(ByteArray(10) { -1 }))
        assertEquals("0000000000000001", Crockford.encode80(ByteArray(10) { if (it == 9) 1 else 0 }))
        val rnd = Random(7)
        repeat(1000) {
            val b = ByteArray(10).also { rnd.nextBytes(it) }
            assertArrayEquals(b, Crockford.decode80(Crockford.encode80(b)))
        }
    }

    @Test fun crockfordTypingRules() {
        val full = ByteArray(10) { -1 }
        assertArrayEquals(full, Crockford.decode80("ZZZZ-ZZZZ-ZZZZ-ZZZZ"))
        assertArrayEquals(full, Crockford.decode80("zzzzzzzzzzzzzzzz"))
        assertArrayEquals(full, Crockford.decode80("zzzz zzzz zzzz zzzz"))
        assertArrayEquals(full, Crockford.decode80("Z-Zzz zZZZ ZZZZ ZZZZ"))
        // O reads 0, I and L read 1
        val zeros = Crockford.decode80("0000000000000000")
        assertArrayEquals(zeros, Crockford.decode80("OOOO-OOOO-OOOO-OOOO"))
        assertArrayEquals(Crockford.decode80("1111111111111111"), Crockford.decode80("IIII-LLLL-IIII-LLLL"))
        assertArrayEquals(Crockford.decode80("1111111111111111"), Crockford.decode80("iiii-llll-iiii-llll"))
        // U is not in the alphabet; wrong lengths and other characters refused
        assertNull(Crockford.decode80("UUUU-UUUU-UUUU-UUUU"))
        assertNull(Crockford.decode80("ZZZZ-ZZZZ-ZZZZ-ZZZ"))
        assertNull(Crockford.decode80("ZZZZ-ZZZZ-ZZZZ-ZZZZZ"))
        assertNull(Crockford.decode80("ZZZZ-ZZZZ-ZZZZ-ZZZ!"))
        assertNull(Crockford.decode80(""))
    }

    @Test fun crockfordKnownValue() {
        // first 80 bits of SHA-256("abc"), value from the independent Python script
        val b = Hex.decode("ba7816bf8f01cfea4141")!!
        assertEquals("Q9W1-DFWF-077Y-MGA1", Crockford.group(Crockford.encode80(b)))
        assertArrayEquals(b, Crockford.decode80("q9w1 dfwf 077y mga1"))
    }
}
