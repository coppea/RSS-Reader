package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.TimelineResponseDto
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
        assertEquals("https://rss.o9o.cn/img?u=abc", RssFormatters.resolveServerUrl("https://rss.o9o.cn", tl.items[0].thumbnailProxyUrl))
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
            title = "Hello \"World\" & <Tag>",
            feedHtml = """<p>Body</p><img src="https://cdn.example.com/a.jpg" data-proxy="/img?u=1" data-host="cdn.example.com" />""",
        )
        val html = ArticleHtmlBuilder.buildDocument(
            entry = entry,
            bodyHtml = entry.feedHtml,
            serverBase = "https://rss.o9o.cn",
            isDark = true,
            fontSizeSp = 18,
            lineHeight = 1.75f,
        )
        assertTrue(html.contains("Hello &quot;World&quot; &amp; &lt;Tag&gt;"))
        assertTrue(html.contains("Test &lt;Feed&gt;"))
        assertTrue(html.contains("data-proxy=\"https://rss.o9o.cn/img?u=1\""))
        assertTrue(html.contains("--fs: 18px;"))
    }
}
