package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleAdjacentItem
import cn.coppea.rssreader.feature.rss.ArticleAdjacentNav
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.RuleHitDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleApplyTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun sampleEntry() = EntryDetailDto(
        id = 12,
        feedId = 3,
        feedTitle = "Test <Feed> & \"Co\"",
        feedSiteUrl = "https://feed.example.com",
        url = "https://article.example.com/post/1",
        title = "标题 <script>alert(\"x\")</script>\n第二行",
        author = "作者 A",
        publishedAt = 1_700_000_000_000L,
        extractionStatus = "failed",
        extractionError = "Timeout <504>",
        ruleHits = listOf(RuleHitDto(ruleId = 1, ruleName = "规则 <A>")),
    )

    private fun parsePayload(js: String) = json.parseToJsonElement(
        js.removePrefix("window.__applyArticle && window.__applyArticle(")
            .removeSuffix(");"),
    ).jsonObject

    @Test
    fun buildShellDocumentSupportsPrewarmAndPoolReset() {
        val shell = ArticleHtmlBuilder.buildShellDocument(isDark = false)
        assertTrue(shell.contains("<html lang=\"zh-CN\" data-render-key=\"shell\">"))
        assertTrue(shell.contains("data-has-url=\"0\""))
        assertTrue(shell.contains("id=\"ai-summary-inline\""))
        assertTrue(shell.contains("id=\"content\""))
        assertTrue(shell.contains("id=\"article-nav\""))
        assertTrue(shell.contains("window.__applyArticle = function"))
        assertTrue(shell.contains("window.__applyAdjacentNav = function"))
        assertTrue(shell.contains("window.__resetArticle = function"))
        assertTrue(shell.contains("window.__extractBlocks = function"))
        assertFalse(shell.contains("pull-refresh-top"))
        assertFalse(shell.contains("pull-open-footer"))
        assertFalse(shell.contains("status-bar-fade"))
    }

    @Test
    fun buildDocumentCarriesBaseAndRenderKeyForLoadGuard() {
        val html = ArticleHtmlBuilder.buildDocument(
            entry = sampleEntry(),
            bodyHtml = "<p>Body</p>",
            serverBase = "https://rss.example.com",
            isDark = false,
            baseUrl = "https://article.example.com/post/1",
            renderKey = "feed:12:123:456",
        )
        assertTrue(html.contains("<base id=\"article-base\" href=\"https://article.example.com/post/1\" />"))
        assertTrue(html.contains("<html lang=\"zh-CN\" data-render-key=\"feed:12:123:456\">"))
        assertTrue(html.contains("data-has-url=\"1\""))
        assertTrue(html.contains("id=\"article-nav\""))
        assertTrue(html.contains("window.__applyArticle = function"))
    }

    @Test
    fun buildDocumentOmitsBaseAndRenderKeyWhenAbsent() {
        val html = ArticleHtmlBuilder.buildDocument(
            entry = sampleEntry().copy(url = "   "),
            bodyHtml = "<p>Body</p>",
            serverBase = "https://rss.example.com",
            isDark = true,
        )
        assertFalse(html.contains("id=\"article-base\""))
        assertTrue(html.contains("data-has-url=\"0\""))
        assertEquals("<html lang=\"zh-CN\">", html.substringAfter("<!doctype html>\n").substringBefore("\n"))
    }

    @Test
    fun buildApplyArticleJsEmitsEscapedJsonPayloadWithoutLegacyPullSlots() {
        val js = ArticleHtmlBuilder.buildApplyArticleJs(
            entry = sampleEntry(),
            bodyHtml = "<p>正文 <b>\"引号\"</b></p><img src=\"/img?u=1\" />",
            serverBase = "https://rss.example.com",
            baseUrl = "https://article.example.com/post/1",
            showExtractWarn = true,
        )
        assertTrue(js.startsWith("window.__applyArticle && window.__applyArticle("))
        val payload = parsePayload(js)
        assertEquals("https://article.example.com/post/1", payload["baseUrl"]!!.jsonPrimitive.content)
        assertTrue(payload["hasUrl"]!!.jsonPrimitive.boolean)
        assertTrue(payload["titleHtml"]!!.jsonPrimitive.content.contains("&lt;script&gt;"))
        assertTrue(payload["metaHtml"]!!.jsonPrimitive.content.contains("Test &lt;Feed&gt; &amp; &quot;Co&quot;"))
        assertTrue(payload["metaHtml"]!!.jsonPrimitive.content.contains("class=\"meta-feed\""))
        assertTrue(payload["ruleHitHtml"]!!.jsonPrimitive.content.contains("命中规则：规则 &lt;A&gt;"))
        assertTrue(payload["warnHtml"]!!.jsonPrimitive.content.contains("Timeout &lt;504&gt;"))
        assertTrue(payload["warnHtml"]!!.jsonPrimitive.content.contains("id=\"warn-retry-btn\""))
        val body = payload["bodyHtml"]!!.jsonPrimitive.content
        assertTrue(body.contains("src=\"https://rss.example.com/img?u=1\""))
        assertFalse(payload.containsKey("pullTopHtml"))
        assertFalse(payload.containsKey("pullFooterHtml"))
    }

    @Test
    fun buildApplyArticleJsUsesEmptyHintWhenNoBody() {
        val entry = sampleEntry().copy(url = "", ruleHits = emptyList(), extractionStatus = "ok", extractionError = null)
        val js = ArticleHtmlBuilder.buildApplyArticleJs(
            entry = entry,
            bodyHtml = "   ",
            serverBase = "https://rss.example.com",
            baseUrl = "https://rss.example.com/",
            showExtractWarn = false,
        )
        val payload = parsePayload(js)
        assertFalse(payload["hasUrl"]!!.jsonPrimitive.boolean)
        assertEquals("", payload["ruleHitHtml"]!!.jsonPrimitive.content)
        assertEquals("", payload["warnHtml"]!!.jsonPrimitive.content)
        assertTrue(payload["bodyHtml"]!!.jsonPrimitive.content.contains("class=\"empty-hint\""))
    }

    @Test
    fun buildAdjacentNavUpdateJsCoversAllCombinationsAndEscapesTitles() {
        fun parseNav(js: String) = json.parseToJsonElement(
            js.removePrefix("window.__applyAdjacentNav && window.__applyAdjacentNav(")
                .removeSuffix(");"),
        ).jsonObject

        val both = parseNav(
            ArticleHtmlBuilder.buildAdjacentNavUpdateJs(
                ArticleAdjacentNav(
                    prev = ArticleAdjacentItem(id = 1L, title = "上一篇 <\"测试\">\n换行"),
                    next = ArticleAdjacentItem(id = 2L, title = "   "),
                ),
            ),
        )
        assertEquals("上一篇 <\"测试\">\n换行", both["prev"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals("无标题", both["next"]!!.jsonObject["title"]!!.jsonPrimitive.content)

        val prevOnly = parseNav(
            ArticleHtmlBuilder.buildAdjacentNavUpdateJs(
                ArticleAdjacentNav(prev = ArticleAdjacentItem(id = 3L, title = "仅上一篇")),
            ),
        )
        assertEquals("仅上一篇", prevOnly["prev"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, prevOnly["next"])

        val nextOnly = parseNav(
            ArticleHtmlBuilder.buildAdjacentNavUpdateJs(
                ArticleAdjacentNav(next = ArticleAdjacentItem(id = 4L, title = "仅下一篇")),
            ),
        )
        assertEquals(JsonNull, nextOnly["prev"])
        assertEquals("仅下一篇", nextOnly["next"]!!.jsonObject["title"]!!.jsonPrimitive.content)

        val empty = parseNav(ArticleHtmlBuilder.buildAdjacentNavUpdateJs(ArticleAdjacentNav()))
        assertEquals(JsonNull, empty["prev"])
        assertEquals(JsonNull, empty["next"])
    }

    @Test
    fun buildApplyArticleJsEmbedsStyleVarsNavSummaryAndExtractBlocksFlag() {
        val styleVars = ArticleHtmlBuilder.buildStyleVarsJson(
            isDark = true,
            fontSizeSp = 18,
            lineHeight = 1.85f,
            topInsetDp = 112,
            bottomInsetDp = 56,
        )
        val summaryPayload = ArticleHtmlBuilder.buildSummaryPayloadJson(
            expanded = true,
            loading = false,
            error = null,
            model = "gpt-4o-mini",
            markdown = "**要点**",
        )
        val nav = ArticleAdjacentNav(
            prev = ArticleAdjacentItem(id = 1L, title = "上一篇"),
            next = ArticleAdjacentItem(id = 2L, title = "下一篇"),
        )
        val js = ArticleHtmlBuilder.buildApplyArticleJs(
            entry = sampleEntry(),
            bodyHtml = "<p>正文</p>",
            serverBase = "https://rss.example.com",
            baseUrl = "https://article.example.com/post/1",
            showExtractWarn = false,
            styleVarsJson = styleVars,
            adjacentNav = nav,
            summaryPayloadJson = summaryPayload,
            extractBlocks = true,
        )
        val payload = parsePayload(js)
        assertTrue(payload["extractBlocks"]!!.jsonPrimitive.boolean)
        assertEquals("18px", payload["styleVars"]!!.jsonObject["--fs"]!!.jsonPrimitive.content)
        assertEquals("112px", payload["styleVars"]!!.jsonObject["--top-inset"]!!.jsonPrimitive.content)
        assertEquals("56px", payload["styleVars"]!!.jsonObject["--bottom-inset"]!!.jsonPrimitive.content)
        assertEquals("上一篇", payload["nav"]!!.jsonObject["prev"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals("下一篇", payload["nav"]!!.jsonObject["next"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertTrue(payload["summary"]!!.jsonObject["expanded"]!!.jsonPrimitive.boolean)
        assertEquals("gpt-4o-mini", payload["summary"]!!.jsonObject["model"]!!.jsonPrimitive.content)
    }
}
