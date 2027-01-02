package cn.coppea.rssreader

import cn.coppea.rssreader.core.ui.AppIconSymbols
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.RuleHitDto
import cn.coppea.rssreader.feature.rss.reduceArticleChromeOnScroll
import cn.coppea.rssreader.feature.rss.shouldShowArticleNavCapsule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward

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
        assertFalse(shell.contains("id=\"article-nav\""))
        assertTrue(shell.contains("window.__applyArticle = function"))
        assertFalse(shell.contains("window.__applyAdjacentNav"))
        assertTrue(shell.contains("window.__resetArticle = function"))
        assertTrue(shell.contains("window.__extractBlocks = function"))
        assertFalse(shell.contains("s.model"))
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
        assertFalse(html.contains("id=\"article-nav\""))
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
    fun buildApplyArticleJsEmbedsStyleVarsSummaryAndExtractBlocksFlag() {
        val styleVars = ArticleHtmlBuilder.buildStyleVarsJson(
            isDark = true,
            fontSizeSp = 18,
            lineHeight = 1.85f,
            topInsetDp = 112,
            bottomInsetDp = 96,
        )
        val summaryPayload = ArticleHtmlBuilder.buildSummaryPayloadJson(
            expanded = true,
            loading = false,
            error = null,
            markdown = "**要点**",
        )
        val js = ArticleHtmlBuilder.buildApplyArticleJs(
            entry = sampleEntry(),
            bodyHtml = "<p>正文</p>",
            serverBase = "https://rss.example.com",
            baseUrl = "https://article.example.com/post/1",
            showExtractWarn = false,
            styleVarsJson = styleVars,
            summaryPayloadJson = summaryPayload,
            extractBlocks = true,
        )
        val payload = parsePayload(js)
        assertTrue(payload["extractBlocks"]!!.jsonPrimitive.boolean)
        assertEquals("18px", payload["styleVars"]!!.jsonObject["--fs"]!!.jsonPrimitive.content)
        assertEquals("112px", payload["styleVars"]!!.jsonObject["--top-inset"]!!.jsonPrimitive.content)
        assertEquals("96px", payload["styleVars"]!!.jsonObject["--bottom-inset"]!!.jsonPrimitive.content)
        assertFalse(payload.containsKey("nav"))
        assertTrue(payload["summary"]!!.jsonObject["expanded"]!!.jsonPrimitive.boolean)
        assertFalse(payload["summary"]!!.jsonObject.containsKey("model"))
    }

    @Test
    fun shouldShowArticleNavCapsuleReflectsChromeAndAdjacentState() {
        assertTrue(shouldShowArticleNavCapsule(hasPrev = true, hasNext = true, hideChrome = false, findBarOpen = false, extracting = false))
        assertTrue(shouldShowArticleNavCapsule(hasPrev = true, hasNext = false, hideChrome = false, findBarOpen = false, extracting = false))
        assertTrue(shouldShowArticleNavCapsule(hasPrev = false, hasNext = true, hideChrome = false, findBarOpen = false, extracting = false))

        assertFalse(shouldShowArticleNavCapsule(hasPrev = false, hasNext = false, hideChrome = false, findBarOpen = false, extracting = false))
        assertFalse(shouldShowArticleNavCapsule(hasPrev = true, hasNext = true, hideChrome = true, findBarOpen = false, extracting = false))
        assertFalse(shouldShowArticleNavCapsule(hasPrev = true, hasNext = true, hideChrome = false, findBarOpen = true, extracting = false))
        assertFalse(shouldShowArticleNavCapsule(hasPrev = true, hasNext = true, hideChrome = false, findBarOpen = false, extracting = true))
    }

    @Test
    fun chevronUpAndDownRotateChevronForwardInsteadOfFullscreenCorners() {
        val up = AppIconSymbols.resolveSpec("chevron-up")
        val down = AppIconSymbols.resolveSpec("chevron-down")
        val right = AppIconSymbols.resolveSpec("chevron-right")

        assertEquals(MiuixIcons.Symbol.ChevronForward, up?.symbol)
        assertEquals(-90f, up?.rotationDegrees)
        assertEquals(MiuixIcons.Symbol.ChevronForward, down?.symbol)
        assertEquals(90f, down?.rotationDegrees)
        assertEquals(0f, right?.rotationDegrees)
    }

    @Test
    fun reduceArticleChromeOnScrollHidesOnDownScrollAndRevealsOnUpOrNearTop() {
        // Gradual downward scroll below 16dp keeps chrome visible
        val step1 = reduceArticleChromeOnScroll(
            currentHideChrome = false,
            currentAccumulatorDp = 0f,
            dyDp = 10f,
            nearTop = false,
        )
        assertFalse(step1.hideChrome)
        assertEquals(10f, step1.accumulatorDp, 0.001f)

        // Crossing 16dp hides chrome and resets accumulator
        val step2 = reduceArticleChromeOnScroll(
            currentHideChrome = step1.hideChrome,
            currentAccumulatorDp = step1.accumulatorDp,
            dyDp = 7f,
            nearTop = false,
        )
        assertTrue(step2.hideChrome)
        assertEquals(0f, step2.accumulatorDp, 0.001f)

        // Reversing direction resets accumulated scroll delta
        val downSmall = reduceArticleChromeOnScroll(
            currentHideChrome = true,
            currentAccumulatorDp = 0f,
            dyDp = 8f,
            nearTop = false,
        )
        val reversedUp = reduceArticleChromeOnScroll(
            currentHideChrome = downSmall.hideChrome,
            currentAccumulatorDp = downSmall.accumulatorDp,
            dyDp = -12f,
            nearTop = false,
        )
        assertTrue(reversedUp.hideChrome)
        assertEquals(-12f, reversedUp.accumulatorDp, 0.001f)

        // Crossing -20dp reveals chrome and resets accumulator
        val revealed = reduceArticleChromeOnScroll(
            currentHideChrome = reversedUp.hideChrome,
            currentAccumulatorDp = reversedUp.accumulatorDp,
            dyDp = -8f,
            nearTop = false,
        )
        assertFalse(revealed.hideChrome)
        assertEquals(0f, revealed.accumulatorDp, 0.001f)

        // Zero delta away from top preserves current state and accumulator
        val unchanged = reduceArticleChromeOnScroll(
            currentHideChrome = true,
            currentAccumulatorDp = 5f,
            dyDp = 0f,
            nearTop = false,
        )
        assertTrue(unchanged.hideChrome)
        assertEquals(5f, unchanged.accumulatorDp, 0.001f)

        // nearTop immediately reveals chrome and resets accumulator
        val atTop = reduceArticleChromeOnScroll(
            currentHideChrome = true,
            currentAccumulatorDp = 12f,
            dyDp = 5f,
            nearTop = true,
        )
        assertFalse(atTop.hideChrome)
        assertEquals(0f, atTop.accumulatorDp, 0.001f)
    }
}
