package app.grocerylist.sync

import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteOutOfMemoryException
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.IOException

/** A write that failed for want of disk space or an I/O error. Every step of the sharing code is written to be repeated, so the next round or check retries it. */
fun isDiskFailure(e: Throwable): Boolean = isStorageError(e) || isRollbackAfterFullDisk(e) ||
    listOfNotNull(e.cause).plus(e.suppressed).any { isStorageError(it) }

private fun isStorageError(e: Throwable): Boolean = e is SQLiteFullException || e is SQLiteDiskIOException || e is SQLiteCantOpenDatabaseException ||
    e is SQLiteReadOnlyDatabaseException || e is SQLiteOutOfMemoryException || e is IOException

// A full disk makes SQLite roll back by itself; Android's endTransaction then fails with this plain error and hides the full-disk one.
private fun isRollbackAfterFullDisk(e: Throwable): Boolean =
    e.javaClass == SQLiteException::class.java && e.message?.contains("cannot rollback", ignoreCase = true) == true

/** The handler of the app's scope: a disk failure ends the work quietly (the stored state is the old one); any other error still ends the app as before. */
val quietDiskFailure = CoroutineExceptionHandler { _, e ->
    if (!isDiskFailure(e)) Thread.currentThread().let { it.uncaughtExceptionHandler?.uncaughtException(it, e) }
}
