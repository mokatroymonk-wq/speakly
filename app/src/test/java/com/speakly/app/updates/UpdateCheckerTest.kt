package com.speakly.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class UpdateCheckerTest {

    private val releaseJson = """
        {
          "tag_name": "v0.3",
          "html_url": "https://github.com/mokatroymonk-wq/speakly/releases/tag/v0.3",
          "body": "صوت Kokoro جوه التطبيق، وتحديث من جوه التطبيق",
          "assets": [
            {
              "name": "speakly.apk",
              "browser_download_url": "https://example.com/speakly.apk"
            },
            {
              "name": "version.json",
              "browser_download_url": "https://example.com/version.json"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `release json gives the apk link and the version name`() {
        val info = UpdateChecker.parseReleaseJson(releaseJson)
        assertNotNull(info)
        assertEquals("https://example.com/speakly.apk", info!!.apkUrl)
        assertEquals("0.3", info.versionName)
        assertEquals("https://example.com/version.json", info.versionJsonUrl)
        assertNull(info.versionCode)
    }

    @Test
    fun `the official apk name wins over another apk asset`() {
        val json = """
            {"tag_name":"v0.4","assets":[
              {"name":"other.apk","browser_download_url":"https://example.com/other.apk"},
              {"name":"speakly.apk","browser_download_url":"https://example.com/speakly.apk"}
            ]}
        """.trimIndent()
        val info = UpdateChecker.parseReleaseJson(json)
        assertEquals("https://example.com/speakly.apk", info!!.apkUrl)
    }

    @Test
    fun `release without an apk asset is ignored`() {
        val json = """{"tag_name":"v0.3","assets":[{"name":"notes.txt","browser_download_url":"https://example.com/n.txt"}]}"""
        assertNull(UpdateChecker.parseReleaseJson(json))
    }

    @Test
    fun `broken json is ignored`() {
        assertNull(UpdateChecker.parseReleaseJson("not json"))
    }

    @Test
    fun `version json provides the version code`() {
        val info = UpdateChecker.parseReleaseJson(releaseJson)!!
        val merged = UpdateChecker.parseVersionJson(info, """{"versionCode": 3, "versionName": "0.3"}""")
        assertNotNull(merged)
        assertEquals(3, merged!!.versionCode)
        assertEquals("0.3", merged.versionName)
    }

    @Test
    fun `version code comparison decides the update`() {
        assertTrue(UpdateChecker.isNewer(4, "0.4", currentCode = 3, currentName = "0.3"))
        assertFalse(UpdateChecker.isNewer(3, "0.3", currentCode = 3, currentName = "0.3"))
        assertFalse(UpdateChecker.isNewer(2, "0.2", currentCode = 3, currentName = "0.3"))
    }

    @Test
    fun `names are compared when there is no version code`() {
        assertTrue(UpdateChecker.isNewer(null, "0.4", currentCode = 3, currentName = "0.3"))
        assertTrue(UpdateChecker.isNewer(null, "0.10", currentCode = 3, currentName = "0.9"))
        assertFalse(UpdateChecker.isNewer(null, "0.3", currentCode = 3, currentName = "0.3"))
        assertFalse(UpdateChecker.isNewer(null, "0.2", currentCode = 3, currentName = "0.3"))
    }

    @Test
    fun `tag names are cleaned`() {
        assertEquals("0.3", UpdateChecker.versionNameFromTag("v0.3"))
        assertEquals("0.3", UpdateChecker.versionNameFromTag("release-0.3"))
        assertEquals("0.3", UpdateChecker.versionNameFromTag("0.3"))
    }

    @Test
    fun `automatic check runs once every 24 hours`() {
        val now = TimeUnit.DAYS.toMillis(100)
        assertTrue(UpdateChecker.shouldCheck(0L, now))
        assertFalse(UpdateChecker.shouldCheck(now - TimeUnit.HOURS.toMillis(23), now))
        assertTrue(UpdateChecker.shouldCheck(now - TimeUnit.HOURS.toMillis(24), now))
    }
}
