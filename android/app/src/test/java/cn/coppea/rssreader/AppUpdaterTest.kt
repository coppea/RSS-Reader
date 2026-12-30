package cn.coppea.rssreader

import cn.coppea.rssreader.feature.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun parsesReleaseTagsAndLocations() {
        assertEquals(2, AppUpdater.tagToBuild("V1.02"))
        assertEquals(105, AppUpdater.tagToBuild("V2.05"))
        assertNull(AppUpdater.tagToBuild("v1.02"))
        assertNull(AppUpdater.localBuild(1, "V1.00"))
        assertEquals(3, AppUpdater.localBuild(3, "V1.03"))

        assertEquals(
            "V1.04",
            AppUpdater.parseTagFromLocation("https://github.com/coppea/RSS-Reader/releases/tag/V1.04"),
        )
        assertEquals(
            "V1.05",
            AppUpdater.parseTagFromLocation("/coppea/RSS-Reader/releases/tag/V1.05?tab=assets"),
        )
        assertEquals(
            "V1.06",
            AppUpdater.parseTagFromLocation("https://gh-proxy.com/https://github.com/coppea/RSS-Reader/releases/tag/V1.06"),
        )
        assertNull(AppUpdater.parseTagFromLocation("https://github.com/coppea/RSS-Reader/releases"))
        assertEquals(
            "https://github.com/coppea/RSS-Reader/releases/download/V1.04/rss-reader-V1.04.apk",
            AppUpdater.downloadUrlFor("V1.04"),
        )
        assertEquals(
            "https://gh-proxy.com/https://github.com/coppea/RSS-Reader/releases/download/V1.04/rss-reader-V1.04.apk",
            AppUpdater.downloadUrlFor("V1.04", "https://gh-proxy.com"),
        )
    }

    @Test
    fun normalizesResolvesAndLabelsProxyPresets() {
        assertEquals("", AppUpdater.normalizeProxyPrefix("   ").getOrThrow())
        assertEquals("https://gh-proxy.com/", AppUpdater.normalizeProxyPrefix("https://gh-proxy.com").getOrThrow())
        assertEquals("https://gh-proxy.com/prefix/", AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/prefix").getOrThrow())
        assertEquals("http://127.0.0.1:8080/", AppUpdater.normalizeProxyPrefix("http://127.0.0.1:8080/").getOrThrow())

        assertTrue(AppUpdater.normalizeProxyPrefix("gh-proxy.com").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("ftp://gh-proxy.com/").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh proxy.com/").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/?a=1").isFailure)
        assertTrue(AppUpdater.normalizeProxyPrefix("https://gh-proxy.com/#hash").isFailure)

        assertEquals("", AppUpdater.resolveProxyPrefix(AppUpdater.PRESET_DIRECT, "").getOrThrow())
        assertEquals("https://gh-proxy.com/", AppUpdater.resolveProxyPrefix("gh_proxy_com", "").getOrThrow())
        assertEquals("https://gh-proxy.org/", AppUpdater.resolveProxyPrefix("gh_proxy_org", "").getOrThrow())
        assertEquals("https://ghfast.top/", AppUpdater.resolveProxyPrefix("ghfast_top", "").getOrThrow())
        assertEquals("https://ghproxy.net/", AppUpdater.resolveProxyPrefix("ghproxy_net", "").getOrThrow())
        assertEquals("", AppUpdater.resolveProxyPrefix("unknown_preset", "").getOrThrow())

        assertTrue(AppUpdater.resolveProxyPrefix(AppUpdater.PRESET_CUSTOM, "  ").isFailure)
        assertTrue(AppUpdater.resolveProxyPrefix(AppUpdater.PRESET_CUSTOM, "invalid").isFailure)
        assertEquals(
            "https://my.proxy.example/gh/",
            AppUpdater.resolveProxyPrefix(AppUpdater.PRESET_CUSTOM, "https://my.proxy.example/gh").getOrThrow(),
        )

        assertEquals("直连 GitHub", AppUpdater.displayLabelFor(AppUpdater.PRESET_DIRECT, ""))
        assertEquals("gh-proxy.com", AppUpdater.displayLabelFor("gh_proxy_com", ""))
        assertEquals("自定义（未配置）", AppUpdater.displayLabelFor(AppUpdater.PRESET_CUSTOM, ""))
        assertEquals("自定义（my.proxy.example）", AppUpdater.displayLabelFor(AppUpdater.PRESET_CUSTOM, "https://my.proxy.example"))
    }

    @Test
    fun parsesReleaseTagsFromHtmlAndJsonBodies() {
        assertEquals(
            "V1.08",
            AppUpdater.parseTagFromBody("""<a href="/coppea/RSS-Reader/releases/tag/V1.08">V1.08</a>"""),
        )
        assertEquals(
            "V2.01",
            AppUpdater.parseTagFromBody("""{"tag_name":"V2.01","name":"Release"}"""),
        )
        assertNull(AppUpdater.parseTagFromBody("<html><body>no release here</body></html>"))
    }
}
