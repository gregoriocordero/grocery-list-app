package app.grocerylist.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Our merge against the round 3 simulator (mergesim/model3.py, configuration of the spec: categories kept).
 * Each line of merge-pairs.txt: input a, input b, the simulator's merge, TAB separated, in the app's canonical JSON.
 * Made by a Python script outside the repo; the script's differences from the spec are in the report.
 */
@RunWith(RobolectricTestRunner::class)
class SimulationPairsTest {
    private fun state(text: String): ListState {
        val decoded = ListCodec.decode(text.toByteArray(Charsets.UTF_8))
        assertTrue("input is canonical: $decoded", decoded is Decoded.Ok)
        return (decoded as Decoded.Ok).state
    }

    @Test
    fun mergeMatchesTheSimulatorByteForByte() {
        val lines = javaClass.getResourceAsStream("/merge-pairs.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }
        assertTrue(lines.size >= 20)
        for ((i, line) in lines.withIndex()) {
            val (a, b, expected) = line.split('\t')
            val sa = state(a)
            val sb = state(b)
            assertEquals("pair $i, a then b", expected, String(ListCodec.encode(merge(sa, sb)), Charsets.UTF_8))
            assertEquals("pair $i, b then a", expected, String(ListCodec.encode(merge(sb, sa)), Charsets.UTF_8))
        }
    }
}
