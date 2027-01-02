package cn.coppea.rssreader

import cn.coppea.rssreader.core.ui.LoadMoreState
import cn.coppea.rssreader.feature.rss.AiEntryCacheResponseDto
import cn.coppea.rssreader.feature.rss.AiSettingsPublicDto
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.ArticleImageInterceptor
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.EntrySummaryDto
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.OpmlImportResultDto
import cn.coppea.rssreader.feature.rss.ReaderPrefs
import cn.coppea.rssreader.feature.rss.RetentionStatusDto
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.RuleDto
import cn.coppea.rssreader.feature.rss.RuleHitDto
import cn.coppea.rssreader.feature.rss.TimelineResponseDto
import cn.coppea.rssreader.feature.rss.articleHasExtractedBody
import cn.coppea.rssreader.feature.rss.buildTimelineEntryRowModel
import cn.coppea.rssreader.feature.rss.canEditArticleFeed
import cn.coppea.rssreader.feature.rss.formatFindMatchCounter
import cn.coppea.rssreader.feature.rss.resolveArticleBody
import cn.coppea.rssreader.feature.rss.resolveArticleBodySource
import cn.coppea.rssreader.feature.rss.resolveLoadMoreState
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssModelsAndHtmlTest {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Test
    fun parsesTimelineAndFeedJsonShapes() {
        val feedJson = """{"id":1,"url":"https://feed.luobo8.com/","site_url":"https://www.bohaishibei.com","title":"渤海拾贝","group_name":"杂谈","enabled":true,"poll_interval_sec":1800,"fetch_fulltext_on_ingest":false,"use_proxy":false,"unread_count":12,"total_count":40,"created_at":1700000000000}"""
        val feed = json.decodeFromString<FeedDto>(feedJson)
        assertEquals("渤海拾贝", feed.title)
        assertEquals(12, feed.unreadCount)

        val tlJson = """{"items":[{"id":10,"feed_id":1,"feed_title":"渤海拾贝","feed_site_url":"https://www.bohaishibei.com","url":"https://www.bohaishibei.com/post/1/","title":"测试文章","snippet":"摘要","published_at":1700000000000,"read":false,"starred":true,"has_video":true,"thumbnail_proxy_url":"/img?u=abc","extraction_status":"ok","labels":["精选"],"extra_future_field":123}],"nextCursor":"abc","hasMore":true,"unreadTotal":12}"""
        val tl = json.decodeFromString<TimelineResponseDto>(tlJson)
        assertEquals(1, tl.items.size)
        assertTrue(tl.hasMore)
        assertTrue(tl.items[0].hasVideo)
        assertEquals("https://rss.example.com/img?u=abc", RssFormatters.resolveServerUrl("https://rss.example.com", tl.items[0].thumbnailProxyUrl))

        val collapsedTl = json.decodeFromString<TimelineResponseDto>(
            """{"items":[{"id":11,"feed_id":1,"title":"【推广】测试","rule_state":"collapsed","rule_hits":[{"ruleId":3,"ruleName":"折叠推广","summary":["折叠"]}]}],"hasMore":false,"unreadTotal":1}""",
        )
        assertEquals("collapsed", collapsedTl.items[0].ruleState)
        assertEquals("折叠推广", collapsedTl.items[0].ruleHits.first().ruleName)
        assertEquals(EntryFilter.HIDDEN, EntryFilter.fromWire("hidden"))
    }

    @Test
    fun parsesPhase2AiRulesRetentionAndOpmlShapes() {
        val ai = json.decodeFromString<AiSettingsPublicDto>(
            """{"summaryBaseUrl":"https://api.openai.com/v1","summaryHasApiKey":true,"summaryApiKeyPreview":"sk-***ab","summaryModels":"gpt-4o-mini","translateProvider":"bilibili","translateModel":"Index-Translate-9B","targetLang":"zh-CN","defaultTranslateDisplay":"bilingual"}""",
        )
        assertTrue(ai.summaryHasApiKey)
        assertEquals("bilibili", ai.translateProvider)

        val cache = json.decodeFromString<AiEntryCacheResponseDto>(
            """{"summary":{"markdown":"要点一","provider":"openai","model":"gpt-4o-mini","cached":true,"createdAt":1},"translation":{"title":"你好","blocks":{"b0":"译文"},"provider":"bilibili","model":"Index-Translate-9B","lang":"zh-CN","cached":true,"createdAt":2}}""",
        )
        assertEquals("要点一", cache.summary?.markdown)
        assertEquals("译文", cache.translation?.blocks?.get("b0"))

        val rule = json.decodeFromString<RuleDto>(
            """{"id":5,"name":"跳过AI","scope":"feed","feed_id":1,"enabled":true,"match":{"mode":"all","conditions":[{"field":"title","op":"contains","value":"广告"}]},"actions":{"hide":true,"skip_ai":true,"label":"水帖"}}""",
        )
        assertTrue(rule.actions.hide)
        assertTrue(rule.actions.skipAi)
        assertEquals("水帖", rule.actions.label)

        val ret = json.decodeFromString<RetentionStatusDto>("""{"retentionDays":90,"totalEntries":500,"starredEntries":12,"expirableEntries":30}""")
        assertEquals(90, ret.retentionDays)
        assertEquals(30, ret.expirableEntries)

        val opml = json.decodeFromString<OpmlImportResultDto>("""{"added":4,"skipped":1,"total":5,"errors":[]}""")
        assertEquals(4, opml.added)

        assertEquals(
            "https://weekly.tw93.fun/rss.xml",
            RssFormatters.extractFirstUrl("推荐这个订阅 https://weekly.tw93.fun/rss.xml。很好看"),
        )
    }

    @Test
    fun formatsRelativeTimeAndBuildsSafeHtml() {
        val now = 1_700_000_000_000L
        assertEquals("刚刚", RssFormatters.relativeTime(now - 20_000L, now))
        assertEquals("5 分钟前", RssFormatters.relativeTime(now - 300_000L, now))
        assertEquals("2 小时前", RssFormatters.relativeTime(now - 7_200_000L, now))
        assertEquals("3 天前", RssFormatters.relativeTime(now - 3 * 86_400_000L, now))

        val entry = EntryDetailDto(
            id = 1,
            feedId = 1,
            feedTitle = "Test <Feed>",
            url = "https://example.com/post/1",
            title = "Hello \"World\" & <Tag>",
            feedHtml = """<p>Body</p><img src="https://cdn.example.com/a.jpg" data-proxy-src="/img?u=1" data-img-host="cdn.example.com" />""",
            ruleHits = listOf(RuleHitDto(ruleId = 2L, ruleName = "规则 <A>")),
            extractionStatus = "failed",
            extractionError = "Timeout <504>",
        )
        val html = ArticleHtmlBuilder.buildDocument(
            entry = entry,
            bodyHtml = entry.feedHtml,
            serverBase = "https://rss.example.com",
            isDark = true,
            fontSizeSp = 18,
            lineHeight = 1.75f,
        )
        assertTrue(html.contains("Hello &quot;World&quot; &amp; &lt;Tag&gt;"))
        assertTrue(html.contains("Test &lt;Feed&gt;"))
        assertTrue(html.contains("rule-hit-note"))
        assertTrue(html.contains("规则 &lt;A&gt;"))
        assertTrue(html.contains("warn-note"))
        assertTrue(html.contains("Timeout &lt;504&gt;"))
        assertTrue(html.contains("data-proxy-src=\"https://rss.example.com/img?u=1\""))
        assertTrue(html.contains("getAttribute('data-proxy-src')"))
        assertTrue(html.contains("getAttribute('data-img-host')"))
        assertTrue(html.contains("img.removeAttribute('srcset')"))
        assertTrue(html.contains("img.removeAttribute('sizes')"))
        assertTrue(html.contains("--fs: 18px;"))
        assertTrue(html.contains("window.__applyTranslation"))
        assertTrue(html.contains("window.__applyTranslationTitle"))
        assertTrue(html.contains("window.__applyTranslationBlock"))
        assertFalse(html.contains("window.__scrollByViewport"))
        assertTrue(html.contains("bridge.onScroll(progress, atBottom)"))
        assertTrue(html.contains("bridge.onTapBody()"))
        assertTrue(html.contains("bridge.onFeedClick()"))
        assertTrue(html.contains("bridge.onTitleClick()"))
        assertFalse(html.contains("bridge.onNavigateAdjacent(dir)"))
        assertFalse(html.contains("article-nav-card"))
        assertFalse(html.contains("window.__applyAdjacentNav"))
        assertTrue(html.contains("window.__resetArticle = function"))
        assertTrue(html.contains("var lastAtBottom = null;"))
        assertTrue(html.contains("setTimeout(scheduleReport, 180)"))
        assertTrue(html.contains("data-tr-mode=\"original\""))
        assertTrue(html.contains("player.bilibili.com/player.html"))
        assertTrue(html.contains("youtube-nocookie.com/embed/"))
        assertTrue(html.contains("video-embed"))
        assertTrue(html.contains("createVideoEmbed"))
        assertTrue(html.contains("mountVideoEmbed"))
        assertTrue(html.contains("IntersectionObserver"))
        assertTrue(html.contains("rootMargin: '320px 0px'"))
        assertTrue(html.contains("正在加载视频"))
        assertTrue(html.contains("视频加载失败"))
        assertTrue(html.contains("在浏览器中打开"))
        assertTrue(html.contains("Bilibili 视频"))
        assertTrue(!html.contains("video-facade"))
        assertTrue(!html.contains("点击加载播放器"))
        assertTrue(html.contains("preload = 'metadata'"))
        assertTrue(html.contains("#content a[href]"))
        assertTrue(html.contains("--top-inset: 104px;"))
        assertTrue(html.contains("--bottom-inset: 88px;"))
        assertFalse(html.contains("status-bar-fade"))
        assertFalse(html.contains("pull-open-footer"))
        assertFalse(html.contains("pull-refresh-top"))
        assertTrue(html.contains("padding: var(--top-inset) 20px var(--bottom-inset) 20px;"))
        assertTrue(html.contains("warn-retry-btn"))
        assertTrue(html.contains("bridge.onRetryExtract"))
        // 1B: AI 摘要卡片内嵌在正文顶部（miuix Card 风格，零紫色变量）
        assertTrue(html.contains("class=\"ai-summary-inline\" id=\"ai-summary-inline\""))
        assertTrue(html.contains("window.__applyAiSummary"))
        assertTrue(html.contains("bridge.onSummaryAction"))
        assertTrue(html.contains("--card-bg: "))
        assertTrue(html.contains("--summary-bg: "))
        assertTrue(html.contains("--summary-border: "))
        assertTrue(html.contains(".inline-emoji"))
        assertTrue(html.contains("isInlineEmojiImg"))
        assertTrue(html.contains("--accent: "))
        assertFalse(html.contains("--ai-accent:"))
        assertFalse(html.contains("--ai-bg:"))
        assertTrue(html.indexOf("id=\"ai-summary-inline\"") < html.indexOf("id=\"content\""))
        assertTrue(!html.contains("弹窗播放"))

        val customInsetHtml = ArticleHtmlBuilder.buildDocument(
            entry = entry,
            bodyHtml = entry.feedHtml,
            serverBase = "https://rss.example.com",
            isDark = false,
            fontSizeSp = 16,
            lineHeight = 1.75f,
            topInsetDp = 128,
            bottomInsetDp = 132,
        )
        assertTrue(customInsetHtml.contains("--top-inset: 128px;"))
        assertTrue(customInsetHtml.contains("--bottom-inset: 132px;"))

        val styleJs = ArticleHtmlBuilder.buildStyleUpdateJs(
            isDark = false,
            fontSizeSp = 20,
            lineHeight = 1.95f,
            topInsetDp = 124,
            bottomInsetDp = 128,
        )
        assertTrue(styleJs.contains("#FFFFFF"))
        assertTrue(styleJs.contains("20px"))
        assertTrue(styleJs.contains("1.95"))
        assertTrue(styleJs.contains("r.setProperty('--top-inset','124px');"))
        assertTrue(styleJs.contains("r.setProperty('--bottom-inset','128px');"))
        assertTrue(styleJs.contains("r.setProperty('--accent','#3482FF');"))
        assertFalse(styleJs.contains("--ai-accent"))
        assertFalse(styleJs.contains("--status-fade"))

        assertEquals(114, ArticleHtmlBuilder.resolveTopInsetDp(44f, 0f))
        assertEquals(118, ArticleHtmlBuilder.resolveTopInsetDp(48f, 60f))
        assertEquals(126, ArticleHtmlBuilder.resolveTopInsetDp(48f, 112f))
        assertEquals(88, ArticleHtmlBuilder.resolveBottomInsetDp(0f))
        assertEquals(108, ArticleHtmlBuilder.resolveBottomInsetDp(24f))

        assertEquals(0, ReaderPrefs.lineHeightIndex(1.5f))
        assertEquals(1, ReaderPrefs.lineHeightIndex(1.75f))
        assertEquals(2, ReaderPrefs.lineHeightIndex(2.0f))

        assertEquals("渤海拾贝", RssFormatters.displayFeedName("渤海拾贝", "https://www.bohaishibei.com/"))
        assertEquals("www.bohaishibei.com", RssFormatters.displayFeedName("   ", "https://www.bohaishibei.com/"))
    }

    @Test
    fun resolvesSingleViewArticleBodyWithoutDefaultViewPreference() {
        val feedHtml = "<p>摘要</p>"
        val extracted = EntryDetailDto(
            id = 787,
            feedId = 3,
            url = "https://www.bohaishibei.com/post/116007/",
            feedHtml = feedHtml,
            extractedHtml = "<p>正文</p>",
            extractionStatus = "ok",
        )
        // 有抽取正文就用抽取正文
        assertEquals("extracted", resolveArticleBodySource(extracted))
        assertTrue(articleHasExtractedBody(extracted))
        assertEquals("<p>正文</p>", resolveArticleBody(extracted))

        // 没抽取过：显示 Feed 内容
        val notExtracted = extracted.copy(extractedHtml = null, extractionStatus = "none")
        assertEquals("feed", resolveArticleBodySource(notExtracted))
        assertFalse(articleHasExtractedBody(notExtracted))
        assertEquals(feedHtml, resolveArticleBody(notExtracted))

        // 抽取失败且没有正文：显示 Feed 内容
        val failed = extracted.copy(extractedHtml = "", extractionStatus = "failed")
        assertEquals("feed", resolveArticleBodySource(failed))
        assertEquals(feedHtml, resolveArticleBody(failed))

        // 重抽失败但保留了旧正文：继续显示旧抽取正文，不因 status=failed 退回 Feed
        val failedWithOldBody = extracted.copy(extractionStatus = "failed", extractionError = "HTTP 403")
        assertEquals("extracted", resolveArticleBodySource(failedWithOldBody))
        assertEquals("<p>正文</p>", resolveArticleBody(failedWithOldBody))

        assertEquals("feed", resolveArticleBodySource(null))
        assertEquals("", resolveArticleBody(null))
    }

    @Test
    fun hidesExtractWarningWhenExtractedBodyIsShown() {
        val failed = EntryDetailDto(
            id = 9,
            feedId = 2,
            title = "重抽失败但保留旧正文",
            feedHtml = "<p>摘要</p>",
            extractedHtml = "<p>旧正文</p>",
            extractionStatus = "failed",
            extractionError = "HTTP 403",
        )
        // 只有回退显示 Feed 内容时才出现失败横幅
        val fallbackHtml = ArticleHtmlBuilder.buildDocument(
            entry = failed,
            bodyHtml = failed.feedHtml,
            serverBase = "https://rss.example.com",
            isDark = false,
            showExtractWarn = true,
        )
        // 注意：内嵌 CSS 里始终有 .warn-note / .warn-retry-btn 样式，这里断言的是横幅节点本身
        assertTrue(fallbackHtml.contains("class=\"warn-note\""))
        assertTrue(fallbackHtml.contains("原文抓取失败"))
        assertTrue(fallbackHtml.contains("id=\"warn-retry-btn\""))

        val extractedHtml = ArticleHtmlBuilder.buildDocument(
            entry = failed,
            bodyHtml = failed.extractedHtml.orEmpty(),
            serverBase = "https://rss.example.com",
            isDark = false,
            showExtractWarn = false,
        )
        assertFalse(extractedHtml.contains("class=\"warn-note\""))
        assertFalse(extractedHtml.contains("id=\"warn-retry-btn\""))
    }

    @Test
    fun checksEditableFeedAndFormatsFindMatchCounter() {
        val regularFeed = FeedDto(
            id = 10,
            url = "https://example.com/feed.xml",
            title = "Example",
        )
        assertFalse(canEditArticleFeed(null))
        assertTrue(canEditArticleFeed(regularFeed))

        assertEquals("0/0", formatFindMatchCounter(0, 0))
        assertEquals("0/0", formatFindMatchCounter(-1, -3))
        assertEquals("1/5", formatFindMatchCounter(0, 5))
        assertEquals("3/5", formatFindMatchCounter(2, 5))
        assertEquals("1/5", formatFindMatchCounter(-2, 5))
        assertEquals("5/5", formatFindMatchCounter(9, 5))
    }

    @Test
    fun resolveLoadMoreStateCoversAllStates() {
        assertEquals(LoadMoreState.Loading, resolveLoadMoreState(loadingFirstPage = true, loadingMore = false, loadMoreError = null, hasMore = true))
        assertEquals(LoadMoreState.Loading, resolveLoadMoreState(loadingFirstPage = false, loadingMore = true, loadMoreError = null, hasMore = true))
        assertEquals(LoadMoreState.Failed("boom"), resolveLoadMoreState(loadingFirstPage = false, loadingMore = false, loadMoreError = "boom", hasMore = true))
        assertEquals(LoadMoreState.Idle, resolveLoadMoreState(loadingFirstPage = false, loadingMore = false, loadMoreError = null, hasMore = true))
        assertEquals(LoadMoreState.End, resolveLoadMoreState(loadingFirstPage = false, loadingMore = false, loadMoreError = null, hasMore = false))
        assertEquals(LoadMoreState.End, resolveLoadMoreState(loadingFirstPage = false, loadingMore = false, loadMoreError = "  ", hasMore = false))
    }

    @Test
    fun buildsImmutableTimelineEntryRowModel() {
        val now = 1_700_000_000_000L
        val entry = EntrySummaryDto(
            id = 77L,
            feedId = 2L,
            feedTitle = "   ",
            feedSiteUrl = "https://blog.example.com",
            title = "",
            snippet = "  摘要内容  ",
            publishedAt = now - 180_000L,
            read = false,
            starred = true,
            hasVideo = true,
            thumbnailUrl = "/thumb.jpg",
            thumbnailProxyUrl = "/img?u=thumb",
            thumbnailHost = "blog.example.com",
            labels = listOf("深度", "精选", "多余"),
            ruleHits = listOf(RuleHitDto(ruleId = 1L, ruleName = "规则甲")),
        )

        val normal = buildTimelineEntryRowModel(
            entry = entry,
            serverBase = "https://rss.example.com/",
            showHiddenReason = false,
            nowMs = now,
        )
        assertEquals("无标题", normal.title)
        assertEquals("摘要内容", normal.snippet)
        assertEquals("blog.example.com", normal.feedLabel)
        assertEquals("3 分钟前", normal.relTime)
        assertEquals("https://rss.example.com/thumb.jpg", normal.directThumb)
        assertEquals("https://rss.example.com/img?u=thumb", normal.proxyThumb)
        assertEquals(listOf("深度", "精选"), normal.labels)
        assertEquals(null, normal.hiddenReason)

        val hidden = buildTimelineEntryRowModel(
            entry = entry,
            serverBase = "https://rss.example.com",
            showHiddenReason = true,
            nowMs = now,
        )
        assertEquals("命中规则：规则甲", hidden.hiddenReason)
    }

    @Test
    fun articleImageInterceptorFiltersRequestsAndSniffsMimeTypes() {
        assertTrue(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://rss.example.com/img?u=abc&r=1&s=2",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = "*/*",
            ),
        )
        assertTrue(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/photo.webp?w=800",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = null,
            ),
        )
        assertTrue(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/avatar",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = "image/avif,image/webp,*/*",
            ),
        )
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/photo.jpg",
                method = "GET",
                isForMainFrame = true,
                acceptHeader = "image/*",
            ),
        )
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://localhost/local.png",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = "image/*",
            ),
        )
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/video.mp4",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = "video/*",
            ),
        )
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/upload.png",
                method = "POST",
                isForMainFrame = false,
                acceptHeader = "image/*",
            ),
        )

        assertEquals(
            "image/jpeg",
            ArticleImageInterceptor.sniffImageMimeType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), "https://a/b"),
        )
        assertEquals(
            "image/png",
            ArticleImageInterceptor.sniffImageMimeType(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), "https://a/b"),
        )
        assertEquals(
            "image/gif",
            ArticleImageInterceptor.sniffImageMimeType(byteArrayOf(0x47, 0x49, 0x46, 0x38), "https://a/b"),
        )
        assertEquals(
            "image/webp",
            ArticleImageInterceptor.sniffImageMimeType("RIFF0000WEBP".toByteArray(), "https://a/b"),
        )
        assertEquals(
            "image/svg+xml",
            ArticleImageInterceptor.sniffImageMimeType("<svg viewBox='0 0 1 1'></svg>".toByteArray(), "https://a/b"),
        )
    }

    @Test
    fun articleImageInterceptorSkipsIframeDocumentsAndPreservesNonImageMimeTypes() {
        val navAccept = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"
        val bilibiliPlayer = "https://player.bilibili.com/player.html?autoplay=0&bvid=BV1Hi2rzXE4Y&isOutside=true&p=1"

        // Iframe document navigation with Sec-Fetch-Dest: iframe must not be intercepted
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = bilibiliPlayer,
                method = "GET",
                isForMainFrame = false,
                acceptHeader = navAccept,
                secFetchDest = "iframe",
            ),
        )
        // Older WebViews without Sec-Fetch-Dest must still skip HTML navigation Accept headers
        assertFalse(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = bilibiliPlayer,
                method = "GET",
                isForMainFrame = false,
                acceptHeader = navAccept,
                secFetchDest = null,
            ),
        )
        // Any explicit non-image Sec-Fetch-Dest must be skipped even for image-like URLs or /img?
        for (dest in listOf("iframe", "document", "script", "video", "empty")) {
            assertFalse(
                "Expected false for Sec-Fetch-Dest=$dest",
                ArticleImageInterceptor.isInterceptableImageRequest(
                    url = "https://rss.example.com/img?u=abc&r=1&s=2",
                    method = "GET",
                    isForMainFrame = false,
                    acceptHeader = "image/avif,image/webp,*/*",
                    secFetchDest = dest,
                ),
            )
        }
        // Genuine image requests remain intercepted
        assertTrue(
            ArticleImageInterceptor.isInterceptableImageRequest(
                url = "https://cdn.example.com/avatar",
                method = "GET",
                isForMainFrame = false,
                acceptHeader = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8",
                secFetchDest = "image",
            ),
        )

        // Upstream HTML Content-Type must not be coerced to image/jpeg
        assertEquals(
            "text/html",
            ArticleImageInterceptor.resolveResponseMimeType(
                rawContentType = "text/html; charset=utf-8",
                bytes = "<!doctype html><html></html>".toByteArray(),
                url = bilibiliPlayer,
            ),
        )
        // Valid image Content-Type preserved
        assertEquals(
            "image/webp",
            ArticleImageInterceptor.resolveResponseMimeType(
                rawContentType = "image/webp; charset=binary",
                bytes = byteArrayOf(1, 2, 3),
                url = "https://cdn.example/x",
            ),
        )
        // Real magic bytes still recover mislabeled image responses
        assertEquals(
            "image/png",
            ArticleImageInterceptor.resolveResponseMimeType(
                rawContentType = "application/octet-stream",
                bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                url = "https://cdn.example/x",
            ),
        )
        assertEquals(
            "image/jpeg",
            ArticleImageInterceptor.resolveResponseMimeType(
                rawContentType = "text/plain",
                bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
                url = "https://cdn.example/x",
            ),
        )
        // Missing Content-Type falls back to extension sniffing
        assertEquals(
            "image/webp",
            ArticleImageInterceptor.resolveResponseMimeType(
                rawContentType = null,
                bytes = byteArrayOf(1, 2, 3),
                url = "https://cdn.example/photo.webp",
            ),
        )
    }
}
