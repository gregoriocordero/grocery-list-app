package app.grocerylist.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.grocerylist.data.ListData
import app.grocerylist.data.ListFile
import app.grocerylist.data.ReadResult
import app.grocerylist.sync.SyncWork
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ReadableByteChannel
import java.nio.channels.WritableByteChannel
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

/** Serves one file of the test; a missing file or a taken permission fail as a real provider does. */
class OneFileProvider : ContentProvider() {
    companion object {
        val URI: Uri = Uri.parse("content://autobackup.test/backup.json")
        lateinit var file: File
        var denied = false
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (denied) throw SecurityException("permission taken away")
        if (!file.exists()) throw FileNotFoundException("deleted")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
        if (file.exists()) MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("backup.json")) } else null
    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

/** A backup as a later version of the app would mark it. */
fun newerBackupBytes() = ListFile.encode(ListFile.Backup(emptyList(), emptyList()))
    .replace(Regex("(\"version\"\\s*:\\s*)\\d+"), "$199").toByteArray()

@RunWith(RobolectricTestRunner::class)
class AutoBackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri = OneFileProvider.URI
    private val old = ByteArray(100_000) { 'x'.code.toByte() }

    @Before
    fun setUp() {
        Robolectric.setupContentProvider(OneFileProvider::class.java, "autobackup.test")
        OneFileProvider.file = File(context.cacheDir, "target.json").apply { writeBytes(old) }
        OneFileProvider.denied = false
        // WorkManager's singleton outlives a test.
        WorkManager.getInstance(context).run { cancelAllWork().result.get(); pruneWork().result.get() }
    }

    private fun infos(name: String) = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    @Test
    fun `off by default, with nothing scheduled`() {
        assertEquals(BackupEvery.OFF, AutoBackup.frequency(context))
        AutoBackup.ensureScheduled(context)
        assertEquals(emptyList<WorkInfo>(), infos(AutoBackup.WORK))
    }

    @Test
    fun `its schedule is separate from the sync one`() {
        SyncWork.setSharing(context, true)
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        AutoBackup.setFrequency(context, BackupEvery.MONTHLY)
        assertEquals(30L * 24 * 60 * 60 * 1000, infos(AutoBackup.WORK).single().periodicityInfo!!.repeatIntervalMillis)
        AutoBackup.setFrequency(context, BackupEvery.OFF)
        assertEquals(listOf(WorkInfo.State.CANCELLED), infos(AutoBackup.WORK).map { it.state })
        assertEquals(listOf(WorkInfo.State.ENQUEUED), infos(SyncWork.NAME).map { it.state })
        assertNull(AutoBackup.uri(context))
    }

    @Test
    fun `a run replaces the longer old content with a whole backup`() = runBlocking {
        AutoBackup.enable(context, BackupEvery.WEEKLY, uri)
        assertTrue(AutoBackup.run(context))
        val read = ListFile.read(OneFileProvider.file.readBytes())
        assertTrue((read as ReadResult.Ok).file is ListFile.Backup)
        assertNotNull(AutoBackup.lastSuccess(context))
        assertNull(AutoBackup.lastFailure(context))
    }

    @Test
    fun `a deleted file and a permission taken away are recorded, and the last success stays`() = runBlocking {
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        assertTrue(AutoBackup.run(context))
        val success = AutoBackup.lastSuccess(context)
        OneFileProvider.denied = true
        assertFalse(AutoBackup.run(context))
        assertNotNull(AutoBackup.lastFailure(context))
        OneFileProvider.denied = false
        OneFileProvider.file.delete()
        assertFalse(AutoBackup.run(context))
        assertEquals(success, AutoBackup.lastSuccess(context))
    }

    @Test
    fun `a database that does not open is a failure and the file is not touched`() = runBlocking {
        context.getDatabasePath("lists.db").mkdirs()
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        assertFalse(AutoBackup.run(context))
        assertNotNull(AutoBackup.lastFailure(context))
        assertArrayEquals(old, OneFileProvider.file.readBytes())
    }

    @Test
    fun `a run whose caller thread never continues does not keep the lock`() {
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        // Runs the first block and holds back every later one, as a paused main thread does.
        val held = ConcurrentLinkedQueue<Runnable>()
        val stuck = object : CoroutineDispatcher() {
            private var started = false
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (started) {
                    held.add(block)
                } else {
                    started = true
                    block.run()
                }
            }
        }
        CoroutineScope(stuck).launch { AutoBackup.run(context) }
        try {
            while (AutoBackup.lastSuccess(context) == null) Thread.sleep(10)
            assertTrue(runBlocking { withTimeout(10_000) { AutoBackup.run(context) } })
        } finally {
            // The lock is shared by all tests: let the first run end.
            while (held.isNotEmpty() || AutoBackup.lastSuccess(context) == null) held.poll()?.run()
        }
    }

    private fun backupBytes(vararg names: String) =
        ListFile.encode(ListFile.Backup(emptyList(), names.map { ListData(it, emptyList()) })).toByteArray()

    @Test
    fun `an app without lists never replaces a backup with lists`() = runBlocking {
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        assertTrue(AutoBackup.run(context))
        val success = AutoBackup.lastSuccess(context)
        // The file fills with lists after it was picked: it is read again at each run.
        val full = backupBytes("Weekend")
        OneFileProvider.file.writeBytes(full)
        assertFalse(AutoBackup.run(context))
        assertArrayEquals(full, OneFileProvider.file.readBytes())
        assertEquals(success, AutoBackup.lastSuccess(context))
        assertNull(AutoBackup.lastFailure(context))
        assertNotNull(AutoBackup.kept(context))
        // A backup without lists holds nothing to lose.
        OneFileProvider.file.writeBytes(backupBytes())
        assertTrue(AutoBackup.run(context))
        assertNull(AutoBackup.kept(context))
    }

    @Test
    fun `an app without lists never replaces a backup from a newer version`() = runBlocking {
        AutoBackup.enable(context, BackupEvery.DAILY, uri)
        val newer = newerBackupBytes()
        assertEquals(ReadResult.Refused(ListFile.Problem.NEWER_VERSION), ListFile.read(newer))
        OneFileProvider.file.writeBytes(newer)
        assertFalse(AutoBackup.run(context))
        assertArrayEquals(newer, OneFileProvider.file.readBytes())
        assertNotNull(AutoBackup.kept(context))
    }

    @Test
    fun `a full disk leaves the old content whole`() {
        val file = File(context.cacheDir, "full.json").apply { writeText("old content") }
        RandomAccessFile(file, "rw").use { raf ->
            assertThrows(IOException::class.java) { AutoBackup.overwrite(FullDisk(raf.channel), ByteArray(5000) { 1 }) }
        }
        assertEquals("old content", file.readText())
    }

    @Test
    fun `a full disk leaves a readable backup where the file cannot be cut`() {
        val old = backupBytes("Weekend")
        val file = File(context.cacheDir, "nocut.json").apply { writeBytes(old) }
        RandomAccessFile(file, "rw").use { raf ->
            assertThrows(IOException::class.java) { AutoBackup.overwrite(FullDisk(raf.channel, cuts = false), ByteArray(5000) { 1 }) }
        }
        val after = file.readBytes()
        assertArrayEquals(old, after.copyOf(old.size))
        assertEquals("Weekend", ((ListFile.read(after) as ReadResult.Ok).file as ListFile.Backup).lists.single().name)
    }

    @Test
    fun `a file that cannot be cut is left to the truncating write`() {
        val file = File(context.cacheDir, "nocut2.json").apply { writeText("old content") }
        RandomAccessFile(file, "rw").use { assertFalse(AutoBackup.overwrite(NoCut(it.channel), "tiny".toByteArray())) }
        // Nothing to cut: in place is enough.
        RandomAccessFile(file, "rw").use { assertTrue(AutoBackup.overwrite(NoCut(it.channel), ByteArray(50) { 2 })) }
    }

    @Test
    fun `overwrite leaves exactly the new bytes, longer or shorter`() {
        val file = File(context.cacheDir, "o.json").apply { writeText("old content") }
        for (text in listOf("a much longer new content than before", "tiny")) {
            RandomAccessFile(file, "rw").use { AutoBackup.overwrite(it.channel, text.toByteArray()) }
            assertEquals(text, file.readText())
        }
    }
}

/** A disk that is full after half of the first write past the end of the file. Writing inside the file works. */
private class FullDisk(private val real: FileChannel, private val cuts: Boolean = true) : ForwardChannel(real) {
    private var full = false
    override fun write(src: ByteBuffer, position: Long): Int {
        if (position + src.remaining() <= real.size()) return real.write(src, position)
        if (full) throw IOException("No space left on device")
        full = true
        val half = src.slice()
        half.limit(half.remaining() / 2)
        val n = real.write(half, position)
        src.position(src.position() + n)
        return n
    }
    override fun truncate(size: Long): FileChannel = apply { if (cuts) real.truncate(size) else throw IOException("cannot cut") }
}

/** A descriptor that writes but cannot cut its file. */
private class NoCut(private val real: FileChannel) : ForwardChannel(real) {
    override fun write(src: ByteBuffer, position: Long) = real.write(src, position)
    override fun truncate(size: Long): FileChannel = if (size < real.size()) throw IOException("cannot cut") else this
}

private abstract class ForwardChannel(private val real: FileChannel) : FileChannel() {
    override fun size() = real.size()
    override fun force(metaData: Boolean) = real.force(metaData)
    override fun read(dst: ByteBuffer) = throw UnsupportedOperationException()
    override fun read(dsts: Array<out ByteBuffer>, offset: Int, length: Int) = throw UnsupportedOperationException()
    override fun read(dst: ByteBuffer, position: Long) = throw UnsupportedOperationException()
    override fun write(src: ByteBuffer) = throw UnsupportedOperationException()
    override fun write(srcs: Array<out ByteBuffer>, offset: Int, length: Int) = throw UnsupportedOperationException()
    override fun position() = throw UnsupportedOperationException()
    override fun position(newPosition: Long) = throw UnsupportedOperationException()
    override fun transferTo(position: Long, count: Long, target: WritableByteChannel) = throw UnsupportedOperationException()
    override fun transferFrom(src: ReadableByteChannel, position: Long, count: Long) = throw UnsupportedOperationException()
    override fun map(mode: MapMode, position: Long, size: Long): MappedByteBuffer = throw UnsupportedOperationException()
    override fun lock(position: Long, size: Long, shared: Boolean): FileLock = throw UnsupportedOperationException()
    override fun tryLock(position: Long, size: Long, shared: Boolean): FileLock = throw UnsupportedOperationException()
    override fun implCloseChannel() = Unit
}
