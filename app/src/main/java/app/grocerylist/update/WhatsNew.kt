package app.grocerylist.update

import android.content.Context
import android.os.Build

/**
 * What's new after an update: the store changelog of each version, packed in the APK as assets/changelogs/<locale>/<versionCode>.txt
 * (copied from fastlane/metadata by app/build.gradle.kts). Offline; nothing is sent.
 */
object WhatsNew {
    private const val PREFS = "whats_new"
    private const val KEY_SEEN = "versionCode"

    data class Note(val code: Long, val text: String)

    /** Version code as in build.gradle.kts (major*10000 + minor*100 + patch) -> "0.3.1". */
    fun versionName(code: Long): String = "${code / 10_000}.${code / 100 % 100}.${code % 100}"

    /**
     * Version codes whose notes to show, newest first. [stored] is the last code seen, null when none is: a new
     * installation then shows nothing, an update from a version without this feature only the installed one.
     */
    fun pending(stored: Long?, installed: Long, newInstall: Boolean, available: Set<Long>): List<Long> = when {
        stored == null -> if (newInstall || installed !in available) emptyList() else listOf(installed)
        else -> available.filter { it > stored && it <= installed }.sortedDescending()
    }

    /**
     * The notes to show at this start, in Italian on an Italian phone, else in English. With nothing to show, and on a
     * first start ([welcomed] false), the installed version is stored at once.
     */
    fun atStart(context: Context, welcomed: Boolean): List<Note> {
        val notes = try {
            if (welcomed) notes(context) else emptyList()
        } catch (e: Exception) {
            // A missing or damaged text must not stop the start.
            emptyList()
        }
        if (notes.isEmpty()) markSeen(context)
        return notes
    }

    private fun notes(context: Context): List<Note> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = if (prefs.contains(KEY_SEEN)) prefs.getLong(KEY_SEEN, 0L) else null
        val folder = if (context.resources.configuration.locales[0].language == "it") "changelogs/it-IT" else "changelogs/en-US"
        val available = context.assets.list(folder).orEmpty().mapNotNull { it.removeSuffix(".txt").toLongOrNull() }.toSet()
        return pending(stored, installedCode(context), info.firstInstallTime == info.lastUpdateTime, available).map { code ->
            Note(code, context.assets.open("$folder/$code.txt").bufferedReader().use { it.readText().trim() })
        }
    }

    /** Stores the installed version code: its notes are not shown again. */
    fun markSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_SEEN, installedCode(context)).apply()
    }

    private fun installedCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }
}
