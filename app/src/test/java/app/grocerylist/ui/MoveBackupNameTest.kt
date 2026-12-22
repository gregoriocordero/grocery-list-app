package app.grocerylist.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The Move texts name the Settings button exactly as it is called, in English and in Italian. */
@RunWith(RobolectricTestRunner::class)
class MoveBackupNameTest {
    private fun check(qualifiers: String, name: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val context: Context = ApplicationProvider.getApplicationContext()
        assertTrue(context.getString(R.string.settings_backup) == name)
        for (id in listOf(R.string.move_out_stay_text, R.string.move_out_nothing)) {
            assertTrue("${context.getString(id)} must name $name", name in context.getString(id))
        }
    }

    @Test
    fun `English move texts name the backup button`() = check("+en", "Back up all lists")

    @Test
    fun `Italian move texts name the backup button`() = check("+it", "Salva backup di tutte le liste")
}
