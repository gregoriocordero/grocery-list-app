package app.grocerylist.ui

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.ListFile
import app.grocerylist.data.PendingImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** A refused file is never kept, and each reason has its own text. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class ImportProblemsTest {
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.filesDir, "problems").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        PendingImport(context).clear()
        dir.deleteRecursively()
    }

    private val list = """{"format":"grocery-list","version":1,"kind":"list","name":"Weekend","categories":[{"name":"Dairy","items":[{"name":"Milk","unit":null,"toBuy":true,"buyNumber":null,"stock":0}]}]}"""

    /** One invented file per reason. */
    private val files: Map<ListFile.Problem, ByteArray> = mapOf(
        ListFile.Problem.TOO_LARGE to ByteArray(ListFile.MAX_BYTES + 1) { ' '.code.toByte() },
        ListFile.Problem.NOT_TEXT to byteArrayOf(0xC3.toByte(), 0x28),
        ListFile.Problem.NOT_JSON to "{".toByteArray(),
        ListFile.Problem.NOT_THIS_FORMAT to """{"format":"other","version":1,"kind":"list"}""".toByteArray(),
        ListFile.Problem.NEWER_VERSION to """{"format":"grocery-list","version":2,"kind":"list"}""".toByteArray(),
        ListFile.Problem.BAD_VERSION to """{"format":"grocery-list","version":0,"kind":"list"}""".toByteArray(),
        ListFile.Problem.UNKNOWN_KIND to """{"format":"grocery-list","version":1,"kind":"other"}""".toByteArray(),
        ListFile.Problem.BAD_SHAPE to """{"format":"grocery-list","version":1,"kind":"template","names":1}""".toByteArray(),
        ListFile.Problem.BAD_TEXT to """{"format":"grocery-list","version":1,"kind":"template","names":[""]}""".toByteArray(),
        ListFile.Problem.BAD_NUMBER to list.replace("\"stock\":0", "\"stock\":1000000000001").toByteArray(),
    )

    @Test
    fun everyProblemHasAFileThatIsRefusedAndKeptNothing() {
        assertEquals(ListFile.Problem.entries.toSet(), files.keys)
        for ((problem, bytes) in files) {
            val picked = Uri.fromFile(File(dir, "$problem.json").apply { writeBytes(bytes) })
            assertEquals("$problem", PendingImport.Taken.Refused(problem), PendingImport(context).take(context, picked))
            assertEquals("$problem", null, PendingImport(context).load())
        }
    }

    @Test
    fun eachProblemHasItsOwnText() {
        val texts = ListFile.Problem.entries.map { context.getString(it.textRes()) }
        assertTrue(texts.all { it.isNotBlank() })
        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun aNewerVersionGetsItsOwnText() {
        assertNotEquals(context.getString(ListFile.Problem.BAD_VERSION.textRes()), context.getString(ListFile.Problem.NEWER_VERSION.textRes()))
    }
}
