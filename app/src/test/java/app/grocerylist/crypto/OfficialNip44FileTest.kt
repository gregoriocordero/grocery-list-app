package app.grocerylist.crypto

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.MessageDigest

/**
 * The official paulmillr/nip44 nip44.vectors.json (commit 671a1f04, sha256 269ed0f6...). The file is not in the repository
 * (no licence in its repository). Runs only when NIP44_OFFICIAL_VECTORS (environment) or nip44.official (system property)
 * names the file; otherwise the test is skipped.
 */
@RunWith(RobolectricTestRunner::class)
class OfficialNip44FileTest {
    @Test fun everyLineOfOfficialFile() {
        val path = System.getenv("NIP44_OFFICIAL_VECTORS") ?: System.getProperty("nip44.official")
        Assume.assumeTrue("set NIP44_OFFICIAL_VECTORS to the official file to run this test", path != null)
        val bytes = File(path!!).readBytes()
        assertEquals("269ed0f69e4c192512cc779e78c555090cebc7c785b609e338a62afc3ce25040",
            Hex.encode(MessageDigest.getInstance("SHA-256").digest(bytes)))
        val counts = Nip44Vectors.check(JSONObject(String(bytes, Charsets.UTF_8)).getJSONObject("v2"))
        assertEquals(104, counts.valid)
        assertEquals(24, counts.invalid)
    }
}
