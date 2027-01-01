package cn.coppea.rssreader

import cn.coppea.rssreader.feature.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun parsesReleaseTagsAndBuildNumbers() {
        assertEquals(2, AppUpdater.tagToBuild("V1.02"))
        assertEquals(105, AppUpdater.tagToBuild("V2.05"))
        assertNull(AppUpdater.tagToBuild("v1.02"))
        assertNull(AppUpdater.localBuild(1, "V1.00"))
        assertEquals(3, AppUpdater.localBuild(3, "V1.03"))
    }

    @Test
    fun buildsDownloadUrlsAndAppliesProxyPrefix() {
        assertEquals(
            "https://github.com/coppea/RSS-Reader/releases/download/V1.04/rss-reader-V1.04.apk",
            AppUpdater.downloadUrlFor("V1.04"),
        )
        assertEquals(
            "https://gh-proxy.com/https://github.com/coppea/RSS-Reader/releases/download/V1.04/rss-reader-V1.04.apk",
            AppUpdater.applyProxyPrefix(AppUpdater.downloadUrlFor("V1.04"), "https://gh-proxy.com"),
        )
        assertEquals(
            AppUpdater.downloadUrlFor("V1.04"),
            AppUpdater.applyProxyPrefix(AppUpdater.downloadUrlFor("V1.04"), "   "),
        )
        assertEquals("rss-reader-V1.04.apk", AppUpdater.apkFileName("V1.04"))
    }

    @Test
    fun normalizesProxyPrefix() {
        assertEquals("", AppUpdater.normalizeProxyPrefix("   ").getOrThrow())
        assertEquals("https://gh-proxy.com/", AppUpdater.normalizeProxyPrefix("https://gh-proxy.com").getOrThrow())
        assertEquals("https://gh-proxy.com/prefix/", AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/prefix").getOrThrow())
        assertEquals("http://127.0.0.1:8080/", AppUpdater.normalizeProxyPrefix("http://127.0.0.1:8080/").getOrThrow())

        assertTrue(AppUpdater.normalizeProxyPrefix("gh-proxy.com").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("ftp://gh-proxy.com/").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh proxy.com/").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/?a=1").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/#hash").isFailure)
    }

    @Test
    fun parsesLatestReleaseJson() {
        val json = """
            {
              "tag_name": "V1.42",
              "assets": [
                {"name": "other.zip", "size": 1, "browser_download_url": "https://example.com/other.zip"},
                {"name": "rss-reader-V1.42.apk", "size": 4567, "browser_download_url": "https://github.com/coppea/RSS-Reader/releases/download/V1.42/rss-reader-V1.42.apk"}
              ]
            }
        """.trimIndent()
        val release = AppUpdater.parseLatestRelease(json) ?: error("release should parse")
        assertEquals("V1.42", release.tag)
        assertEquals(4567L, release.size)
        assertEquals(
            "https://github.com/coppea/RSS-Reader/releases/download/V1.42/rss-reader-V1.42.apk",
            release.downloadUrl,
        )
    }

    @Test
    fun fallsBackToKnownAssetUrlWhenAssetMissing() {
        val release = AppUpdater.parseLatestRelease("""{"tag_name":"V1.42","assets":[]}""")
            ?: error("release should parse")
        assertEquals(AppUpdater.downloadUrlFor("V1.42"), release.downloadUrl)
        assertNull(release.size)

        assertNull(AppUpdater.parseLatestRelease("""{"tag_name":"bad"}"""))
        assertNull(AppUpdater.parseLatestRelease("not json"))
        assertNull(AppUpdater.parseLatestRelease("""{"assets":[]}"""))
    }
}
