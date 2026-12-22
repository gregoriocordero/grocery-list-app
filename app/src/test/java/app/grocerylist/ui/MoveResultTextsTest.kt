package app.grocerylist.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every result of the move logic has its own text; a new value must not reuse another one. */
@RunWith(RobolectricTestRunner::class)
class MoveResultTextsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `every refusal of the old phone has its own text, the missing list too`() {
        val ids = MoveOut.Refusal.entries.map { MoveOut.Started.Refused(it).text()!! }
        assertEquals(MoveOut.Refusal.entries.size, ids.toSet().size)
        assertTrue(context.getString(ids.last()).isNotBlank())
    }

    @Test
    fun `every confirm result of the new phone has its own text, the missing list too`() {
        val all = listOf(
            MoveIn.Confirmed.NoEventYet, MoveIn.Confirmed.Unreachable, MoveIn.Confirmed.NothingMoved, MoveIn.Confirmed.NoReceive,
            MoveIn.Confirmed.Stopped("x"), MoveIn.Confirmed.Moved(1, true), MoveIn.Confirmed.Moved(1, false),
        )
        val ids = all.map { it.text() }
        assertEquals(all.size, ids.toSet().size)
    }
}
