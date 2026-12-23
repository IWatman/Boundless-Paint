package app.painter.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {

    @Test
    fun parsesCommonTagFormats() {
        assertEquals(Version(0, 1, 0), Version.parse("0.1.0"))
        assertEquals(Version(0, 1, 0), Version.parse("v0.1.0"))
        assertEquals(Version(1, 2, 3), Version.parse("  V1.2.3 "))
        assertEquals(Version(2, 0, 0, "beta.1"), Version.parse("v2.0.0-beta.1"))
        assertEquals(Version(1, 0, 0), Version.parse("1.0"))
        assertEquals(Version(3, 0, 0), Version.parse("3"))
    }

    @Test
    fun rejectsGarbage() {
        assertNull(Version.parse(""))
        assertNull(Version.parse("latest"))
        assertNull(Version.parse("v"))
        assertNull(Version.parse("1.0.0.0"))
    }

    @Test
    fun comparesNumbers() {
        assertTrue(Version.parse("0.2.0")!! > Version.parse("0.1.9")!!)
        assertTrue(Version.parse("1.0.0")!! > Version.parse("0.99.99")!!)
        assertTrue(Version.parse("0.1.10")!! > Version.parse("0.1.9")!!)
        assertEquals(0, Version.parse("v0.1.0")!!.compareTo(Version.parse("0.1.0")!!))
    }

    @Test
    fun preReleaseSortsBelowRelease() {
        assertTrue(Version.parse("0.2.0-beta.1")!! < Version.parse("0.2.0")!!)
        assertTrue(Version.parse("0.2.0-beta.2")!! > Version.parse("0.2.0-beta.1")!!)
        assertTrue(Version.parse("0.2.0-beta.10")!! > Version.parse("0.2.0-beta.9")!!)
        assertTrue(Version.parse("0.2.0-rc.1")!! > Version.parse("0.2.0-beta.9")!!)
    }

    @Test
    fun picksFirstNonDraftReleaseWithApk() {
        val info = latestUpdate(RELEASES_JSON, "0.1.0")
        requireNotNull(info)
        assertEquals("v0.2.0", info.tagName)
        assertEquals(Version(0, 2, 0), info.version)
        assertEquals("Notes for 0.2.0", info.notes)
        assertEquals("https://example.com/painter-0.2.0.apk", info.apkUrl)
        assertEquals(1234L, info.apkSize)
    }

    @Test
    fun reportsUpToDateWhenNewestReleaseIsNotNewer() {
        assertNull(latestUpdate(RELEASES_JSON, "0.2.0"))
        assertNull(latestUpdate(RELEASES_JSON, "v0.3.0"))
    }

    @Test
    fun reportsUpToDateWhenReleaseHasNoApk() {
        val json = """
            [
              {"tag_name": "v0.9.0", "draft": false, "prerelease": false, "body": "",
               "assets": [{"name": "notes.txt", "browser_download_url": "https://example.com/n.txt", "size": 3}]}
            ]
        """.trimIndent()
        assertNull(latestUpdate(json, "0.1.0"))
    }

    @Test
    fun ignoresDrafts() {
        val json = """
            [
              {"tag_name": "v0.9.0", "draft": true, "prerelease": true, "body": "draft",
               "assets": [{"name": "app.apk", "browser_download_url": "https://example.com/d.apk", "size": 10}]}
            ]
        """.trimIndent()
        assertNull(latestUpdate(json, "0.1.0"))
    }

    @Test
    fun survivesMalformedJson() {
        assertNull(latestUpdate("not json", "0.1.0"))
        assertNull(latestUpdate("[]", "0.1.0"))
    }

    @Test
    fun experimentalPicksHighestMatchingVersionRegardlessOfOrder() {
        val json = "[${experimentalRelease("0.10.0-alpha.2")},${experimentalRelease("0.10.0-alpha.10")},${experimentalRelease("0.10.0-alpha.9")}]"
        val info = latestExperimentalUpdate(json, "0.9.0-alpha.1", "IWatman/Boundless-Paint")
        requireNotNull(info)
        assertEquals("krita-0.10.0-alpha.10", info.tagName)
        assertEquals(Version(0, 10, 0, "alpha.10"), info.version)
        assertEquals("Experimental notes", info.notes)
        assertEquals(1234L, info.apkSize)
        assertEquals("https://github.com/IWatman/Boundless-Paint/releases/download/krita-0.10.0-alpha.10/boundless-paint-experimental-0.10.0-alpha.10.apk", info.apkUrl)
    }

    @Test
    fun experimentalRejectsWrongChannelAndAssets() {
        val valid = experimentalRelease("0.10.0-alpha.2")
        val invalid = listOf(
            valid.replace("\"draft\": false", "\"draft\": true"),
            valid.replace("\"prerelease\": true", "\"prerelease\": false"),
            valid.replace("krita-", "v"),
            valid.replace("alpha.2", "beta.2"),
            valid.replace("boundless-paint-experimental-", "boundless-paint-"),
            valid.replace("https://github.com/", "https://example.com/"),
            valid.replace("IWatman/Boundless-Paint", "other/repo"),
            valid.replace("alpha.2", "alpha.99999999999999999999"),
            valid.replace("0.10.0", "99999999999999999999.10.0"),
            valid.replace("alpha.2", "alpha.02"),
        )
        for (release in invalid) {
            assertNull(latestExperimentalUpdate("[$release]", "0.9.0-alpha.1", "IWatman/Boundless-Paint"))
        }
        assertNull(latestExperimentalUpdate(RELEASES_JSON, "0.1.0-alpha.1", "IWatman/Boundless-Paint"))
    }

    @Test
    fun experimentalSkipsMalformedEntriesAndDoesNotDowngrade() {
        val valid = experimentalRelease("0.10.0-alpha.2")
        val json = "[null,42,{}, {\"draft\":{},\"assets\":{}}, $valid]"
        assertEquals("krita-0.10.0-alpha.2", latestExperimentalUpdate(json, "0.9.0-alpha.1", "IWatman/Boundless-Paint")?.tagName)
        for (current in listOf("0.10.0-alpha.2", "krita-0.10.0-alpha.3", "0.10.0", "invalid")) {
            assertNull(latestExperimentalUpdate(json, current, "IWatman/Boundless-Paint"))
        }
        for (malformed in listOf("not json", "{}", "[]", "[null]")) {
            assertNull(latestExperimentalUpdate(malformed, "0.9.0-alpha.1", "IWatman/Boundless-Paint"))
        }
    }

    @Test
    fun experimentalScansUpToOneHundredReleases() {
        val valid = experimentalRelease("0.10.0-alpha.2")
        val first99 = List(99) { "{}" }.joinToString(",")
        assertTrue(latestExperimentalUpdate("[$first99,$valid]", "0.9.0-alpha.1", "IWatman/Boundless-Paint") != null)
        assertNull(latestExperimentalUpdate("[$first99,{},$valid]", "0.9.0-alpha.1", "IWatman/Boundless-Paint"))
    }

    @Test
    fun stableParserCannotInstallKritaTag() {
        assertNull(latestUpdate("[${experimentalRelease("0.10.0-alpha.2")}]", "0.9.0"))
        assertNull(Version.parse("krita-0.10.0-alpha.2"))
    }

    private fun experimentalRelease(version: String): String = """
        {"tag_name":"krita-$version", "draft": false, "prerelease": true,
         "body":"Experimental notes", "assets":[{"name":"boundless-paint-experimental-$version.apk",
         "browser_download_url":"https://github.com/IWatman/Boundless-Paint/releases/download/krita-$version/boundless-paint-experimental-$version.apk",
         "size":1234}]}
    """.trimIndent()

    private companion object {
        val RELEASES_JSON = """
            [
              {
                "tag_name": "v0.3.0-beta.1",
                "name": "Painter 0.3.0 beta",
                "draft": true,
                "prerelease": true,
                "body": "Draft notes",
                "assets": [
                  {"name": "painter-0.3.0-beta.1.apk", "browser_download_url": "https://example.com/draft.apk", "size": 99}
                ]
              },
              {
                "tag_name": "v0.2.0",
                "name": "Painter 0.2.0",
                "draft": false,
                "prerelease": false,
                "body": "Notes for 0.2.0",
                "assets": [
                  {"name": "checksums.txt", "browser_download_url": "https://example.com/sums.txt", "size": 42},
                  {"name": "painter-0.2.0.apk", "browser_download_url": "https://example.com/painter-0.2.0.apk", "size": 1234}
                ]
              },
              {
                "tag_name": "v0.1.0",
                "name": "Painter 0.1.0",
                "draft": false,
                "prerelease": false,
                "body": "First release",
                "assets": [
                  {"name": "painter-0.1.0.apk", "browser_download_url": "https://example.com/painter-0.1.0.apk", "size": 100}
                ]
              }
            ]
        """.trimIndent()
    }
}
