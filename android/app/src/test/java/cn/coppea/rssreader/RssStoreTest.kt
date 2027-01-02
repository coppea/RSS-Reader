package cn.coppea.rssreader

import cn.coppea.rssreader.core.security.SecretStore
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.EntrySummaryDto
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.PendingMutationKind
import cn.coppea.rssreader.feature.rss.RssClient
import cn.coppea.rssreader.feature.rss.RssPrefsEditor
import cn.coppea.rssreader.feature.rss.RssPrefsStore
import cn.coppea.rssreader.feature.rss.RssStore
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

internal class InMemorySecretStore : SecretStore {
    private val map = LinkedHashMap<String, String>()

    override fun get(scope: String, key: String): String? = map["$scope::$key"]

    override fun set(scope: String, key: String, value: String) {
        map["$scope::$key"] = value
    }

    override fun remove(scope: String, key: String) {
        map.remove("$scope::$key")
    }

    override fun writeAtomic(scope: String, entries: Map<String, String?>) {
        for ((k, v) in entries) {
            val full = "$scope::$k"
            if (v == null) map.remove(full) else map[full] = v
        }
    }

    override fun clearScope(scope: String) {
        val prefix = "$scope::"
        map.keys.removeAll { it.startsWith(prefix) }
    }
}

internal class InMemoryRssPrefsStore : RssPrefsStore {
    private val values = LinkedHashMap<String, Any>()

    override fun getString(key: String, default: String?): String? =
        (values[key] as? String) ?: default

    override fun getInt(key: String, default: Int): Int =
        (values[key] as? Int) ?: default

    override fun getFloat(key: String, default: Float): Float =
        (values[key] as? Float) ?: default

    override fun getBoolean(key: String, default: Boolean): Boolean =
        (values[key] as? Boolean) ?: default

    override fun edit(block: RssPrefsEditor.() -> Unit) {
        object : RssPrefsEditor {
            override fun putString(key: String, value: String) {
                values[key] = value
            }

            override fun putInt(key: String, value: Int) {
                values[key] = value
            }

            override fun putFloat(key: String, value: Float) {
                values[key] = value
            }

            override fun putBoolean(key: String, value: Boolean) {
                values[key] = value
            }

            override fun remove(key: String) {
                values.remove(key)
            }
        }.block()
    }
}

class RssStoreTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var prefsStore: InMemoryRssPrefsStore
    private lateinit var secretStore: InMemorySecretStore
    private lateinit var storage: InMemoryLocalRssStorage
    private lateinit var store: RssStore

    @Volatile
    private var lastRequestBody: String = ""

    @Volatile
    private var handler: (HttpExchange) -> Unit = { ex ->
        respond(ex, 404, """{"error":"unhandled"}""")
    }

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            lastRequestBody = ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
            handler(ex)
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        prefsStore = InMemoryRssPrefsStore()
        secretStore = InMemorySecretStore()
        storage = InMemoryLocalRssStorage()
        val http = OkHttpClient.Builder().build()
        store = RssStore(
            prefsStore = prefsStore,
            secretStore = secretStore,
            api = RssClient(http, http),
            storage = storage,
            legacyCacheFile = null,
        )
        assertTrue(store.saveConfig(baseUrl, "test-token").isSuccess)
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun respond(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun feedsJson(unreadCount: Int = 2): String =
        """[{"id":1,"url":"https://a.example/rss","site_url":"https://a.example/","title":"源A","group_name":"默认","enabled":true,"poll_interval_sec":1800,"fetch_fulltext_on_ingest":false,"use_proxy":false,"unread_count":$unreadCount,"total_count":3,"created_at":1700000000000}]"""

    private fun entryJson(id: Long, publishedAt: Long, read: Boolean = false): String =
        """{"id":$id,"feed_id":1,"feed_title":"源A","url":"https://a.example/$id","title":"文章$id","snippet":"摘要$id","published_at":$publishedAt,"read":$read,"starred":false}"""

    private suspend fun seedTwoUnreadInMemoryAndStorage(extraStorageOnlyEntry: Boolean = false) {
        val e1 = EntrySummaryDto(id = 1L, feedId = 1L, feedTitle = "源A", title = "文章1", publishedAt = 3000L, read = false)
        val e2 = EntrySummaryDto(id = 2L, feedId = 1L, feedTitle = "源A", title = "文章2", publishedAt = 2000L, read = false)
        val feed = FeedDto(id = 1L, url = "https://a.example/rss", title = "源A", groupName = "默认", unreadCount = if (extraStorageOnlyEntry) 3 else 2)
        storage.replaceFeeds(listOf(feed))
        val toStore = mutableListOf(e1, e2)
        if (extraStorageOnlyEntry) {
            toStore.add(EntrySummaryDto(id = 3L, feedId = 1L, feedTitle = "源A", title = "文章3", publishedAt = 1000L, read = false))
        }
        storage.upsertEntries(toStore)

        val unreadTotal = if (extraStorageOnlyEntry) 3 else 2
        handler = { ex ->
            when (ex.requestURI.path) {
                "/api/feeds" -> respond(ex, 200, feedsJson(unreadTotal))
                "/api/timeline" -> respond(
                    ex,
                    200,
                    """{"items":[${entryJson(1L, 3000L)},${entryJson(2L, 2000L)}],"nextCursor":null,"hasMore":false,"unreadTotal":$unreadTotal}""",
                )
                else -> respond(ex, 404, """{"error":"not found"}""")
            }
        }
        assertTrue(store.reloadFeeds().isSuccess)
        assertTrue(store.reloadTimeline(showSpinner = false).isSuccess)
    }

    @Test
    fun batchSetEntryStateRollsBackMemoryAndLeavesStorageUntouchedOn4xx() = runBlocking {
        seedTwoUnreadInMemoryAndStorage()
        handler = { ex ->
            if (ex.requestURI.path == "/api/entries/batch-state") {
                respond(ex, 400, """{"error":"bad request"}""")
            } else {
                respond(ex, 404, """{"error":"not found"}""")
            }
        }

        val res = store.batchSetEntryState(listOf(1L, 2L), read = true)
        assertTrue(res.isFailure)

        val st = store.state.value
        assertEquals(2, st.unreadTotal)
        assertEquals(2, st.feeds.single().unreadCount)
        assertTrue(st.entries.all { !it.read })
        assertTrue(st.entryStateOverrides.isEmpty())
        assertFalse(st.isOffline)
        assertEquals(2, storage.queryTimeline(EntryFilter.UNREAD).items.size)
        assertTrue(storage.listPendingMutations().isEmpty())
    }

    @Test
    fun batchSetEntryStateEnqueuesMutationAndPersistsLocallyOn5xx() = runBlocking {
        seedTwoUnreadInMemoryAndStorage()
        handler = { ex ->
            if (ex.requestURI.path == "/api/entries/batch-state") {
                respond(ex, 500, """{"error":"server error"}""")
            } else {
                respond(ex, 404, """{"error":"not found"}""")
            }
        }

        val res = store.batchSetEntryState(listOf(1L, 2L), read = true)
        assertTrue(res.isSuccess)
        assertEquals(2, res.getOrNull())

        val st = store.state.value
        assertTrue(st.isOffline)
        assertEquals(0, st.unreadTotal)
        assertTrue(st.entries.all { it.read })
        assertTrue(storage.queryTimeline(EntryFilter.UNREAD).items.isEmpty())
        val pending = storage.listPendingMutations()
        assertEquals(1, pending.size)
        assertEquals(PendingMutationKind.BATCH_STATE, pending.single().kind)
    }

    @Test
    fun markAllReadRollsBackMemoryAndLeavesStorageUntouchedOn401() = runBlocking {
        seedTwoUnreadInMemoryAndStorage(extraStorageOnlyEntry = true)
        handler = { ex ->
            if (ex.requestURI.path == "/api/entries/mark-all-read") {
                respond(ex, 401, """{"error":"unauthorized"}""")
            } else {
                respond(ex, 404, """{"error":"not found"}""")
            }
        }

        val res = store.markAllRead()
        assertTrue(res.isFailure)

        val st = store.state.value
        assertEquals(3, st.unreadTotal)
        assertEquals(3, st.feeds.single().unreadCount)
        assertTrue(st.entries.all { !it.read })
        assertTrue(st.entryStateOverrides.isEmpty())
        assertEquals(3, storage.queryTimeline(EntryFilter.UNREAD).items.size)
        assertTrue(storage.listPendingMutations().isEmpty())
    }

    @Test
    fun markAllReadEnqueuesMutationAndPersistsLocallyOn503() = runBlocking {
        seedTwoUnreadInMemoryAndStorage(extraStorageOnlyEntry = true)
        handler = { ex ->
            respond(ex, 503, """{"error":"service unavailable"}""")
        }

        val res = store.markAllRead()
        assertTrue(res.isSuccess)

        val st = store.state.value
        assertTrue(st.isOffline)
        assertEquals(0, st.unreadTotal)
        assertTrue(st.entries.all { it.read })
        assertTrue(storage.queryTimeline(EntryFilter.UNREAD).items.isEmpty())
        val pending = storage.listPendingMutations()
        assertEquals(1, pending.size)
        assertEquals(PendingMutationKind.MARK_ALL_READ, pending.single().kind)
    }

    @Test
    fun loadMoreSetsErrorOnFailureAndClearsOnRetrySuccess() = runBlocking {
        val failSecondPage = AtomicBoolean(true)
        handler = { ex ->
            val q = ex.requestURI.rawQuery.orEmpty()
            if (ex.requestURI.path == "/api/timeline") {
                if (q.contains("cursor=c2")) {
                    if (failSecondPage.get()) {
                        respond(ex, 400, """{"error":"bad cursor"}""")
                    } else {
                        respond(
                            ex,
                            200,
                            """{"items":[${entryJson(2L, 2000L)},${entryJson(3L, 1000L)}],"nextCursor":null,"hasMore":false,"unreadTotal":3}""",
                        )
                    }
                } else {
                    respond(
                        ex,
                        200,
                        """{"items":[${entryJson(1L, 3000L)},${entryJson(2L, 2000L)}],"nextCursor":"c2","hasMore":true,"unreadTotal":3}""",
                    )
                }
            } else {
                respond(ex, 404, """{"error":"not found"}""")
            }
        }

        assertTrue(store.reloadTimeline(showSpinner = false).isSuccess)
        assertEquals(2, store.state.value.entries.size)
        assertTrue(store.state.value.hasMore)

        // First loadMore fails with 400
        store.loadMore()
        assertFalse(store.state.value.loadingMore)
        assertNotNull(store.state.value.loadMoreError)
        assertEquals(2, store.state.value.entries.size)

        // Retry succeeds with duplicate entry #2 + new entry #3
        failSecondPage.set(false)
        store.loadMore()
        assertFalse(store.state.value.loadingMore)
        assertNull(store.state.value.loadMoreError)
        assertFalse(store.state.value.hasMore)
        assertEquals(listOf(1L, 2L, 3L), store.state.value.entries.map { it.id })
    }

    @Test
    fun refreshSettingsSummariesSurfacesErrorAndClearsOnRecovery() = runBlocking {
        val failAll = AtomicBoolean(true)
        handler = { ex ->
            if (failAll.get()) {
                respond(ex, 500, """{"error":"settings boom"}""")
            } else {
                when (ex.requestURI.path) {
                    "/api/maintenance/retention" -> respond(
                        ex,
                        200,
                        """{"retentionDays":30,"totalEntries":10,"starredEntries":1,"expirableEntries":2}""",
                    )
                    "/api/ai/settings" -> respond(
                        ex,
                        200,
                        """{"summaryBaseUrl":"https://api.example/v1","summaryHasApiKey":true,"summaryApiKeyPreview":"sk-***1","summaryModels":"gpt-4o-mini","translateProvider":"bilibili","translateModel":"Index-Translate-9B","targetLang":"zh-CN","defaultTranslateDisplay":"bilingual"}""",
                    )
                    "/api/rules" -> respond(
                        ex,
                        200,
                        """[{"id":1,"name":"r1","scope":"global","feed_id":null,"group_name":null,"priority":100,"enabled":true,"match":{"mode":"any","conditions":[]},"actions":{"hide":true},"updated_at":1700000000000}]""",
                    )
                    else -> respond(ex, 404, """{"error":"not found"}""")
                }
            }
        }

        val failRes = store.refreshSettingsSummaries()
        assertTrue(failRes.isFailure)
        assertNotNull(store.state.value.settingsSummaryError)

        failAll.set(false)
        val okRes = store.refreshSettingsSummaries()
        assertTrue(okRes.isSuccess)
        assertNull(store.state.value.settingsSummaryError)
        assertEquals(30, store.state.value.retentionSummary?.retentionDays)
        assertEquals("bilibili", store.state.value.aiSettingsSummary?.translateProvider)
        assertEquals(1, store.state.value.enabledRulesCount)
    }

    @Test
    fun setEntryStateRollsBackOn400() = runBlocking {
        seedTwoUnreadInMemoryAndStorage()
        handler = { ex ->
            if (ex.requestURI.path == "/api/entries/1/state") {
                respond(ex, 400, """{"error":"invalid state"}""")
            } else {
                respond(ex, 404, """{"error":"not found"}""")
            }
        }

        val res = store.setEntryState(1L, read = true)
        assertTrue(res.isFailure)

        val st = store.state.value
        assertEquals(2, st.unreadTotal)
        assertFalse(st.entries.first { it.id == 1L }.read)
        assertNull(st.entryStateOverrides[1L])
        assertEquals(2, storage.queryTimeline(EntryFilter.UNREAD).items.size)
    }

    @Test
    fun syncIncrementalPaginatesCursorPrefetchesInBatchAndFallsBackOffline() = runBlocking {
        var batchCalls = 0
        val offline = AtomicBoolean(false)
        handler = { ex ->
            if (offline.get()) {
                respond(ex, 503, """{"error":"offline"}""")
            } else {
                val q = ex.requestURI.rawQuery.orEmpty()
                when (ex.requestURI.path) {
                    "/api/sync" -> {
                        if (q.contains("since_ts=0&since_id=0")) {
                            respond(
                                ex,
                                200,
                                """{"feeds":${feedsJson(2)},"entries":[{"id":1,"feed_id":1,"feed_title":"源A","url":"https://a.example/1","title":"文章1","published_at":2000,"updated_at":500,"read":false,"starred":false}],"nextSinceTs":500,"nextSinceId":1,"hasMore":true,"unreadTotal":2,"serverTime":900}""",
                            )
                        } else {
                            respond(
                                ex,
                                200,
                                """{"feeds":${feedsJson(2)},"entries":[{"id":2,"feed_id":1,"feed_title":"源A","url":"https://a.example/2","title":"文章2","published_at":3000,"updated_at":500,"read":false,"starred":false}],"nextSinceTs":500,"nextSinceId":2,"hasMore":false,"unreadTotal":2,"serverTime":901}""",
                            )
                        }
                    }
                    "/api/entries/contents" -> {
                        batchCalls += 1
                        respond(
                            ex,
                            200,
                            """{"items":[{"id":1,"feed_id":1,"title":"文章1","feed_html":"<p>1</p>"},{"id":2,"feed_id":1,"title":"文章2","feed_html":"<p>2</p>"}],"missingIds":[]}""",
                        )
                    }
                    else -> respond(ex, 404, """{"error":"not found"}""")
                }
            }
        }

        val res = store.syncIncremental(showSpinner = true)
        assertTrue(res.isSuccess)
        val st = store.state.value
        assertFalse(st.isOffline)
        assertEquals(2, st.entries.size)
        assertEquals(listOf(2L, 1L), st.entries.map { it.id })
        assertEquals(500L, storage.getSyncCursor(baseUrl).sinceTs)
        assertEquals(2L, storage.getSyncCursor(baseUrl).sinceId)

        val prefetched = store.prefetchUnreadContents(maxFetch = 20)
        assertEquals(2, prefetched)
        assertEquals(1, batchCalls)
        assertEquals("<p>1</p>", storage.getEntryDetail(1L)?.feedHtml)
        assertEquals("<p>2</p>", storage.getEntryDetail(2L)?.feedHtml)

        offline.set(true)
        val offlineRes = store.syncIncremental(showSpinner = false)
        assertTrue(offlineRes.isFailure)
        assertTrue(store.state.value.isOffline)
        assertEquals(2, store.state.value.entries.size)
    }

    @Test
    fun selectGroupFiltersTimelineByGroupAndResetsToAll() = runBlocking {
        seedTwoUnreadInMemoryAndStorage()
        val timelineQueries = mutableListOf<String>()
        handler = { ex ->
            when (ex.requestURI.path) {
                "/api/timeline" -> {
                    timelineQueries.add(ex.requestURI.query.orEmpty())
                    respond(ex, 200, """{"items":[],"nextCursor":null,"hasMore":false,"unreadTotal":2}""")
                }
                else -> respond(ex, 404, """{"error":"not found"}""")
            }
        }

        store.selectGroup("新闻")
        val grouped = store.state.value
        assertEquals("新闻", grouped.selectedGroup)
        assertNull(grouped.nextCursor)
        assertTrue(grouped.entries.isEmpty())
        assertTrue(timelineQueries.last().contains("group=新闻"))

        // 重复点同一颗胶囊不重复请求
        store.selectGroup("新闻")
        assertEquals(1, timelineQueries.size)

        // 点回「全部」：请求里不再带 group
        store.selectGroup(null)
        val all = store.state.value
        assertNull(all.selectedGroup)
        assertEquals(2, timelineQueries.size)
        assertFalse(timelineQueries.last().contains("group="))
    }

    @Test
    fun prefetchEntriesWarmsCacheSkippingExistingAndPersistsTypographyPrefs() = runBlocking {
        val requestedBodies = mutableListOf<String>()
        handler = { ex ->
            when (ex.requestURI.path) {
                "/api/entries/contents" -> {
                    requestedBodies.add(lastRequestBody)
                    respond(
                        ex,
                        200,
                        """{"items":[{"id":2,"feed_id":1,"title":"文章2","feed_html":"<p>预取2</p>"}],"missingIds":[]}""",
                    )
                }
                else -> respond(ex, 404, """{"error":"not found"}""")
            }
        }

        // 预置 id=1 到本地 SQLite，id=2 走远端批量预取
        storage.upsertEntryDetail(
            EntryDetailDto(id = 1L, feedId = 1L, title = "文章1", feedHtml = "<p>本地1</p>"),
        )
        store.prefetchEntries(listOf(1L, 2L, 2L))
        assertEquals(1, requestedBodies.size)
        assertTrue(requestedBodies.first().contains("2"))
        assertFalse(requestedBodies.first().contains("1"))
        assertEquals("<p>本地1</p>", store.state.value.entryCache[1L]?.feedHtml)
        assertEquals("<p>预取2</p>", store.state.value.entryCache[2L]?.feedHtml)

        // 全部已命中内存缓存时不再发起网络请求
        store.prefetchEntries(listOf(1L, 2L))
        assertEquals(1, requestedBodies.size)

        // 正文排版偏好持久化
        store.updatePrefs { it.copy(articleFontSizeSp = 20, articleLineHeight = 1.95f) }
        val reloaded = RssStore(
            prefsStore = prefsStore,
            secretStore = secretStore,
            api = RssClient(OkHttpClient(), OkHttpClient()),
            storage = storage,
        )
        assertEquals(20, reloaded.state.value.prefs.articleFontSizeSp)
        assertEquals(1.95f, reloaded.state.value.prefs.articleLineHeight, 0.001f)
    }

    @Test
    fun setArticleNavIdsStoresTitlesAndClearConfigResetsThem() {
        store.setArticleNavIds(
            ids = listOf(10L, 20L),
            titles = mapOf(10L to "上一篇标题", 20L to "下一篇标题"),
        )
        assertEquals(listOf(10L, 20L), store.state.value.articleNavIds)
        assertEquals(
            mapOf(10L to "上一篇标题", 20L to "下一篇标题"),
            store.state.value.articleNavTitles,
        )

        store.clearConfig()
        assertTrue(store.state.value.articleNavIds.isEmpty())
        assertTrue(store.state.value.articleNavTitles.isEmpty())
    }
}
