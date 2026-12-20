package app.grocerylist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class AppNameTest {
    @Test
    @Config(qualifiers = "en")
    fun englishName() {
        assertEquals("Grocery List", ApplicationProvider.getApplicationContext<Context>().getString(R.string.app_name))
    }

    @Test
    @Config(qualifiers = "it")
    fun italianName() {
        assertEquals("Lista della spesa", ApplicationProvider.getApplicationContext<Context>().getString(R.string.app_name))
    }
}
