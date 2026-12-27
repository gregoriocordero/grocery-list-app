package app.grocerylist.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import app.grocerylist.R
import androidx.core.content.FileProvider
import app.grocerylist.shared.ListState
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.stock
import app.grocerylist.shared.visibleCategories
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The list as the file holds it: live categories and items in order, stock as its true total, cleaned for the reader. */
fun ListState.toListData(): ListData = ListData(
    name = name.value,
    categories = visibleCategories(this).map { categoryId ->
        CategoryData(
            name = categories.getValue(categoryId).name.value,
            items = itemsOf(this, categoryId).map { itemId ->
                val item = items.getValue(itemId)
                ItemData(item.name.value, item.unit.value, item.toBuy.value, item.buyQty.value, stock(this, itemId).total)
            },
        )
    },
).clean()

/** File names: characters a file system refuses become "-"; at most 60 code points of the base name. */
fun exportFileName(base: String, date: LocalDate): String {
    val cleaned = base.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '-' else it }.joinToString("").trim()
    val code = cleaned.codePoints().toArray().take(60).toIntArray()
    val stem = String(code, 0, code.size).trim().trimStart('.').ifEmpty { "list" }
    return "$stem-$date.json"
}

/** Export files live in the cache folder. Each new export deletes the old ones. */
class ExportFiles(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "exports")

    /**
     * Writes [file] as [name], deletes every other export, reads the written file back, and returns its content URI.
     * Null when the file does not read back as [file]: then the file is deleted and nothing may be shared.
     */
    fun write(name: String, file: ListFile): Uri? {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, name)
        try {
            target.writeBytes(ListFile.encode(file).toByteArray(Charsets.UTF_8))
            if (ListFile.readsBack(file, target.readBytes())) {
                return FileProvider.getUriForFile(app, "${app.packageName}.files", target)
            }
        } catch (e: java.io.IOException) {
            // A full disk: the half-written file goes, and the caller reports that nothing was exported.
        }
        target.delete()
        return null
    }

    /** Deletes every export older than [maxAgeMillis] (one day). Run at the start of the app: nothing should linger in the cache. */
    fun deleteOld(now: Long = System.currentTimeMillis(), maxAgeMillis: Long = DAY_MILLIS) {
        dir.listFiles()?.forEach { if (now - it.lastModified() > maxAgeMillis) it.delete() }
    }

    companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000

        fun share(context: Context, uri: Uri, title: String) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, title))
        }
    }
}

/** At most [limit] bytes of [input]: a large or foreign file is never read whole. */
internal fun readUpTo(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** A file picked for import: its name, and what it read as. Kept in private storage until the user taps a button. */
class PendingImport(context: Context) {
    private val dir = context.applicationContext.filesDir
    private val body = File(dir, "pending-import.json")
    private val name = File(dir, "pending-import.name")
    private val source = File(dir, "pending-import.uri")

    sealed interface Taken {
        data class Ok(val displayName: String) : Taken
        data class Refused(val problem: ListFile.Problem) : Taken
        data object Unreadable : Taken
        /** The file reads, but this phone could not keep it (a full disk). Nothing is kept. */
        data object NotKept : Taken
    }

    /** Reads [uri] (at most [ListFile.MAX_BYTES] plus one byte) and keeps it when it reads. Blocking: call off the main thread. */
    fun take(context: Context, uri: Uri): Taken {
        val resolver = context.contentResolver
        val bytes = try {
            resolver.openInputStream(uri)?.use { readUpTo(it, ListFile.MAX_BYTES + 1) } ?: return Taken.Unreadable
        } catch (e: java.io.IOException) {
            return Taken.Unreadable
        } catch (e: SecurityException) {
            return Taken.Unreadable
        }
        if (bytes.size > ListFile.MAX_BYTES) return Taken.Refused(ListFile.Problem.TOO_LARGE)
        val result = ListFile.read(bytes)
        if (result is ReadResult.Refused) return Taken.Refused(result.problem)
        val shown = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "file.json"
        try {
            source.delete() // an address left by an earlier pick must not point at this file
            body.writeBytes(bytes)
            name.writeText(shown.take(200), Charsets.UTF_8)
            source.writeText(uri.toString(), Charsets.UTF_8)
        } catch (e: java.io.IOException) {
            // A full disk: nothing half written stays, and the page says that the file could not be kept.
            clear()
            return Taken.NotKept
        }
        return Taken.Ok(shown.take(200))
    }

    /** The kept file read again, or null when none is kept. Refused files are never kept. */
    fun load(): Pair<String, ReadResult>? {
        if (!body.isFile || !name.isFile) return null
        return name.readText(Charsets.UTF_8) to ListFile.read(body.readBytes())
    }

    fun clear() {
        body.delete()
        name.delete()
        source.delete()
    }

    /** A kept file taken out for one import. [uri] is the picked file's address, null when it was not kept. [restore] puts it back when the import failed. */
    class Claimed internal constructor(val name: String, val bytes: ByteArray, val file: ListFile, val uri: String?)

    /**
     * Takes the kept file out, so that a second tap, a rotation or a new process cannot import it again. Null when no
     * readable file is kept. Taking it out is one step under a lock shared by all instances.
     */
    fun claim(): Claimed? = synchronized(LOCK) {
        if (!body.isFile || !name.isFile) return null
        val bytes = body.readBytes()
        val file = (ListFile.read(bytes) as? ReadResult.Ok)?.file ?: return null
        val shown = name.readText(Charsets.UTF_8)
        val uri = source.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        clear()
        Claimed(shown, bytes, file, uri)
    }

    /** Puts a claimed file back. False when that failed (a full disk): then nothing is kept and the caller still holds [claimed]. */
    fun restore(claimed: Claimed): Boolean = synchronized(LOCK) {
        try {
            body.writeBytes(claimed.bytes)
            name.writeText(claimed.name, Charsets.UTF_8)
            if (claimed.uri != null) source.writeText(claimed.uri, Charsets.UTF_8) else source.delete()
            true
        } catch (e: java.io.IOException) {
            clear()
            false
        }
    }

    private companion object {
        val LOCK = Any()
    }
}

/** Writes one list as a file and opens the share sheet. False when the list is gone or the file cannot be written. */
suspend fun exportList(context: Context, lists: Lists, listId: String): Boolean {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val state = lists.store.read(listId) ?: return@runCatching null
            ExportFiles(context).write(exportFileName(state.name.value, LocalDate.now()), ListFile.One(state.toListData()))
        }.getOrNull()
    } ?: return false
    ExportFiles.share(context, uri, context.getString(R.string.export_share_title))
    return true
}

/** Writes the template names as a file and opens the share sheet. False when the file cannot be written. */
suspend fun exportTemplate(context: Context, names: List<String>): Boolean {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            ExportFiles(context).write(exportFileName("template", LocalDate.now()), ListFile.Template(names))
        }.getOrNull()
    } ?: return false
    ExportFiles.share(context, uri, context.getString(R.string.export_share_title))
    return true
}

/** The content of a backup: every list on this phone and the template. */
suspend fun backupFile(lists: Lists, settings: PhoneSettings) =
    ListFile.Backup(settings.template(), lists.store.readAll().map { it.toListData() })

/** Writes every list on this phone and the template as one backup file. Null when the file cannot be written. Blocking. */
fun writeBackup(context: Context, lists: Lists, settings: PhoneSettings): Uri? = runCatching {
    val file = kotlinx.coroutines.runBlocking { backupFile(lists, settings) }
    ExportFiles(context).write(exportFileName("grocery-lists-backup", LocalDate.now()), file)
}.getOrNull()

/** Writes every list on this phone and the template as one backup file, then opens the share sheet. False when the file cannot be written. */
suspend fun exportBackup(context: Context, lists: Lists, settings: PhoneSettings): Boolean {
    val uri = withContext(Dispatchers.IO) { writeBackup(context, lists, settings) } ?: return false
    ExportFiles.share(context, uri, context.getString(R.string.backup_share_title))
    return true
}
