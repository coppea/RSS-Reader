package cn.coppea.rssreader

import cn.coppea.rssreader.feature.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)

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

        assertEquals("", AppUpdater.resolveProxyPrefix(AppUpdater.PRESET_AUTO, "").getOrThrow())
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

        assertEquals("自动（推荐）", AppUpdater.displayLabelFor(AppUpdater.PRESET_AUTO, ""))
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

    @Test
    fun parsesApiReleaseJsonWithAssetDigestAndSize() {
        val json = """
            {
              "tag_name": "V1.42",
              "body": "notes <!-- update-meta:{\"v\":1,\"versionCode\":41,\"tag\":\"V1.41\",\"size\":999,\"sha256\":\"$shaA\"} -->",
              "assets": [
                {"name": "other.zip", "size": 1},
                {"name": "rss-reader-V1.42.apk", "size": 4567, "digest": "sha256:${shaB.uppercase()}"}
              ]
            }
        """.trimIndent()
        val release = AppUpdater.parseReleaseFromApiJson(json) ?: error("release should parse")
        assertEquals("V1.42", release.tag)
        assertEquals(4567L, release.size)
        assertEquals(shaB, release.sha256)
    }

    @Test
    fun fallsBackToUpdateMetaWhenAssetFieldsMissing() {
        val json = """
            {
              "tag_name": "V1.42",
              "body": "line1\n<!-- update-meta:{\"v\":1,\"versionCode\":41,\"tag\":\"V1.42\",\"apk\":\"rss-reader-V1.42.apk\",\"size\":123456,\"sha256\":\"$shaA\",\"packageName\":\"cn.coppea.rssreader\"} -->",
              "assets": [{"name": "rss-reader-V1.42.apk", "size": 123456}]
            }
        """.trimIndent()
        val release = AppUpdater.parseReleaseFromApiJson(json) ?: error("release should parse")
        assertEquals(123456L, release.size)
        assertEquals(shaA, release.sha256)
    }

    @Test
    fun parsesUpdateMetaAndRejectsInvalid() {
        val meta = AppUpdater.parseUpdateMeta(
            "desc<br/><!-- update-meta:{\"v\":1,\"versionCode\":39,\"tag\":\"V1.39\",\"apk\":\"rss-reader-V1.39.apk\",\"size\":789,\"sha256\":\"$shaA\"} -->",
        ) ?: error("meta should parse")
        assertEquals(39, meta.versionCode)
        assertEquals("V1.39", meta.tag)
        assertEquals(789L, meta.size)
        assertEquals(shaA, meta.sha256)

        assertNull(AppUpdater.parseUpdateMeta(null))
        assertNull(AppUpdater.parseUpdateMeta("no meta here"))
        assertNull(AppUpdater.parseUpdateMeta("<!-- update-meta:{not json} -->"))
        assertNull(AppUpdater.parseReleaseFromApiJson("""{"tag_name":"bad"}"""))
        assertNull(AppUpdater.parseReleaseFromApiJson("not json"))
    }

    @Test
    fun parsesContentRangeHeaders() {
        val range = AppUpdater.parseContentRange("bytes 100-999/1000") ?: error("range should parse")
        assertEquals(100L, range.start)
        assertEquals(999L, range.end)
        assertEquals(1000L, range.total)
        assertNull(AppUpdater.parseContentRange("bytes 100-999/*")?.total)
        assertNull(AppUpdater.parseContentRange("garbage"))
    }

    @Test
    fun computesSha256Hex() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            AppUpdater.sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun buildLinesOrdersAutoAndPinnedModes() {
        val auto = AppUpdater.buildLines(AppUpdater.PRESET_AUTO, null, "", "")
        assertEquals("direct", auto.first().key)
        assertEquals(
            listOf(
                "https://gh-proxy.com/",
                "https://gh-proxy.org/",
                "https://ghfast.top/",
                "https://ghproxy.net/",
            ),
            auto.filter { it.key != "direct" }.map { it.key },
        )

        val autoWithLastGood = AppUpdater.buildLines(
            AppUpdater.PRESET_AUTO,
            null,
            "https://my.proxy.example/gh/",
            "https://gh-proxy.org/",
        )
        assertEquals("https://gh-proxy.org/", autoWithLastGood.first().key)
        assertEquals("direct", autoWithLastGood[1].key)
        assertEquals("https://my.proxy.example/gh/", autoWithLastGood.last().key)

        val pinned = AppUpdater.buildLines("gh_proxy_com", "https://gh-proxy.com/", "", "")
        assertEquals("https://gh-proxy.com/", pinned.first().key)
        assertEquals("direct", pinned[1].key)
        assertEquals(pinned.size, pinned.distinctBy { it.key }.size)

        val pinnedDirect = AppUpdater.buildLines(AppUpdater.PRESET_DIRECT, "", "", "")
        assertEquals("direct", pinnedDirect.first().key)
        assertEquals(1, pinnedDirect.count { it.key == "direct" })

        val pinnedCustom = AppUpdater.buildLines(
            AppUpdater.PRESET_CUSTOM,
            "https://my.proxy.example/gh/",
            "https://my.proxy.example/gh/",
            "",
        )
        assertEquals("https://my.proxy.example/gh/", pinnedCustom.first().key)
    }
}
