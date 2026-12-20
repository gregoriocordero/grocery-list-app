package app.grocerylist

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
class BackupRulesTest {
    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    /** Returns "section/domain/path" for every exclude in the resource. */
    private fun excludes(resId: Int): Set<String> {
        val parser = ApplicationProvider.getApplicationContext<Context>().resources.getXml(resId)
        val found = mutableSetOf<String>()
        var section = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "cloud-backup", "device-transfer", "full-backup-content" -> section = parser.name
                "exclude" -> found += "$section/${parser.getAttributeValue(null, "domain")}/${parser.getAttributeValue(null, "path")}"
            }
        }
        return found
    }

    @Test
    fun everyDomainIsExcludedInEverySection() {
        val expectedExtraction = domains.flatMap { d -> listOf("cloud-backup", "device-transfer").map { "$it/$d/." } }.toSet()
        val expectedFull = domains.map { "full-backup-content/$it/." }.toSet()
        assertEquals(expectedExtraction, excludes(R.xml.data_extraction_rules))
        assertEquals(expectedFull, excludes(R.xml.backup_rules))
    }
}
