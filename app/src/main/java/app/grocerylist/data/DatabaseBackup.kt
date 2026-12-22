package app.grocerylist.data

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/**
 * The safety copy: before a newer version of the app opens the database, its files are copied to
 * filesDir/db-backups/<previous versionCode>/. Only the database: the key file is elsewhere and is never copied.
 * Deleting a list removes every copy ([deleteCopies]), so that "deleted from this phone" stays true.
 */
object DatabaseBackup {
    private const val PREFS = "db_guard"
    private const val KEY_LAST = "lastVersionCode"
    private const val KEEP = 3
    private const val TAG = "DatabaseBackup"

    private fun root(context: Context) = File(context.filesDir, "db-backups")

    /** Call before Room opens [dbFile]. Never throws. A copy that fails is not tried again. */
    fun backupBeforeUpdate(context: Context, dbFile: File) {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // A database without a stored versionCode comes from a version before this copy existed.
            val last = prefs.getLong(KEY_LAST, if (dbFile.exists()) 0L else current)
            // A copy that fails still stores the version: the next start would copy the changed database under the old name.
            if (dbFile.exists() && last < current) {
                runCatching { copy(dbFile, root(context), last) }.onFailure { Log.w(TAG, "No safety copy", it) }
            }
            if (!prefs.contains(KEY_LAST) || last != current) prefs.edit().putLong(KEY_LAST, current).commit()
        } catch (e: Exception) {
            Log.w(TAG, "No safety copy", e)
        }
    }

    /** All or nothing: the files go to a ".partial" folder that gets its name only when every one is there. */
    private fun copy(dbFile: File, root: File, versionCode: Long) {
        val partial = File(root, "$versionCode.partial")
        try {
            // A leftover of a start that was killed in the middle.
            root.listFiles { f -> f.name.endsWith(".partial") }?.forEach { it.deleteRecursively() }
            check(partial.mkdirs()) { "no folder" }
            for (suffix in listOf("", "-wal", "-shm")) {
                val source = File(dbFile.path + suffix)
                if (source.exists()) source.copyTo(File(partial, source.name))
            }
            val target = File(root, versionCode.toString())
            target.deleteRecursively()
            check(partial.renameTo(target)) { "no rename" }
            root.listFiles { f -> f.name.toLongOrNull() != null }
                ?.sortedByDescending { it.name.toLong() }?.drop(KEEP)?.forEach { it.deleteRecursively() }
        } finally {
            partial.deleteRecursively()
        }
    }

    /** Removes every copy: a list that is deleted must not live on in one. */
    fun deleteCopies(context: Context) {
        root(context).deleteRecursively()
    }
}
