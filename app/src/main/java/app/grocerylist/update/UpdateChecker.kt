package app.grocerylist.update

import android.content.Context
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Release offered to the user: tag as shown ("v1.2.3"), notes, and the APK link (or the release page). */
data class Release(val tag: String, val notes: String, val link: String)

sealed interface Outcome {
    data class Newer(val release: Release) : Outcome
    data object UpToDate : Outcome
    data object Failed : Outcome
}

/** The only part of the app that goes online. It runs after a tap, or once a day if the user turned the switch on. */
object UpdateChecker {
    private const val REPOSITORY = "gregoriocordero/grocery-list-app"
    const val RELEASES_PAGE = "https://github.com/$REPOSITORY/releases"
    private const val API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"
    private const val MAX_BYTES = 1024 * 1024
    private const val MAX_NOTES = 4_000

    private const val PREFS = "updates"
    private const val KEY_LAST_CHECK = "lastCheckEpochMs"
    private const val KEY_LAST_REMINDER = "lastReminderEpochMs"
    private const val KEY_SKIPPED = "skippedVersion"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val WEEK_MS = 7 * DAY_MS

    /** "v1.2.3" or "1.2" -> [1, 2, 3] (missing parts are 0); anything else -> null. */
    fun parseVersion(tag: String): List<Int>? {
        val parts = tag.removePrefix("v").split(".")
        if (parts.size !in 1..3) return null
        val numbers = parts.map { part ->
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            part.toIntOrNull() ?: return null
        }
        return numbers + List(3 - numbers.size) { 0 }
    }

    /** True only when both versions parse and remote is strictly greater. */
    fun isNewer(remote: String, current: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val c = parseVersion(current) ?: return false
        return r.zip(c).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 }?.let { it > 0 } ?: false
    }

    /**
     * Reads the releases list and returns the highest version. Drafts, prereleases and tags that do not parse are
     * ignored. An empty list, or none left, gives null. Throws on broken JSON or a link outside the repository.
     */
    fun parseLatest(json: String): Release? {
        val releases = JSONArray(json)
        var best: JSONObject? = null
        for (i in 0 until releases.length()) {
            val o = releases.getJSONObject(i)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) continue
            val tag = o.optString("tag_name")
            if (parseVersion(tag) == null) continue
            if (best == null || isNewer(tag, best.optString("tag_name"))) best = o
        }
        return best?.let(::parseRelease)
    }

    private fun parseRelease(o: JSONObject): Release {
        val assets = o.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0))
            .mapNotNull { assets?.optJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") }
            ?.optString("browser_download_url")
            ?: ""
        // The dialog lays out the whole text at once.
        val notes = if (o.isNull("body")) "" else o.getString("body").take(MAX_NOTES)
        val link = apk.ifEmpty { o.getString("html_url") }
        // A browser would resolve "..", "%2e" or "\" to another repository; GitHub's own links need none of them.
        val path = link.removePrefix("https://github.com/$REPOSITORY/")
        require(path != link && ".." !in path && path.matches(Regex("[A-Za-z0-9._+~/-]+"))) { "Unexpected release link" }
        return Release(tag = o.getString("tag_name"), notes = notes, link = link)
    }

    private fun connect(): HttpURLConnection = URL(API).openConnection() as HttpURLConnection

    /** Highest release, or null when the repository has none (empty list, or HTTP 404). Throws on any other failure. */
    suspend fun fetchLatest(open: () -> HttpURLConnection = ::connect): Release? = withContext(Dispatchers.IO) {
        val conn = open()
        try {
            // A redirect is a failure, so the request cannot be sent on to another host.
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "grocery-list-app")
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            when (val code = conn.responseCode) {
                404 -> null
                200 -> parseLatest(conn.inputStream.use(::readLimited))
                else -> throw IOException("HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toString("UTF-8")
            if (out.size() + n > MAX_BYTES) throw IOException("Answer too large")
            out.write(buffer, 0, n)
        }
    }

    /** Installed version name from PackageManager, e.g. "0.1.0". */
    fun currentVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Runs a check now (manual or automatic) and records the attempt time. */
    suspend fun check(context: Context, fetch: suspend () -> Release? = { fetchLatest() }): Outcome {
        val now = System.currentTimeMillis()
        val outcome = try {
            val release = fetch()
            if (release != null && isNewer(release.tag, currentVersion(context))) Outcome.Newer(release) else Outcome.UpToDate
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.Failed
        } catch (e: StackOverflowError) {
            Outcome.Failed // org.json on deeply nested input
        }
        prefs(context).edit { putLong(KEY_LAST_CHECK, now) }
        return outcome
    }

    /** Daily automatic check (only when the switch is on): a release to offer, or null when not due, failed, up to date or skipped. */
    suspend fun autoCheck(context: Context, fetch: suspend () -> Release? = { fetchLatest() }): Release? {
        // "in": a date in the future (the clock was wrong then) does not count.
        if (System.currentTimeMillis() - time(context, KEY_LAST_CHECK) in 0 until DAY_MS) return null
        val newer = (check(context, fetch) as? Outcome.Newer)?.release ?: return null
        return newer.takeUnless { it.tag == runCatching { prefs(context).getString(KEY_SKIPPED, null) }.getOrNull() }
    }

    /** Weekly reminder, only while the automatic check is off: true when 7 days passed since the later of the last check and the last reminder. */
    fun shouldRemind(now: Long, lastCheck: Long, lastReminder: Long, autoOn: Boolean): Boolean {
        val last = maxOf(lastCheck, lastReminder)
        return !autoOn && last > 0 && now - last !in 0 until WEEK_MS
    }

    /** Start-time reminder decision. The first call (no check and no reminder yet) only records the date. */
    fun remindDue(context: Context, autoOn: Boolean, now: Long = System.currentTimeMillis()): Boolean {
        val lastCheck = time(context, KEY_LAST_CHECK)
        val lastReminder = time(context, KEY_LAST_REMINDER)
        if (lastCheck == 0L && lastReminder == 0L) {
            recordReminder(context, now)
            return false
        }
        return shouldRemind(now, lastCheck, lastReminder, autoOn)
    }

    /** The reminder was answered: the next one is due 7 days later. */
    fun recordReminder(context: Context, now: Long = System.currentTimeMillis()) {
        prefs(context).edit { putLong(KEY_LAST_REMINDER, now) }
    }

    /** "Later": hides this exact version from the automatic check. */
    fun skip(context: Context, tag: String) {
        prefs(context).edit { putString(KEY_SKIPPED, tag) }
    }

    /** A damaged value counts as missing. */
    private fun time(context: Context, key: String): Long = runCatching { prefs(context).getLong(key, 0L) }.getOrDefault(0L)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
