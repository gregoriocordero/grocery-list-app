package app.grocerylist.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File

// Version 1 stays until the first release: nothing is installed outside development yet.
@Database(
    entities = [
        ListRow::class,
        CategoryRow::class,
        ItemRow::class,
        TallyRow::class,
        CountRow::class,
        DeletedRow::class,
        AddRow::class,
        InvitationRow::class,
        RelayRow::class,
        LocalList::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun listDao(): ListDao
}

/** The one place that builds a database object. Pass any context; the application context is used. Opening is [openChecked]'s job. */
fun openAppDatabase(context: Context, name: String = "lists.db"): AppDatabase =
    Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
        .openHelperFactory(KeepDamagedFile())
        .build()

/** The database version of this app: a file with a higher one was written by a newer app. */
const val DATABASE_VERSION = 1

/**
 * Android's default for a damaged database file is to delete it. Lists must never go that way: the file stays, so that
 * it can still be saved, and the app says what is wrong. Everything else is Room's own open helper.
 */
private class KeepDamagedFile(private val real: SupportSQLiteOpenHelper.Factory = FrameworkSQLiteOpenHelperFactory()) :
    SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val inner = configuration.callback
        val keeping = object : SupportSQLiteOpenHelper.Callback(inner.version) {
            override fun onConfigure(db: SupportSQLiteDatabase) = inner.onConfigure(db)
            override fun onCreate(db: SupportSQLiteDatabase) = inner.onCreate(db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = inner.onUpgrade(db, oldVersion, newVersion)
            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = inner.onDowngrade(db, oldVersion, newVersion)
            override fun onOpen(db: SupportSQLiteDatabase) = inner.onOpen(db)
            override fun onCorruption(db: SupportSQLiteDatabase) {
                // Deliberately nothing: the default deletes the file.
            }
        }
        return real.create(
            SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(keeping)
                .noBackupDirectory(configuration.useNoBackupDirectory)
                .allowDataLossOnRecovery(false)
                .build(),
        )
    }
}

/** What opening the lists at the start of the app gave. */
sealed interface OpenResult {
    data class Opened(val db: AppDatabase) : OpenResult
    /** A full disk, an I/O error, a file that cannot be reached. Nothing was changed; trying again may work. */
    data object CannotOpen : OpenResult
    /** The file was written by a newer version of the app, or has another schema. Nothing was changed. */
    data object Newer : OpenResult
    /** The file is not a readable database. It is still there. */
    data object Damaged : OpenResult
}

/**
 * Opens the database file and says what is wrong when it cannot. Blocking: call off the main thread. Never deletes,
 * creates anew or changes a file that exists: a failed open leaves it as it was.
 */
fun openChecked(context: Context, name: String = "lists.db"): OpenResult {
    val file = context.applicationContext.getDatabasePath(name)
    if (file.exists()) {
        when (peek(file)) {
            Peek.Damaged -> return OpenResult.Damaged
            Peek.Unreachable -> return OpenResult.CannotOpen
            Peek.Newer -> return OpenResult.Newer
            Peek.Fine -> Unit
        }
    }
    // Only a file that passed the check above, and before Room touches it.
    DatabaseBackup.backupBeforeUpdate(context.applicationContext, file)
    val db = openAppDatabase(context, name)
    return try {
        db.openHelper.writableDatabase
        OpenResult.Opened(db)
    } catch (e: SQLiteDatabaseCorruptException) {
        runCatching { db.close() }
        OpenResult.Damaged
    } catch (e: SQLiteException) {
        runCatching { db.close() }
        OpenResult.CannotOpen
    } catch (e: IllegalStateException) {
        // Room: the schema is not the one this app knows (a newer or other version).
        runCatching { db.close() }
        OpenResult.Newer
    }
}

private enum class Peek { Fine, Newer, Damaged, Unreachable }

/** Reads the file's version number without Room, read-only, and with an error handler that never deletes. */
private fun peek(file: File): Peek {
    var db: SQLiteDatabase? = null
    return try {
        db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { /* never delete a damaged file */ }
        val version = db.version
        // The first page of a file that is not a database fails here, not at open.
        db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
        if (version > DATABASE_VERSION) Peek.Newer else Peek.Fine
    } catch (e: SQLiteDatabaseCorruptException) {
        Peek.Damaged
    } catch (e: SQLiteException) {
        Peek.Unreachable
    } finally {
        runCatching { db?.close() }
    }
}
