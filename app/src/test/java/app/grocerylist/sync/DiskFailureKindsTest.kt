package app.grocerylist.sync

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.data.AppDatabase
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.random.Random
import org.junit.rules.TemporaryFolder
import org.junit.Rule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import java.io.IOException
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import android.database.sqlite.SQLiteOutOfMemoryException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteCantOpenDatabaseException
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which errors the app's scope may drop without a word. */
@RunWith(RobolectricTestRunner::class)
class DiskFailureKindsTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The quiet handler is for a full disk. A broken database rule is a bug of the app and must be seen. */
    @Test
    fun aConstraintErrorIsNotADiskFailure() {
        assertFalse(isDiskFailure(SQLiteConstraintException("UNIQUE constraint failed")))
    }

    @Test
    fun theStorageErrorsAreDiskFailures() {
        listOf(
            SQLiteFullException(), SQLiteDiskIOException(), SQLiteCantOpenDatabaseException(),
            SQLiteReadOnlyDatabaseException(), SQLiteOutOfMemoryException(), IOException(),
        ).forEach { assertTrue(it.toString(), isDiskFailure(it)) }
        assertFalse(isDiskFailure(SQLiteException()))
    }

    /** A full disk: SQLite rolls back alone, then endTransaction's ROLLBACK fails with this plain error, which hides the full-disk one. */
    @Test
    fun theRollbackErrorAfterAFullDiskIsADiskFailure() {
        assertTrue(isDiskFailure(SQLiteException("cannot rollback - no transaction is active (code 1 SQLITE_ERROR)")))
        assertTrue(isDiskFailure(SQLiteException("Cannot Rollback")))
        assertFalse(isDiskFailure(SQLiteException("no such table: x")))
        assertFalse(isDiskFailure(SQLiteConstraintException("cannot rollback")))
    }

    /** One level of cause or suppressed exception counts when it is a storage error. */
    @Test
    fun aStorageErrorInTheCauseOrSuppressedCounts() {
        assertTrue(isDiskFailure(RuntimeException("wrapped", SQLiteFullException())))
        assertTrue(isDiskFailure(RuntimeException("wrapped").apply { addSuppressed(SQLiteFullException()) }))
        assertFalse(isDiskFailure(RuntimeException("wrapped", SQLiteConstraintException())))
    }

    /** What a Room transaction on a full disk throws, made real: the page limit makes the write fail with SQLITE_FULL. */
    @Test
    fun aFullDiskInARoomTransactionIsCaughtAsADiskFailure() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TABLE filler (x BLOB)")
            val pages = sql.query("PRAGMA page_count").use { it.moveToFirst(); it.getLong(0) }
            sql.query("PRAGMA max_page_count = $pages").use { it.moveToFirst() }
            val thrown = runCatching {
                db.runInTransaction { sql.execSQL("INSERT INTO filler VALUES (zeroblob(1048576))") }
            }.exceptionOrNull()
            println("FINDING class=${thrown?.javaClass?.name} message=${thrown?.message} cause=${thrown?.cause?.javaClass?.name} suppressed=${thrown?.suppressed?.map { it.javaClass.name }}")
            assertNotNull(thrown)
            assertTrue(thrown.toString(), isDiskFailure(thrown!!))
        } finally {
            db.close()
        }
    }

    /** The round's quiet ending is for the disk only. */
    @Test
    fun aRoundDoesNotSwallowABrokenDatabaseRule() {
        val c = Cluster(tmp.root, Cluster.ctx(), FakeRelays(Random(5)), 5) { 1_800_000_000L }.also { it.setUp() }
        val sql = c.phones[1].db.openHelper.writableDatabase
        for (op in listOf("INSERT", "UPDATE")) sql.execSQL("CREATE TRIGGER no_$op BEFORE $op ON local_lists BEGIN SELECT RAISE(ABORT, 'broken rule'); END")
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { c.phones[1].sync.round(c.listId, emptyList()) } }
    }
}
