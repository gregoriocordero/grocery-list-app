package app.grocerylist.shared

import app.grocerylist.shared.Fixture.K1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM: comparison and text only. */
class CompareTest {
    private val c = ListCodec

    @Test
    fun counterFirstThenKey() {
        assertTrue(Stamp(6, "00") > Stamp(5, "ff"))
        assertTrue(Stamp(5, "ff") > Stamp(5, "fe"))
    }

    @Test
    fun nineBeatsTenAsTheSerialisedRecordsSay() {
        val nine = Field(Stamp(5, K1), 9L)
        val ten = Field(Stamp(5, K1), 10L)
        assertTrue(c.compareFields(nine, ten) > 0)
        assertTrue(c.compareFields(ten, nine) < 0)
    }

    @Test
    fun nullBeatsAValue() {
        val none = Field<String?>(Stamp(5, K1), null)
        val kg = Field<String?>(Stamp(5, K1), "kg")
        assertTrue(c.compareFields(none, kg) > 0)
    }

    @Test
    fun nonAsciiBeatsAsciiAsUnsignedBytes() {
        val e = Field(Stamp(5, K1), "é")
        val z = Field(Stamp(5, K1), "z")
        assertTrue(c.compareFields(e, z) > 0)
    }

    @Test
    fun shorterPrefixIsSmaller() {
        assertTrue(c.compareUnsigned("a".toByteArray(), "ab".toByteArray()) < 0)
        assertTrue(c.compareUnsigned(ByteArray(0), byteArrayOf(0)) < 0)
        assertEquals(0, c.compareUnsigned(byteArrayOf(1, 2), byteArrayOf(1, 2)))
        assertTrue(c.compareUnsigned(byteArrayOf(0x80.toByte()), byteArrayOf(0x7f)) > 0)
    }

    @Test
    fun equalStampsAndEqualRecordsTie() {
        val a = Field(Stamp(5, K1), "x")
        assertEquals(0, c.compareFields(a, a.copy()))
    }

    @Test
    fun countRecordsUseTheSameRule() {
        val seenA = mapOf(K1 to Tally(1, 0))
        val a = CountRecord(Stamp(5, K1), 9, seenA)
        val b = CountRecord(Stamp(5, K1), 10, seenA)
        assertTrue(c.compareCounts(a, b) > 0)
        assertEquals(0, c.compareCounts(a, a.copy()))
        assertTrue(c.compareCounts(CountRecord(Stamp(6, K1), 1, emptyMap()), a) > 0)
    }
}
