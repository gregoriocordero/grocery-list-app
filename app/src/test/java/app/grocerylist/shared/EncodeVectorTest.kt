package app.grocerylist.shared

import app.grocerylist.shared.Fixture.K1
import app.grocerylist.shared.Fixture.K2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM: no org.json here. */
class EncodeVectorTest {
    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8)

    @Test
    fun wholeStateMatchesVector() {
        assertEquals(Fixture.json, text(ListCodec.encode(Fixture.state())))
    }

    @Test
    fun recordVectors() {
        assertEquals("[5,\"$K1\",9]", ListCodec.fieldJson(Field(Stamp(5, K1), 9L)))
        assertEquals("[5,\"$K1\",true]", ListCodec.fieldJson(Field(Stamp(5, K1), true)))
        assertEquals("[5,\"$K1\",false]", ListCodec.fieldJson(Field(Stamp(5, K1), false)))
        assertEquals("[5,\"$K1\",null]", ListCodec.fieldJson(Field<String?>(Stamp(5, K1), null)))
        assertEquals("[0,\"$K2\",\"\"]", ListCodec.fieldJson(Field(Stamp(0, K2), "")))
        assertEquals(
            "[14,\"$K1\",2,[[\"$K1\",1,0],[\"$K2\",3,1]]]",
            ListCodec.countJson(CountRecord(Stamp(14, K1), 2, mapOf(K2 to Tally(3, 1), K1 to Tally(1, 0)))),
        )
        assertEquals("null", ListCodec.countJson(null))
    }

    @Test
    fun escapesOnlyQuoteBackslashAndControls() {
        val value = "a\"b\\c\n\u0001\u001f/é€😀\u007f"
        assertEquals(
            "[1,\"$K1\",\"a\\\"b\\\\c\\u000a\\u0001\\u001f/é€😀\u007f\"]",
            ListCodec.fieldJson(Field(Stamp(1, K1), value)),
        )
    }

    @Test
    fun mapsAndSetsAreSorted() {
        val s = Fixture.state()
        val reversed = s.copy(
            categories = s.categories.entries.reversed().associate { it.key to it.value },
            items = s.items.entries.reversed().associate { it.key to it.value },
            invitations = s.invitations,
            relays = s.relays.reversed().toSet(),
            deletedItems = setOf("DEAD0001", "AAA00001"),
        )
        assertEquals(Fixture.json, text(ListCodec.encode(s)))
        val withExtraMark = text(ListCodec.encode(reversed))
        assertTrue(withExtraMark.contains("\"dead\":[\"AAA00001\",\"DEAD0001\"]"))
    }
}
