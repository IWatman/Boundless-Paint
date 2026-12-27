package app.painter.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {

    @Test
    fun kritaUpdatesMatchChannelArchitectureAndExactAsset() {
        fun release(version: String, preview: Boolean, abi: String): String {
            val name = "boundless-paint-krita-$version-$abi.apk"
            val url = "https://github.com/IWatman/Boundless-Paint/releases/download/bp-krita-v$version/$name"
            return """{"tag_name":"bp-krita-v$version","draft":false,"prerelease":$preview,
                "assets":[{"name":"$name","browser_download_url":"$url","size":12345}]}"""
        }
        val repo = "IWatman/Boundless-Paint"
        val stable = release("1.0.0", false, "arm64-v8a")
        val preview = release("1.1.0-alpha.2", true, "arm64-v8a")
        val json = "[$stable,$preview]"
        assertEquals("1.0.0", latestKritaUpdate(json, "0.9.0", repo, "arm64-v8a", false)?.version.toString())
        assertEquals("1.1.0-alpha.2", latestKritaUpdate(json, "1.0.0-alpha.1", repo, "arm64-v8a", true)?.version.toString())
        assertNull(latestKritaUpdate(json, "1.0.0", repo, "arm64-v8a", false))
        assertNull(latestKritaUpdate(json, "0.9.0", repo, "x86_64", false))
        assertNull(latestKritaUpdate(json.replace("github.com", "example.org"), "0.9.0", repo, "arm64-v8a", false))
        assertNull(latestKritaUpdate(json.replace("12345", "0"), "0.9.0", repo, "arm64-v8a", false))
        assertNull(latestKritaUpdate(json.replace("bp-krita-v", "krita-"), "0.9.0", repo, "arm64-v8a", false))
    }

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

}
