package app.grocerylist.data

import app.grocerylist.shared.Decoded
import app.grocerylist.shared.ListCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Robolectric, because the codec reads with org.json. Invented states only. */
@RunWith(RobolectricTestRunner::class)
class ListFileRandomStatesTest {
    private fun ok(file: ListFile): ListFile {
        val r = ListFile.read(ListFile.encode(file).toByteArray(Charsets.UTF_8))
        assertTrue("refused: $r", r is ReadResult.Ok)
        return (r as ReadResult.Ok).file
    }

    @Test
    fun fiveHundredRandomStatesReadBackWithTheSameTree() {
        var tested = 0
        var seed = 0L
        while (tested < 500 && seed < 50_000L) {
            seed++
            // hi at the top: the random states have counters up to 2^53, and the codec refuses an hi below a counter
            val state = RandomStates.make(seed, full = seed % 2 == 0L).copy(hi = 9_007_199_254_740_992L)
            if (ListCodec.decode(ListCodec.encode(state)) !is Decoded.Ok) continue
            tested++
            val one = ListFile.One(state.toListData())
            assertEquals("seed $seed", one, ok(one))
            val backup = ListFile.Backup(listOf("Dairy", state.toListData().name), listOf(state.toListData()))
            assertEquals("seed $seed", backup, ok(backup))
        }
        println("ROUNDTRIP states the codec accepts: $tested, seeds used: $seed")
        assertEquals(500, tested)
    }
}
