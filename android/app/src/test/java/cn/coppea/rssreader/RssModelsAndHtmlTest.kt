package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.AiEntryCacheResponseDto
import cn.coppea.rssreader.feature.rss.AiSettingsPublicDto
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.OpmlImportResultDto
import cn.coppea.rssreader.feature.rss.RetentionStatusDto
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.RuleDto
import cn.coppea.rssreader.feature.rss.RuleHitDto
import cn.coppea.rssreader.feature.rss.TimelineResponseDto
import cn.coppea.rssreader.feature.rss.resolveInitialArticleMode
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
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
            """{"items":[{"id":11,"feed_id":1,"title":"【推广】测试","rule_state":"collapsed","prefer_iframe":true,"rule_hits":[{"ruleId":3,"ruleName":"折叠推广","summary":["折叠"]}]}],"hasMore":false,"unreadTotal":1}""",
        )
        assertEquals("collapsed", collapsedTl.items[0].ruleState)
        assertTrue(collapsedTl.items[0].preferIframe)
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
            """{"id":5,"name":"跳过AI","scope":"feed","feed_id":1,"enabled":true,"match":{"mode":"all","conditions":[{"field":"title","op":"contains","value":"广告"}]},"actions":{"hide":true,"skip_ai":true,"label":"水帖","rewrites":[{"target":"title","pattern":"^\\[广告\\]","replacement":"","isRegex":true}]}}""",
        )
        assertTrue(rule.actions.hide)
        assertTrue(rule.actions.skipAi)
        assertEquals("水帖", rule.actions.label)
        assertEquals(1, rule.actions.rewrites.size)
        assertTrue(rule.actions.rewrites.first().isRegex)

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
        assertTrue(html.contains("--fs: 18px;"))
        assertTrue(html.contains("window.__applyTranslation"))
        assertTrue(html.contains("window.__applyTranslationTitle"))
        assertTrue(html.contains("window.__applyTranslationBlock"))
        assertTrue(html.contains("window.__scrollByViewport"))
        assertTrue(html.contains("bridge.onScroll(0, false, atBottom)"))
        assertTrue(html.contains("var lastAtBottom = null;"))
        assertTrue(html.contains("setTimeout(scheduleReport, 180)"))
        assertTrue(html.contains("data-tr-mode=\"original\""))
        assertTrue(html.contains("player.bilibili.com/player.html"))
        assertTrue(html.contains("youtube-nocookie.com/embed/"))
        assertTrue(html.contains("video-inline-player"))
        assertTrue(html.contains("preload = 'metadata'"))
        assertTrue(html.contains("#content a[href]"))
        assertTrue(html.contains("--top-inset: 112px;"))
        assertTrue(html.contains("--bottom-inset: 112px;"))
        assertTrue(html.contains("padding: var(--top-inset) 18px var(--bottom-inset) 18px;"))
        assertTrue(html.contains("pull-open-footer"))
        assertTrue(html.contains("opacity: 0;"))
        assertTrue(html.contains("visibility: hidden;"))
        assertTrue(html.contains("pointer-events: none;"))
        assertTrue(html.contains("is-pulling"))
        assertTrue(html.contains("bridge.onPullOpenOriginal"))
        assertTrue(html.contains("warn-retry-btn"))
        assertTrue(html.contains("bridge.onRetryExtract"))
        assertTrue(!html.contains("video-facade"))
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

        assertEquals("渤海拾贝", RssFormatters.displayFeedName("渤海拾贝", "https://www.bohaishibei.com/"))
        assertEquals("www.bohaishibei.com", RssFormatters.displayFeedName("   ", "https://www.bohaishibei.com/"))
    }

    @Test
    fun resolvesInitialArticleModeWithUserPreferencePriority() {
        val extracted = EntryDetailDto(
            id = 787,
            feedId = 3,
            url = "https://www.bohaishibei.com/post/116007/",
            extractedHtml = "<p>全文</p>",
            extractionStatus = "ok",
            preferIframe = false,
        )
        // Extracted entry on a normal feed defaults to Feed (0), NOT extracted (1)
        assertEquals(0, resolveInitialArticleMode(extracted, feedFetchFulltext = false, savedMode = null))
        // When feed enables fetch_fulltext_on_ingest, default to extracted (1)
        assertEquals(1, resolveInitialArticleMode(extracted, feedFetchFulltext = true, savedMode = null))
        // Explicit user choice (Feed = 0) overrides both extractedHtml and preferIframe
        assertEquals(
            0,
            resolveInitialArticleMode(extracted.copy(preferIframe = true), feedFetchFulltext = true, savedMode = 0),
        )
        // Rule preferIframe wins when user has not overridden
        assertEquals(
            2,
            resolveInitialArticleMode(extracted.copy(preferIframe = true), feedFetchFulltext = true, savedMode = null),
        )
        // Saved iframe falls back to Feed when URL is blank
        assertEquals(
            0,
            resolveInitialArticleMode(extracted.copy(url = ""), feedFetchFulltext = true, savedMode = 2),
        )
        // Per-feed default mode overrides feedFetchFulltext and preferIframe when entry has no override
        assertEquals(
            1,
            resolveInitialArticleMode(
                extracted.copy(preferIframe = true),
                feedFetchFulltext = false,
                savedMode = null,
                feedDefaultMode = 1,
            ),
        )
        // Explicit per-entry mode overrides per-feed default mode
        assertEquals(
            0,
            resolveInitialArticleMode(
                extracted,
                feedFetchFulltext = true,
                savedMode = 0,
                feedDefaultMode = 1,
            ),
        )
        // Per-feed iframe default falls back to Feed when URL is blank
        assertEquals(
            0,
            resolveInitialArticleMode(
                extracted.copy(url = ""),
                feedFetchFulltext = true,
                savedMode = null,
                feedDefaultMode = 2,
            ),
        )
        // Null per-feed default preserves preferIframe > feedFetchFulltext > 0 behavior
        assertEquals(
            2,
            resolveInitialArticleMode(
                extracted.copy(preferIframe = true),
                feedFetchFulltext = true,
                savedMode = null,
                feedDefaultMode = null,
            ),
        )
    }
}
