package app.grocerylist.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner

/** Invented release JSON and an injected connection: nothing here reaches the network. */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val repo = "https://github.com/gregoriocordero/grocery-list-app"
    private val day = 24L * 60 * 60 * 1000

    private fun release(tag: String, extra: String = "") = """{"tag_name":"$tag","html_url":"$repo/releases/tag/$tag"$extra,"assets":[]}"""

    private class Fake(private val code: Int, private val body: String = "") : HttpURLConnection(URL("https://example.invalid")) {
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    private fun fetch(conn: Fake) = runBlocking { UpdateChecker.fetchLatest { conn } }

    @Test
    fun `versions compare by number and garbage is never newer`() {
        assertEquals(listOf(1, 2, 0), UpdateChecker.parseVersion("v1.2"))
        listOf("", "v", "1.2.3.4", "1..2", "1.a", "-1", "1.0-beta", "99999999999999").forEach { assertNull(it, UpdateChecker.parseVersion(it)) }
        assertTrue(UpdateChecker.isNewer("v0.10.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewer("v0.1.0", "0.1.0"))
        assertFalse(UpdateChecker.isNewer("latest", "0.1.0"))
    }

    @Test
    fun `the highest version wins, drafts and prereleases are ignored`() {
        val json = "[${release("v0.2.0")},${release("v0.3.0")},${release("v9.0.0", ",\"draft\":true")},${release("v8.0.0", ",\"prerelease\":true")}]"
        assertEquals("v0.3.0", UpdateChecker.parseLatest(json)!!.tag)
        assertNull(UpdateChecker.parseLatest("[]"))
    }

    @Test
    fun `the APK link is taken, and a link outside the repository is refused`() {
        fun json(link: String) = """[{"tag_name":"v0.2.0","body":null,"html_url":"$repo/x","assets":[{"name":"a.apk","browser_download_url":"$link"}]}]"""
        assertEquals(Release("v0.2.0", "", "$repo/a.apk"), UpdateChecker.parseLatest(json("$repo/a.apk")))
        listOf(
            "https://example.invalid/a.apk", "$repo-other/a.apk", "http://github.com/gregoriocordero/grocery-list-app/a.apk",
            // The browser resolves these to another repository.
            "$repo/../../other/app/a.apk", "$repo/%2e%2e/%2e%2e/other/app/a.apk", "$repo/..\\\\..\\\\other/a.apk", "$repo/.\\t./.\\t./other/a.apk",
        ).forEach {
            assertThrows(it, IllegalArgumentException::class.java) { UpdateChecker.parseLatest(json(it)) }
        }
    }

    /** Every field the public releases list sends for one release with one asset (read on 2026-12-22); values invented. */
    @Test
    fun `an installed 0_1_0 is offered v0_2_0 from an answer in GitHub's form`() = runBlocking<Unit> {
        val api = "https://api.github.com/repos/gregoriocordero/grocery-list-app"
        val apk = "$repo/releases/download/v0.2.0/grocery-list-0.2.0.apk"
        val user = """{"login":"someone","id":1,"node_id":"U_x","avatar_url":"https://avatars.githubusercontent.com/u/1?v=4",""" +
            """"gravatar_id":"","url":"https://api.github.com/users/someone","html_url":"https://github.com/someone",""" +
            """"type":"User","user_view_type":"public","site_admin":false}"""
        val json = """[{"url":"$api/releases/1","assets_url":"$api/releases/1/assets",
            "upload_url":"https://uploads.github.com/repos/gregoriocordero/grocery-list-app/releases/1/assets{?name,label}",
            "html_url":"$repo/releases/tag/v0.2.0","id":1,"author":$user,"node_id":"RE_x","tag_name":"v0.2.0",
            "target_commitish":"main","name":"Grocery List 0.2.0","draft":false,"immutable":false,"prerelease":false,
            "created_at":"2027-01-01T10:00:00Z","updated_at":"2027-01-01T10:00:00Z","published_at":"2027-01-01T10:00:00Z",
            "assets":[{"url":"$api/releases/assets/2","id":2,"node_id":"RA_x","name":"grocery-list-0.2.0.apk","label":null,
              "uploader":$user,"content_type":"application/vnd.android.package-archive","state":"uploaded","size":12000000,
              "digest":"sha256:00","download_count":0,"created_at":"2027-01-01T10:00:00Z","updated_at":"2027-01-01T10:00:00Z",
              "browser_download_url":"$apk"}],
            "tarball_url":"$api/tarball/v0.2.0","zipball_url":"$api/zipball/v0.2.0",
            "body":"Line one.\r\n\r\n- Line two","reactions":{"url":"$api/releases/1/reactions","total_count":0}}]"""
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).versionName = "0.1.0"
        val outcome = UpdateChecker.check(context) { UpdateChecker.fetchLatest { Fake(200, json) } }
        assertEquals("0.1.0", UpdateChecker.currentVersion(context))
        assertEquals(Outcome.Newer(Release("v0.2.0", "Line one.\r\n\r\n- Line two", apk)), outcome)
    }

    @Test
    fun `very long release notes are cut`() {
        val json = """[{"tag_name":"v0.2.0","body":"${"x".repeat(100_000)}","html_url":"$repo/releases/tag/v0.2.0","assets":[]}]"""
        assertEquals(4_000, UpdateChecker.parseLatest(json)!!.notes.length)
    }

    @Test
    fun `the request carries only the app name and follows no redirect`() {
        val conn = Fake(200, "[]")
        assertNull(fetch(conn))
        assertEquals("grocery-list-app", conn.getRequestProperty("User-Agent"))
        assertFalse(conn.instanceFollowRedirects)
        assertEquals(10_000, conn.connectTimeout)
        assertEquals(10_000, conn.readTimeout)
    }

    @Test
    fun `404 means no release, other codes and an oversized answer fail`() {
        assertNull(fetch(Fake(404)))
        assertThrows(IOException::class.java) { fetch(Fake(302)) }
        assertThrows(IOException::class.java) { fetch(Fake(500)) }
        assertThrows(IOException::class.java) { fetch(Fake(200, "[" + " ".repeat(1024 * 1024) + "]")) }
    }

    @Test
    fun `offline and broken JSON give Failed, not a crash`() = runBlocking<Unit> {
        assertEquals(Outcome.Failed, UpdateChecker.check(context) { throw IOException("offline") })
        listOf("{", "[1]", "[".repeat(200_000)).forEach {
            assertEquals(Outcome.Failed, UpdateChecker.check(context) { UpdateChecker.parseLatest(it) })
        }
    }

    @Test
    fun `the automatic check runs once a day and hides a skipped version`() = runBlocking<Unit> {
        var calls = 0
        val newer = Release("v9.0.0", "", "$repo/a.apk")
        val fetch: suspend () -> Release? = { calls++; newer }
        assertEquals(newer, UpdateChecker.autoCheck(context, fetch))
        assertNull(UpdateChecker.autoCheck(context, fetch))
        assertEquals(1, calls)
        UpdateChecker.skip(context, "v9.0.0")
        prefs.edit().putLong("lastCheckEpochMs", System.currentTimeMillis() - day).commit()
        assertNull(UpdateChecker.autoCheck(context, fetch))
        assertEquals(2, calls)
    }

    @Test
    fun `the reminder comes after 7 days, only while the switch is off`() {
        val now = 1_000 * day
        assertFalse(UpdateChecker.remindDue(context, autoOn = false, now = now)) // first start: stores the date
        assertFalse(UpdateChecker.remindDue(context, autoOn = false, now = now + 6 * day))
        assertTrue(UpdateChecker.remindDue(context, autoOn = false, now = now + 7 * day))
        assertFalse(UpdateChecker.remindDue(context, autoOn = true, now = now + 7 * day))
        UpdateChecker.recordReminder(context, now + 7 * day)
        assertFalse(UpdateChecker.remindDue(context, autoOn = false, now = now + 8 * day))
    }

    @Test
    fun `dates in the future, after a wrong clock was corrected, stop neither the reminder nor the check`() = runBlocking<Unit> {
        val future = System.currentTimeMillis() + 365 * day
        prefs.edit().putLong("lastCheckEpochMs", future).putLong("lastReminderEpochMs", future).commit()
        assertTrue(UpdateChecker.remindDue(context, autoOn = false))
        var calls = 0
        UpdateChecker.autoCheck(context) { calls++; null }
        UpdateChecker.autoCheck(context) { calls++; null }
        assertEquals(1, calls)
    }

    @Test
    fun `damaged preferences do not crash`() = runBlocking<Unit> {
        prefs.edit().putString("lastCheckEpochMs", "x").putString("lastReminderEpochMs", "x").putInt("skippedVersion", 1).commit()
        assertFalse(UpdateChecker.remindDue(context, autoOn = false))
        prefs.edit().putString("lastCheckEpochMs", "x").commit()
        assertEquals("v9.0.0", UpdateChecker.autoCheck(context) { Release("v9.0.0", "", "$repo/a.apk") }?.tag)
    }
}
