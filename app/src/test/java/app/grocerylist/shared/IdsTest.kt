package app.grocerylist.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Pure JVM. */
class IdsTest {
    @Test
    fun alphabetIsCrockfordWithoutILOU() {
        assertEquals("0123456789ABCDEFGHJKMNPQRSTVWXYZ", Ids.ALPHABET)
        assertEquals(32, Ids.ALPHABET.length)
        listOf('I', 'L', 'O', 'U').forEach { assertFalse(Ids.ALPHABET.contains(it)) }
        assertTrue(Ids.isId("0ZZZZZZZ"))
        assertFalse(Ids.isId("0ZZZZZZ"))
        assertFalse(Ids.isId("0ZZZZZZZZ"))
        assertFalse(Ids.isId("0zzzzzzz"))
        assertFalse(Ids.isId("ILOU0000"))
    }

    @Test
    fun fortyBitsEncodeAsEightCharacters() {
        // Bits 39..35 are the first character, 4..0 the last one; higher bits are never read.
        val random = object : Random() {
            override fun nextLong(): Long = -1L
        }
        assertEquals("ZZZZZZZZ", Ids.next(emptySet(), random))
        val zero = object : Random() {
            override fun nextLong(): Long = 0x1_0000_0000_00L
        }
        assertEquals("00000000", Ids.next(emptySet(), zero))
    }

    @Test
    fun newIdsAreValidAndAvoidKnownOnes() {
        val random = Random(7)
        val known = mutableSetOf<String>()
        repeat(3000) {
            val id = Ids.next(known, random)
            assertTrue(Ids.isId(id))
            assertFalse(id in known)
            known.add(id)
        }
        assertEquals(3000, known.size)
    }

    @Test
    fun collisionsWithKnownIdsAreSkipped() {
        val known = setOf("00000000", "00000001")
        val seq = longArrayOf(0L, 1L, 2L)
        var n = 0
        val random = object : Random() {
            override fun nextLong(): Long = seq[n++]
        }
        assertEquals("00000002", Ids.next(known, random))
    }
}
