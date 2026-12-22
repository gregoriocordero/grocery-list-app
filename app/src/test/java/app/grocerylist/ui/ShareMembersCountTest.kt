package app.grocerylist.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Share page, Members line "N of M members", in both languages: one member uses the singular form. */
@RunWith(RobolectricTestRunner::class)
class ShareMembersCountTest {
    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    @Config(qualifiers = "it")
    fun `Italian - one member says membro, more say membri`() {
        assertEquals("1 membro su 8", resources.getQuantityString(R.plurals.share_members_count, 1, 1, 8))
        assertEquals("3 membri su 8", resources.getQuantityString(R.plurals.share_members_count, 3, 3, 8))
    }

    @Test
    @Config(qualifiers = "en")
    fun `English - the same form for one and for more`() {
        assertEquals("1 of 8 members", resources.getQuantityString(R.plurals.share_members_count, 1, 1, 8))
        assertEquals("3 of 8 members", resources.getQuantityString(R.plurals.share_members_count, 3, 3, 8))
    }
}
