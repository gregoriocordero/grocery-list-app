package app.grocerylist.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Invented names only. A picked file is kept only when it reads; a refused file changes nothing. */
@RunWith(RobolectricTestRunner::class)
class PendingImportTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private val good = ListFile.encode(ListFile.Template(listOf("Dairy", "Fruit"))).toByteArray(Charsets.UTF_8)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.filesDir, "picked").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        PendingImport(context).clear()
        dir.deleteRecursively()
    }

    private fun picked(name: String, bytes: ByteArray): android.net.Uri = android.net.Uri.fromFile(File(dir, name).apply { writeBytes(bytes) })

    @Test
    fun aReadableFileIsKeptAndSurvivesANewProcess() {
        val taken = PendingImport(context).take(context, picked("names.json", good))
        assertTrue(taken is PendingImport.Taken.Ok)
        val kept = PendingImport(context).load()
        assertEquals("names.json", kept!!.first)
        assertEquals(ReadResult.Ok(ListFile.Template(listOf("Dairy", "Fruit"))), kept.second)
    }

    @Test
    fun aRefusedFileChangesNothingKeptBefore() {
        PendingImport(context).take(context, picked("first.json", good))
        val taken = PendingImport(context).take(context, picked("broken.json", "{".toByteArray()))
        assertEquals(PendingImport.Taken.Refused(ListFile.Problem.NOT_JSON), taken)
        assertEquals("first.json", PendingImport(context).load()!!.first)
    }

    @Test
    fun aRefusedFileWithNothingKeptKeepsNothing() {
        PendingImport(context).take(context, picked("broken.json", "[1,".toByteArray()))
        assertNull(PendingImport(context).load())
    }

    @Test
    fun aFileOverTenMegabytesIsRefusedWithoutBeingKept() {
        val big = ByteArray(ListFile.MAX_BYTES + 1) { ' '.code.toByte() }
        assertEquals(PendingImport.Taken.Refused(ListFile.Problem.TOO_LARGE), PendingImport(context).take(context, picked("big.json", big)))
        assertNull(PendingImport(context).load())
    }

    @Test
    fun clearRemovesTheKeptFile() {
        PendingImport(context).take(context, picked("names.json", good))
        PendingImport(context).clear()
        assertNull(PendingImport(context).load())
    }

    @Test
    fun aClaimedFileIsGivenOutOnceAndCanBeRestored() {
        PendingImport(context).take(context, picked("names.json", good))
        val claimed = PendingImport(context).claim()
        assertEquals("names.json", claimed!!.name)
        assertEquals(ListFile.Template(listOf("Dairy", "Fruit")), claimed.file)
        // a second tap, or a new process, finds nothing to import
        assertNull(PendingImport(context).claim())
        assertNull(PendingImport(context).load())
        // a failed import puts the file back
        PendingImport(context).restore(claimed)
        assertEquals("names.json", PendingImport(context).load()!!.first)
    }

    @Test
    fun theAddressOfThePickedFileGoesWithTheKeptCopy() {
        val picked = picked("names.json", good)
        PendingImport(context).take(context, picked)
        val claimed = PendingImport(context).claim()
        assertEquals(picked.toString(), claimed!!.uri)
        PendingImport(context).restore(claimed)
        assertEquals(picked.toString(), PendingImport(context).claim()!!.uri)
    }

    @Test
    fun clearForgetsTheAddressToo() {
        PendingImport(context).take(context, picked("names.json", good))
        PendingImport(context).clear()
        assertNull(PendingImport(context).claim())
        PendingImport(context).take(context, picked("other.json", good))
        assertEquals("other.json", PendingImport(context).load()!!.first)
    }

    @Test
    fun restoreWithoutAnAddressForgetsAnOldOne() {
        PendingImport(context).take(context, picked("names.json", good))
        val claimed = PendingImport(context).claim()!!
        File(context.filesDir, "pending-import.uri").writeText("content://stale/address", Charsets.UTF_8)
        PendingImport(context).restore(PendingImport.Claimed("names.json", claimed.bytes, claimed.file, null))
        assertNull(PendingImport(context).claim()!!.uri)
    }
}
