package app.grocerylist.update

import org.junit.Assert.assertEquals
import org.junit.Test

class WhatsNewRuleTest {
    private val all = setOf(200L, 300L, 301L, 400L)

    @Test
    fun `a new installation shows nothing`() = assertEquals(emptyList<Long>(), WhatsNew.pending(null, 300, newInstall = true, all))

    @Test
    fun `an update from a version without this feature shows the installed version`() =
        assertEquals(listOf(300L), WhatsNew.pending(null, 300, newInstall = false, all))

    @Test
    fun `skipped versions are all shown, newest first, none above the installed one`() =
        assertEquals(listOf(301L, 300L), WhatsNew.pending(200, 301, newInstall = false, all))

    @Test
    fun `the same version shows nothing again`() = assertEquals(emptyList<Long>(), WhatsNew.pending(300, 300, newInstall = false, all))

    @Test
    fun `the version name comes from the code`() = assertEquals("0.3.1", WhatsNew.versionName(301))
}
