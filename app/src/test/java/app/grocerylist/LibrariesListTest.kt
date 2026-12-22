package app.grocerylist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The licence list never shows "UNVERIFIED"; a library without a holder in its files has only name, version and licence. */
class LibrariesListTest {
    private val lines = File("src/main/assets/licences/libraries.txt").readLines().filter { it.isNotBlank() }

    @Test
    fun `no line says UNVERIFIED`() {
        assertTrue(lines.isNotEmpty())
        assertEquals(emptyList<String>(), lines.filter { it.contains("UNVERIFIED", ignoreCase = true) })
    }

    @Test
    fun `every line has a name with a version and a licence, and no empty column`() {
        for (line in lines) {
            val parts = line.split(" | ")
            assertTrue("$line: two or three columns", parts.size in 2..3)
            assertTrue("$line: no empty column", parts.all { it.isNotBlank() })
            assertTrue("$line: name and version", parts[0].trim().split(" ").size == 2)
        }
    }

    @Test
    fun `the holders read from the source repositories are named`() {
        fun holder(name: String) = lines.single { it.startsWith("$name ") }.split(" | ").getOrNull(2)
        assertEquals("Square, Inc.", holder("com.squareup.okhttp3:okhttp"))
        assertEquals("Square, Inc.", holder("com.squareup.okhttp3:okhttp-android"))
        assertEquals("Square, Inc.", holder("com.squareup.okio:okio"))
        assertEquals("The Dagger Authors", holder("com.google.dagger:dagger"))
        assertEquals("Google LLC", holder("com.google.auto.value:auto-value-annotations"))
        assertFalse(lines.any { it.startsWith("com.google.zxing:core ") && it.split(" | ").size > 2 })
        assertFalse(lines.any { it.startsWith("javax.inject:javax.inject ") && it.split(" | ").size > 2 })
        assertFalse(lines.any { it.startsWith("jakarta.inject:jakarta.inject-api ") && it.split(" | ").size > 2 })
    }
}
