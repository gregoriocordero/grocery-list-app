package app.grocerylist.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grocerylist.GroceryApp
import app.grocerylist.data.ListFile
import app.grocerylist.data.OpenResult
import app.grocerylist.data.ReadResult
import app.grocerylist.data.backupFile
import app.grocerylist.data.readUpTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit

enum class BackupEvery(val days: Long) { OFF(0), DAILY(1), WEEKLY(7), MONTHLY(30) }

/**
 * Automatic backup: one file the user picked, replaced by a periodic work of its own. WorkManager, not a JobService:
 * the sync uses WorkManager already, which hands out JobScheduler ids itself, so a job with a fixed id could collide.
 * The prefs file is left out of Android's backup and phone transfer with all the others: the file address stays here.
 */
object AutoBackup {
    const val WORK = "grocery-auto-backup"
    const val PREFS = "auto_backup"

    private const val KEY_FREQUENCY = "frequency"
    private const val KEY_URI = "uri"
    private const val KEY_LAST_SUCCESS = "last_success"
    private const val KEY_LAST_FAILURE = "last_failure"
    private const val KEY_KEPT = "kept"
    private const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun frequency(context: Context): BackupEvery {
        val name = prefs(context).getString(KEY_FREQUENCY, null)
        return BackupEvery.entries.firstOrNull { it.name == name } ?: BackupEvery.OFF
    }

    fun uri(context: Context): Uri? = prefs(context).getString(KEY_URI, null)?.let(Uri::parse)

    fun lastSuccess(context: Context): Long? = prefs(context).getLong(KEY_LAST_SUCCESS, 0L).takeIf { it > 0 }

    fun lastFailure(context: Context): Long? = prefs(context).getLong(KEY_LAST_FAILURE, 0L).takeIf { it > 0 }

    /** When a run last left the file alone because this phone has no lists and the file does; null after any other run. */
    fun kept(context: Context): Long? = prefs(context).getLong(KEY_KEPT, 0L).takeIf { it > 0 }

    /** For a file of a later version of the app: how many lists it holds is unknown. */
    internal const val NEWER = -1

    /** The lists of the backup in [uri], or [NEWER]; 0 for what is not a backup. Throws when the file cannot be opened. Blocking. */
    internal fun listsIn(context: Context, uri: Uri): Int {
        val bytes = context.contentResolver.openInputStream(uri)?.use { readUpTo(it, ListFile.MAX_BYTES + 1) }
            ?: throw IOException("cannot open")
        val read = ListFile.read(bytes)
        if (read == ReadResult.Refused(ListFile.Problem.NEWER_VERSION)) return NEWER
        return ((read as? ReadResult.Ok)?.file as? ListFile.Backup)?.lists?.size ?: 0
    }

    /** Keeps [uri] and schedules; the caller runs the first backup. Throws SecurityException when no write access was granted. */
    fun enable(context: Context, every: BackupEvery, uri: Uri) {
        require(every != BackupEvery.OFF)
        context.contentResolver.takePersistableUriPermission(uri, RW)
        uri(context)?.takeIf { it != uri }?.let { release(context, it) }
        prefs(context).edit().clear().putString(KEY_FREQUENCY, every.name).putString(KEY_URI, uri.toString()).apply()
        schedule(context, every, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    /** Another frequency keeps the file; OFF cancels the work and forgets the file. */
    fun setFrequency(context: Context, every: BackupEvery) {
        if (every == BackupEvery.OFF) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            uri(context)?.let { release(context, it) }
            prefs(context).edit().clear().apply()
        } else if (uri(context) != null) {
            prefs(context).edit().putString(KEY_FREQUENCY, every.name).apply()
            schedule(context, every, ExistingPeriodicWorkPolicy.UPDATE)
        }
    }

    /** At the start of the app: puts a lost schedule back and leaves an existing one alone. */
    fun ensureScheduled(context: Context) {
        val every = frequency(context)
        if (every != BackupEvery.OFF && uri(context) != null) schedule(context, every, ExistingPeriodicWorkPolicy.KEEP)
    }

    private fun schedule(context: Context, every: BackupEvery, policy: ExistingPeriodicWorkPolicy) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK,
            policy,
            PeriodicWorkRequestBuilder<AutoBackupWorker>(every.days, TimeUnit.DAYS)
                .setInitialDelay(every.days, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build(),
        )
    }

    private val runLock = Mutex()

    /**
     * Writes the backup into the picked file and reads it back. The content is made and checked in memory first, so
     * a database that does not open or an export that fails leaves the file untouched. False and recorded on failure.
     * False too, and recorded apart, when there are no lists here and the file holds some: it is not replaced.
     */
    suspend fun run(context: Context): Boolean = withContext(Dispatchers.IO) {
        // The lock inside: a caller on the main thread that does not continue must not keep it.
        runLock.withLock {
            val uri = uri(context) ?: return@withLock false
            // Null: the file was left as it is, on purpose.
            val ok: Boolean? = try {
                write(context.applicationContext as GroceryApp, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            // Off or another file while this ran: the result belongs to nothing.
            if (uri(context) == uri) {
                val key = when (ok) {
                    true -> KEY_LAST_SUCCESS
                    false -> KEY_LAST_FAILURE
                    null -> KEY_KEPT
                }
                prefs(context).edit().remove(KEY_KEPT).putLong(key, System.currentTimeMillis()).commit()
            }
            ok == true
        }
    }

    private suspend fun write(app: GroceryApp, uri: Uri): Boolean? {
        if (app.open() !is OpenResult.Opened) return false
        val file = backupFile(app.lists, app.settings)
        if (file.lists.isEmpty() && listsIn(app, uri) != 0) return null
        val bytes = ListFile.encode(file).toByteArray(Charsets.UTF_8)
        if (!ListFile.readsBack(file, bytes)) return false
        return withContext(NonCancellable) {
            val resolver = app.contentResolver
            // A real file can be overwritten in place; a provider that only streams gets a truncating write.
            val descriptor = runCatching { resolver.openFileDescriptor(uri, "rw") }.getOrNull()
            val inPlace = descriptor?.use { d ->
                d.statSize >= 0 && FileOutputStream(d.fileDescriptor).channel.use { overwrite(it, bytes) }
            } == true
            if (!inPlace) (resolver.openOutputStream(uri, "wt") ?: throw IOException("cannot open")).use { it.write(bytes) }
            resolver.openInputStream(uri)?.use { it.readBytes() }.contentEquals(bytes)
        }
    }

    /**
     * Replaces the content without emptying the file first. What goes past the old end is written first: on a full
     * disk that fails while the old content is still whole. False when the file cannot be cut to the new length.
     * shortcut: the app dying during the second write leaves a mix of old and new; a rename needs a folder permission.
     */
    internal fun overwrite(channel: FileChannel, bytes: ByteArray): Boolean {
        val old = channel.size()
        fun put(from: Int, to: Int) {
            val buffer = ByteBuffer.wrap(bytes, from, to - from)
            while (buffer.hasRemaining()) channel.write(buffer, buffer.position().toLong())
        }
        val kept = minOf(old, bytes.size.toLong()).toInt()
        try {
            put(kept, bytes.size)
            channel.force(true)
        } catch (e: IOException) {
            try {
                channel.truncate(old)
            } catch (refused: IOException) {
                // Spaces after a backup are still that backup, and they need no new room.
                val blank = ByteBuffer.wrap(ByteArray((channel.size() - old).toInt()) { ' '.code.toByte() })
                while (blank.hasRemaining()) channel.write(blank, old + blank.position())
            }
            throw e
        }
        put(0, kept)
        try {
            channel.truncate(bytes.size.toLong())
        } catch (e: IOException) {
            return false
        }
        channel.force(true)
        return true
    }

    private fun release(context: Context, uri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(uri, RW)
        } catch (e: SecurityException) {
            // Already released or never granted.
        }
    }
}

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // A failure is recorded and shown in Settings; the next period tries again.
        if (AutoBackup.frequency(applicationContext) != BackupEvery.OFF) AutoBackup.run(applicationContext)
        return Result.success()
    }
}
