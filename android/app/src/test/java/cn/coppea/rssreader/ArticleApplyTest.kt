package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.RuleHitDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
        // 初次加载的整页也必须带原地切换入口
        assertTrue(html.contains("window.__applyArticle = function"))
    }

    @Test
    fun buildDocumentOmitsBaseAndRenderKeyWhenAbsent() {
        val html = ArticleHtmlBuilder.buildDocument(
            entry = sampleEntry(),
            bodyHtml = "<p>Body</p>",
            serverBase = "https://rss.example.com",
            isDark = true,
        )
        assertFalse(html.contains("id=\"article-base\""))
        assertEquals("<html lang=\"zh-CN\">", html.substringAfter("<!doctype html>\n").substringBefore("\n"))
    }

    @Test
    fun buildApplyArticleJsEmitsEscapedJsonPayload() {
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
        // innerHTML 字段是转义后的 HTML；JS 解析 JSON 后会还原为原始字符
        assertTrue(payload["titleHtml"]!!.jsonPrimitive.content.contains("&lt;script&gt;"))
        assertTrue(payload["metaHtml"]!!.jsonPrimitive.content.contains("Test &lt;Feed&gt; &amp; &quot;Co&quot;"))
        assertTrue(payload["ruleHitHtml"]!!.jsonPrimitive.content.contains("命中规则：规则 &lt;A&gt;"))
        assertTrue(payload["warnHtml"]!!.jsonPrimitive.content.contains("Timeout &lt;504&gt;"))
        assertTrue(payload["warnHtml"]!!.jsonPrimitive.content.contains("id=\"warn-retry-btn\""))
        val body = payload["bodyHtml"]!!.jsonPrimitive.content
        assertTrue(body.contains("src=\"https://rss.example.com/img?u=1\""))
        assertTrue(payload["pullTopHtml"]!!.jsonPrimitive.content.contains("id=\"pull-refresh-top\""))
        assertTrue(payload["pullFooterHtml"]!!.jsonPrimitive.content.contains("id=\"pull-open-footer\""))
    }

    @Test
    fun buildApplyArticleJsOmitsPullHandlesAndUsesEmptyHintWhenNoUrlOrBody() {
        val entry = sampleEntry().copy(url = "", ruleHits = emptyList(), extractionStatus = "ok", extractionError = null)
        val js = ArticleHtmlBuilder.buildApplyArticleJs(
            entry = entry,
            bodyHtml = "   ",
            serverBase = "https://rss.example.com",
            baseUrl = "https://rss.example.com/",
            showExtractWarn = false,
        )
        val payload = parsePayload(js)
        assertEquals("", payload["ruleHitHtml"]!!.jsonPrimitive.content)
        assertEquals("", payload["warnHtml"]!!.jsonPrimitive.content)
        assertEquals("", payload["pullTopHtml"]!!.jsonPrimitive.content)
        assertEquals("", payload["pullFooterHtml"]!!.jsonPrimitive.content)
        assertTrue(payload["bodyHtml"]!!.jsonPrimitive.content.contains("class=\"empty-hint\""))
    }
}
