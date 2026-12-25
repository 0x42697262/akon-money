package com.wineff.akonmoney

import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class SecurityPostureTest {
    private val app: TestApplication = ApplicationProvider.getApplicationContext()

    private fun elements(xml: Int): List<Pair<String, Map<String, String>>> {
        val parser = app.resources.getXml(xml)
        val found = mutableListOf<Pair<String, Map<String, String>>>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                val attributes = (0 until parser.attributeCount).associate {
                    parser.getAttributeName(it) to
                        parser.getAttributeValue(it)
                }
                found += parser.name to attributes
            }
        }
        return found
    }

    @Test
    fun theNetworkConfigAllowsNoCleartextAndTrustsOnlyTheSystemsAuthorities() {
        val config = elements(R.xml.network_security_config)
        val base = config.single { it.first == "base-config" }.second
        assertEquals("false", base["cleartextTrafficPermitted"])
        assertEquals(listOf("system"), config.filter { it.first == "certificates" }.map { it.second["src"] })
        assertTrue(config.none { it.first == "debug-overrides" || it.first == "domain-config" })
    }

    @Test
    fun theApplicationIsNeverBackedUpAndExcludesEveryDomainFromCloudBackupAndDeviceTransfer() {
        val info: ApplicationInfo = app.packageManager.getApplicationInfo(app.packageName, 0)
        assertFalse(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
        val rules = elements(R.xml.data_extraction_rules)
        for (section in listOf("cloud-backup", "device-transfer")) {
            assertTrue(rules.any { it.first == section }, "$section is listed")
        }
        val excluded = rules.filter { it.first == "exclude" }.map { it.second["domain"] }
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            assertEquals(2, excluded.count { it == domain }, "$domain is excluded from both")
        }
        assertTrue(rules.none { it.first == "include" })
    }
}
