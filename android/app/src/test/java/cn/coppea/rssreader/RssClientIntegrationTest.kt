package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.RuleActionsDto
import cn.coppea.rssreader.feature.rss.RuleConditionDto
import cn.coppea.rssreader.feature.rss.RuleInputDto
import cn.coppea.rssreader.feature.rss.RuleMatchDto
import cn.coppea.rssreader.feature.rss.RuleRewriteDto
import cn.coppea.rssreader.feature.rss.RssClient
import cn.coppea.rssreader.feature.rss.TranslatableBlockDto
import cn.coppea.rssreader.feature.rss.UpdateAiSettingsInput
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class RssClientIntegrationTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var client: RssClient
    private val recordedRequests = CopyOnWriteArrayList<String>()
    private val recordedBodies = CopyOnWriteArrayList<String>()

    @Volatile
    private var sseErrorMode: Boolean = false

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex -> handle(ex) }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        val http = OkHttpClient.Builder().build()
        client = RssClient(http, http)
        recordedRequests.clear()
        recordedBodies.clear()
        sseErrorMode = false
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun respond(ex: HttpExchange, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", contentType)
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun handle(ex: HttpExchange) {
        val method = ex.requestMethod
        val path = ex.requestURI.path
        val query = ex.requestURI.rawQuery.orEmpty()
        val fullPath = if (query.isNotEmpty()) "$path?$query" else path
        recordedRequests.add("$method $fullPath")

        // Drain request body
        val reqBody = ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
        recordedBodies.add("$method $path :: $reqBody")

        when {
            path == "/api/health" -> respond(
                ex,
                200,
                "application/json",
                """{"ok":true,"uptimeSec":10,"feedCount":2,"entryCount":5,"unreadCount":3,"dueFeedCount":0,"timestamp":1700000000000}""",
            )
            path == "/api/session" -> respond(ex, 200, "application/json", """{"authenticated":true}""")
            method == "GET" && path == "/api/feeds" -> respond(
                ex,
                200,
                "application/json",
                """[{"id":1,"url":"https://a.example/rss","site_url":"https://a.example/","title":"源A","group_name":"默认","enabled":true,"poll_interval_sec":1800,"fetch_fulltext_on_ingest":false,"use_proxy":false,"unread_count":2,"total_count":5,"created_at":1700000000000}]""",
            )
            method == "POST" && path == "/api/feeds" -> respond(
                ex,
                201,
                "application/json",
                """{"feed":{"id":2,"url":"https://b.example/rss","site_url":"https://b.example/","title":"源B","group_name":"科技","enabled":true,"poll_interval_sec":1800,"fetch_fulltext_on_ingest":true,"use_proxy":true,"unread_count":1,"total_count":1,"created_at":1700000000000},"refresh":{"feedId":2,"status":"ok","added":1,"skipped":0}}""",
            )
            method == "PATCH" && path == "/api/feeds/2" -> respond(
                ex,
                200,
                "application/json",
                """{"id":2,"url":"https://b.example/rss","site_url":"https://b.example/","title":"新备注","group_name":"精选","enabled":false,"poll_interval_sec":1800,"fetch_fulltext_on_ingest":false,"use_proxy":false,"unread_count":1,"total_count":1,"created_at":1700000000000}""",
            )
            method == "DELETE" && path == "/api/feeds/2" -> respond(ex, 200, "application/json", """{"ok":true}""")
            method == "POST" && path == "/api/feeds/1/refresh" -> respond(
                ex,
                200,
                "application/json",
                """{"feedId":1,"status":"ok","added":3,"skipped":1}""",
            )
            method == "POST" && path == "/api/feeds/refresh-all" -> respond(
                ex,
                200,
                "application/json",
                """{"results":[{"feedId":1,"status":"ok","added":2,"skipped":0}]}""",
            )
            method == "POST" && path == "/api/feeds/seed-defaults" -> respond(
                ex,
                200,
                "application/json",
                """{"added":3,"skipped":1}""",
            )
            method == "POST" && path == "/api/feeds/import-opml" -> respond(
                ex,
                200,
                "application/json",
                """{"added":2,"skipped":1,"total":3,"errors":[]}""",
            )
            method == "GET" && path == "/api/feeds/export-opml" -> respond(
                ex,
                200,
                "application/xml",
                """<?xml version="1.0"?><opml version="2.0"><body/></opml>""",
            )
            method == "GET" && path == "/api/maintenance/retention" -> respond(
                ex,
                200,
                "application/json",
                """{"retentionDays":90,"totalEntries":100,"starredEntries":5,"expirableEntries":20}""",
            )
            method == "PUT" && path == "/api/maintenance/retention" -> respond(
                ex,
                200,
                "application/json",
                """{"retentionDays":30,"totalEntries":100,"starredEntries":5,"expirableEntries":45}""",
            )
            method == "POST" && path == "/api/maintenance/purge" -> respond(
                ex,
                200,
                "application/json",
                """{"deleted":45,"remaining":55,"retentionDays":30,"ranAt":1700000000000}""",
            )
            method == "GET" && path == "/api/rules" -> respond(
                ex,
                200,
                "application/json",
                """[{"id":1,"name":"hlj.fun 自动全文","scope":"feed","feed_id":6,"group_name":null,"priority":100,"enabled":true,"match":{"mode":"any","conditions":[]},"actions":{"auto_extract":true},"updated_at":1798517028446},{"id":2,"name":"折叠线报推广","scope":"feed","feed_id":3,"group_name":null,"priority":100,"enabled":true,"match":{"mode":"any","conditions":[{"field":"title","op":"contains","value":"线报"}]},"actions":{"hide":false,"label":"推广","collapse":true},"updated_at":1798517115747}]""",
            )
            method == "POST" && path == "/api/rules" -> respond(
                ex,
                201,
                "application/json",
                """{"rule":{"id":3,"name":"新建规则","scope":"global","feed_id":null,"group_name":null,"priority":50,"enabled":true,"match":{"mode":"all","conditions":[{"field":"title","op":"contains","value":"广告","caseSensitive":false}]},"actions":{"hide":true,"label":"推广"},"updated_at":1798517200000},"replay":{"processed":12,"hidden":2,"collapsed":0,"labeled":2,"durationMs":9}}""",
            )
            method == "POST" && path == "/api/rules/preview" -> respond(
                ex,
                200,
                "application/json",
                """{"checked":50,"matched":3,"samples":[{"id":101,"feed_title":"示例源","title":"命中文章","published_at":1700000000000}]}""",
            )
            method == "PATCH" && path == "/api/rules/2" -> respond(
                ex,
                200,
                "application/json",
                """{"rule":{"id":2,"name":"折叠线报推广","scope":"feed","feed_id":3,"group_name":null,"priority":100,"enabled":false,"match":{"mode":"any","conditions":[]},"actions":{"collapse":true,"label":"优惠"},"updated_at":1798517115999},"replay":{"processed":10,"hidden":0,"collapsed":0,"labeled":0,"durationMs":12}}""",
            )
            method == "DELETE" && path == "/api/rules/2" -> respond(
                ex,
                200,
                "application/json",
                """{"ok":true,"replay":{"processed":10,"hidden":0,"collapsed":0,"labeled":0,"durationMs":8}}""",
            )
            method == "POST" && path == "/api/rules/replay" -> respond(
                ex,
                200,
                "application/json",
                """{"processed":70,"hidden":0,"collapsed":8,"labeled":8,"durationMs":15}""",
            )
            method == "GET" && path == "/api/timeline" -> respond(
                ex,
                200,
                "application/json",
                """{"items":[{"id":53,"feed_id":3,"feed_title":"博海拾贝","feed_site_url":"https://www.bohaishibei.com/","url":"https://www.bohaishibei.com/post/1/","title":"13.79元包邮","snippet":"摘要","published_at":1700000000000,"read":false,"starred":false,"rule_state":"collapsed","labels":["推广"],"rule_hits":[{"ruleId":2,"ruleName":"折叠线报推广","summary":["折叠"]}],"has_video":true,"thumbnail_url":"/img?u=1","thumbnail_proxy_url":null,"thumbnail_host":"assets.example","extraction_status":"none"}],"nextCursor":"1700000000000:53","hasMore":true,"unreadTotal":18}""",
            )
            method == "GET" && path == "/api/entries/53" -> respond(
                ex,
                200,
                "application/json",
                """{"id":53,"feed_id":3,"feed_title":"博海拾贝","title":"文章标题","feed_html":"<p>正文</p>","extracted_html":null,"plain_text":"正文","has_video":true}""",
            )
            method == "POST" && path == "/api/entries/53/extract" -> respond(
                ex,
                200,
                "application/json",
                """{"status":"ok","method":"defuddle","extracted_html":"<p>全文内容</p>","plain_text":"全文内容"}""",
            )
            method == "POST" && path == "/api/entries/53/state" -> respond(
                ex,
                200,
                "application/json",
                """{"id":53,"read":true,"starred":true,"updated_at":1700000000001}""",
            )
            method == "POST" && path == "/api/entries/mark-all-read" -> respond(
                ex,
                200,
                "application/json",
                """{"updated":5}""",
            )
            method == "POST" && path == "/api/img-hosts/report" -> respond(
                ex,
                200,
                "application/json",
                """{"ok":true,"host":"assets.example"}""",
            )
            method == "GET" && path == "/api/ai/settings" -> respond(
                ex,
                200,
                "application/json",
                """{"summaryBaseUrl":"https://api.example/v1","summaryHasApiKey":true,"summaryApiKeyPreview":"sk-***99","summaryModels":"gpt-4o-mini","translateProvider":"bilibili","translateModel":"Index-Translate-9B","targetLang":"zh-CN","defaultTranslateDisplay":"bilingual"}""",
            )
            method == "PUT" && path == "/api/ai/settings" -> respond(
                ex,
                200,
                "application/json",
                """{"summaryBaseUrl":"https://api.example/v1","summaryHasApiKey":true,"summaryApiKeyPreview":"sk-***99","summaryModels":"deepseek-chat","translateProvider":"shared","translateModel":"deepseek-chat","targetLang":"zh-CN","defaultTranslateDisplay":"translated"}""",
            )
            method == "POST" && path == "/api/ai/test" -> respond(
                ex,
                200,
                "application/json",
                """{"ok":true,"channel":"summary","model":"gpt-4o-mini","latencyMs":120,"sample":"OK"}""",
            )
            method == "GET" && path == "/api/entries/53/ai/cache" -> respond(
                ex,
                200,
                "application/json",
                """{"summary":{"markdown":"缓存摘要","provider":"openai","model":"gpt-4o-mini","cached":true,"createdAt":1},"translation":{"title":"标题译文","blocks":{"b0":"段落译文"},"provider":"bilibili","model":"Index-Translate-9B","lang":"zh-CN","cached":true,"createdAt":2}}""",
            )
            method == "POST" && path == "/api/entries/53/ai/summary" -> {
                val sse = if (sseErrorMode) {
                    "event: error\ndata: {\"error\":\"上游限流\"}\n\n"
                } else {
                    "event: meta\ndata: {\"provider\":\"openai\",\"model\":\"gpt-4o-mini\",\"lang\":\"zh-CN\"}\n\n" +
                        "event: delta\ndata: {\"text\":\"第一段\"}\n\n" +
                        "event: delta\ndata: {\"text\":\"第二段\"}\n\n" +
                        "event: done\ndata: {\"markdown\":\"第一段第二段\",\"provider\":\"openai\",\"model\":\"gpt-4o-mini\",\"cached\":false,\"createdAt\":1}\n\n"
                }
                respond(ex, 200, "text/event-stream; charset=utf-8", sse)
            }
            method == "POST" && path == "/api/entries/53/ai/translate" -> {
                val sse = if (sseErrorMode) {
                    "event: error\ndata: {\"error\":\"翻译超时\"}\n\n"
                } else {
                    "event: start\ndata: {\"total\":2,\"skipped\":0,\"lang\":\"zh-CN\",\"provider\":\"bilibili\",\"model\":\"Index-Translate-9B\"}\n\n" +
                        "event: title\ndata: {\"text\":\"中文标题\",\"done\":1,\"total\":2}\n\n" +
                        "event: block\ndata: {\"id\":\"b0\",\"text\":\"中文正文\",\"done\":2,\"total\":2}\n\n" +
                        "event: done\ndata: {\"title\":\"中文标题\",\"blocks\":{\"b0\":\"中文正文\"},\"provider\":\"bilibili\",\"model\":\"Index-Translate-9B\",\"lang\":\"zh-CN\",\"cached\":false,\"createdAt\":2}\n\n"
                }
                respond(ex, 200, "text/event-stream; charset=utf-8", sse)
            }
            else -> respond(ex, 404, "application/json", """{"error":"not found"}""")
        }
    }

    @Test
    fun exercisesAllFeedRuleMaintenanceAndTimelineEndpoints() = runBlocking {
        val conn = client.checkConnection(baseUrl, "tok").getOrThrow()
        assertTrue(conn.authenticated)
        assertEquals(2, conn.health.feedCount)

        assertEquals(1, client.getFeeds(baseUrl, "tok").getOrThrow().size)
        val created = client.createFeed(baseUrl, "tok", "https://b.example/rss", "源B", "科技", true, true, "remove").getOrThrow()
        assertEquals(2L, created.feed.id)
        assertEquals("新备注", client.updateFeed(baseUrl, "tok", 2L, title = "新备注", groupName = "精选", enabled = false, contentCleanupMode = "off").getOrThrow().title)
        assertTrue(recordedBodies.any { it.startsWith("POST /api/feeds ::") && it.contains("\"content_cleanup_mode\":\"remove\"") })
        assertTrue(recordedBodies.any { it.startsWith("PATCH /api/feeds/2 ::") && it.contains("\"content_cleanup_mode\":\"off\"") })
        assertTrue(client.deleteFeed(baseUrl, "tok", 2L).isSuccess)
        assertEquals(3, client.refreshFeed(baseUrl, "tok", 1L).getOrThrow().added)
        assertEquals(2, client.refreshAllFeeds(baseUrl, "tok").getOrThrow().results.first().added)
        val seeded = client.seedDefaultFeeds(baseUrl, "tok").getOrThrow()
        assertEquals(3, seeded.added)
        assertEquals(1, seeded.skipped)
        assertEquals(2, client.importOpml(baseUrl, "tok", "<opml/>").getOrThrow().added)
        assertTrue(client.exportOpml(baseUrl, "tok").getOrThrow().contains("<opml"))

        assertEquals(90, client.getRetention(baseUrl, "tok").getOrThrow().retentionDays)
        assertEquals(30, client.saveRetentionDays(baseUrl, "tok", 30).getOrThrow().retentionDays)
        assertEquals(45, client.purgeExpired(baseUrl, "tok", 30).getOrThrow().deleted)

        val rules = client.getRules(baseUrl, "tok").getOrThrow()
        assertEquals(2, rules.size)
        assertTrue(rules[0].actions.autoExtract)
        assertTrue(rules[1].actions.collapse)
        assertEquals("推广", rules[1].actions.label)
        assertFalse(client.setRuleEnabled(baseUrl, "tok", 2L, false).getOrThrow().rule?.enabled ?: true)
        val ruleInput = RuleInputDto(
            name = "新建规则",
            scope = "global",
            priority = 50,
            enabled = true,
            match = RuleMatchDto(
                mode = "all",
                conditions = listOf(RuleConditionDto(field = "title", op = "contains", value = "广告")),
            ),
            actions = RuleActionsDto(
                hide = true,
                label = "推广",
                rewrites = listOf(
                    RuleRewriteDto(target = "html", pattern = "版权归原作者所有", replacement = "", isRegex = true),
                    RuleRewriteDto(target = "title", pattern = "", replacement = "", isRegex = false),
                ),
            ),
            replayAfter = true,
        )
        val createdRule = client.createRule(baseUrl, "tok", ruleInput).getOrThrow()
        assertEquals(3L, createdRule.rule?.id)
        assertEquals(12, createdRule.replay?.processed)
        val updatedRule = client.updateRule(baseUrl, "tok", 2L, ruleInput.copy(name = "更新规则")).getOrThrow()
        assertEquals("优惠", updatedRule.rule?.actions?.label)
        val previewRes = client.previewRule(baseUrl, "tok", ruleInput).getOrThrow()
        assertEquals(50, previewRes.checked)
        assertEquals(3, previewRes.matched)
        assertEquals("命中文章", previewRes.samples.first().title)
        val createBody = recordedBodies.first { it.startsWith("POST /api/rules ::") }
        assertTrue(createBody.contains("\"field\":\"title\""))
        assertTrue(createBody.contains("\"op\":\"contains\""))
        assertTrue(createBody.contains("\"replayAfter\":true"))
        assertTrue(createBody.contains("\"rewrites\":[{\"target\":\"html\",\"pattern\":\"版权归原作者所有\",\"replacement\":\"\",\"isRegex\":true}]"))
        assertFalse(createBody.contains("\"pattern\":\"\",\"replacement\""))
        assertEquals(10, client.deleteRule(baseUrl, "tok", 2L, replay = true).getOrThrow().replay?.processed)
        assertEquals(8, client.replayRules(baseUrl, "tok").getOrThrow().collapsed)

        val tl = client.getTimeline(baseUrl, "tok", EntryFilter.HIDDEN, feedId = 3L, group = "杂谈", label = "推广", query = "包邮", cursor = "c1", limit = 20).getOrThrow()
        assertEquals("collapsed", tl.items.first().ruleState)
        assertEquals("折叠线报推广", tl.items.first().ruleHits.first().ruleName)
        assertTrue(tl.items.first().hasVideo)
        assertTrue(recordedRequests.any { it.contains("filter=hidden") && it.contains("feedId=3") && it.contains("label=") && it.contains("cursor=c1") })

        assertEquals("文章标题", client.getEntry(baseUrl, "tok", 53L).getOrThrow().title)
        assertEquals("ok", client.extractEntry(baseUrl, "tok", 53L).getOrThrow().status)
        assertTrue(client.updateEntryState(baseUrl, "tok", 53L, read = true, starred = true).getOrThrow().starred)
        assertEquals(5, client.markAllRead(baseUrl, "tok", feedId = 3L, group = "杂谈").getOrThrow().updated)
        assertTrue(client.reportImgHost(baseUrl, "tok", "assets.example").isSuccess)
    }

    @Test
    fun exercisesAiSettingsCacheAndStreamingSuccessAndErrors() = runBlocking {
        assertEquals("gpt-4o-mini", client.getAiSettings(baseUrl, "tok").getOrThrow().summaryModels)
        assertEquals("deepseek-chat", client.saveAiSettings(baseUrl, "tok", UpdateAiSettingsInput(summaryModels = "deepseek-chat")).getOrThrow().summaryModels)
        assertTrue(client.testAiChannel(baseUrl, "tok", "summary").getOrThrow().ok)

        val cache = client.getEntryAiCache(baseUrl, "tok", 53L, "feed").getOrThrow()
        assertEquals("缓存摘要", cache.summary?.markdown)
        assertEquals("段落译文", cache.translation?.blocks?.get("b0"))

        val deltas = StringBuilder()
        var metaModel = ""
        val sumDone = client.streamEntrySummary(
            base = baseUrl,
            token = "tok",
            entryId = 53L,
            sourceMode = "feed",
            force = false,
            onMeta = { metaModel = it.model },
            onDelta = { deltas.append(it) },
            onDone = {},
        ).getOrThrow()
        assertEquals("gpt-4o-mini", metaModel)
        assertEquals("第一段第二段", deltas.toString())
        assertEquals("第一段第二段", sumDone.markdown)

        var trTitle = ""
        val trBlocks = mutableMapOf<String, String>()
        val trDone = client.streamEntryTranslate(
            base = baseUrl,
            token = "tok",
            entryId = 53L,
            sourceMode = "feed",
            title = "Hello",
            blocks = listOf(TranslatableBlockDto("b0", "Body")),
            force = false,
            onStart = {},
            onTitle = { trTitle = it.text },
            onBlock = { trBlocks[it.id] = it.text },
            onDone = {},
        ).getOrThrow()
        assertEquals("中文标题", trTitle)
        assertEquals("中文正文", trBlocks["b0"])
        assertEquals("中文正文", trDone.blocks["b0"])

        sseErrorMode = true
        val sumErr = client.streamEntrySummary(baseUrl, "tok", 53L, "feed", true, {}, {}, {})
        assertTrue(sumErr.isFailure)
        assertNotNull(sumErr.exceptionOrNull()?.message)
        assertTrue(sumErr.exceptionOrNull()?.message?.contains("上游限流") == true)

        val trErr = client.streamEntryTranslate(baseUrl, "tok", 53L, "feed", "T", listOf(TranslatableBlockDto("b0", "B")), true, {}, {}, {}, {})
        assertTrue(trErr.isFailure)
        assertTrue(trErr.exceptionOrNull()?.message?.contains("翻译超时") == true)
    }
}
