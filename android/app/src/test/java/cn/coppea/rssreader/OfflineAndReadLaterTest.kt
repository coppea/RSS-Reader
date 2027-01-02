package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.AiEntryCacheResponseDto
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import cn.coppea.rssreader.feature.rss.BatchStateMutationPayload
import cn.coppea.rssreader.feature.rss.EntryDetailDto
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.EntrySummaryDto
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.HttpStatusException
import cn.coppea.rssreader.feature.rss.LocalCacheStats
import cn.coppea.rssreader.feature.rss.LocalRssStorage
import cn.coppea.rssreader.feature.rss.LocalSearchTokenizer
import cn.coppea.rssreader.feature.rss.MarkAllReadMutationPayload
import cn.coppea.rssreader.feature.rss.OfflineMutationReplayer
import cn.coppea.rssreader.feature.rss.PendingMutationKind
import cn.coppea.rssreader.feature.rss.PendingMutationRecord
import cn.coppea.rssreader.feature.rss.RssClient
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.SetStateMutationPayload
import cn.coppea.rssreader.feature.rss.SyncCursor
import cn.coppea.rssreader.feature.rss.TimelineResponseDto
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class InMemoryLocalRssStorage : LocalRssStorage {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val feeds = mutableListOf<FeedDto>()
    private val entries = LinkedHashMap<Long, EntrySummaryDto>()
    private val contents = LinkedHashMap<Long, EntryDetailDto>()
    private val aiCache = LinkedHashMap<Pair<Long, String>, AiEntryCacheResponseDto>()
    private val mutations = mutableListOf<PendingMutationRecord>()
    private val syncCursors = LinkedHashMap<String, SyncCursor>()
    private val nextId = AtomicLong(1L)

    override fun replaceFeeds(feeds: List<FeedDto>) {
        val liveIds = feeds.map { it.id }.toSet()
        this.feeds.clear()
        this.feeds.addAll(feeds)
        entries.entries.removeAll { it.value.feedId !in liveIds }
        contents.entries.removeAll { it.value.feedId !in liveIds }
    }

    override fun upsertFeed(feed: FeedDto) {
        feeds.removeAll { it.id == feed.id }
        feeds.add(feed)
    }

    override fun getFeeds(): List<FeedDto> = feeds.toList()

    override fun upsertEntries(entries: List<EntrySummaryDto>) {
        for (e in entries) this.entries[e.id] = e
    }

    override fun queryTimeline(
        filter: EntryFilter,
        feedId: Long?,
        group: String?,
        label: String?,
        query: String,
        limit: Int,
        offset: Int,
    ): TimelineResponseDto {
        val groupMap = feeds.associate { it.id to it.groupName }
        val filtered = entries.values
            .filter { if (filter == EntryFilter.HIDDEN) it.ruleState == "hidden" else it.ruleState != "hidden" }
            .filter { feedId == null || it.feedId == feedId }
            .filter { feedId != null || group.isNullOrBlank() || groupMap[it.feedId] == group }
            .filter { if (filter == EntryFilter.UNREAD) !it.read else if (filter == EntryFilter.STARRED) it.starred else true }
            .filter { label.isNullOrBlank() || label in it.labels }
            .filter { query.isBlank() || it.title.contains(query, true) || it.snippet.contains(query, true) }
            .sortedWith(compareByDescending<EntrySummaryDto> { it.publishedAt }.thenByDescending { it.id })
        val sliced = filtered.drop(offset).take(limit + 1)
        val hasMore = sliced.size > limit
        val items = if (hasMore) sliced.take(limit) else sliced
        val unreadTotal = entries.values.count { !it.read && it.ruleState != "hidden" }
        return TimelineResponseDto(
            items = items,
            nextCursor = if (hasMore) "${offset + items.size}" else null,
            hasMore = hasMore,
            unreadTotal = unreadTotal,
        )
    }

    override fun upsertEntryDetail(detail: EntryDetailDto) {
        contents[detail.id] = detail
    }

    override fun getEntryDetail(entryId: Long): EntryDetailDto? = contents[entryId]

    override fun getSyncCursor(scopeKey: String): SyncCursor = syncCursors[scopeKey] ?: SyncCursor()

    override fun setSyncCursor(scopeKey: String, cursor: SyncCursor) {
        syncCursors[scopeKey] = cursor
    }

    override fun resetSyncCursor(scopeKey: String?) {
        if (scopeKey == null) syncCursors.clear() else syncCursors.remove(scopeKey)
    }

    override fun pruneContents(maxArticles: Int) {
        while (contents.size > maxArticles) {
            val first = contents.keys.firstOrNull() ?: break
            contents.remove(first)
        }
    }

    override fun pruneEntries(maxEntries: Int) {
        val nonStarred = entries.values
            .filter { !it.starred }
            .sortedWith(compareByDescending<EntrySummaryDto> { it.publishedAt }.thenByDescending { it.id })
        if (nonStarred.size > maxEntries) {
            nonStarred.drop(maxEntries).forEach { entries.remove(it.id) }
        }
    }

    override fun getUncachedUnreadEntryIds(limit: Int): List<Long> =
        entries.values.filter { !it.read && it.id !in contents }.take(limit).map { it.id }

    override fun getUnreadEntryIds(feedId: Long?, group: String?, limit: Int): List<Long> {
        val groupMap = feeds.associate { it.id to it.groupName }
        return entries.values
            .filter { !it.read && it.ruleState != "hidden" }
            .filter { feedId == null || it.feedId == feedId }
            .filter { feedId != null || group.isNullOrBlank() || groupMap[it.feedId] == group }
            .sortedWith(compareByDescending<EntrySummaryDto> { it.publishedAt }.thenByDescending { it.id })
            .take(limit)
            .map { it.id }
    }

    override fun upsertAiCache(entryId: Long, sourceMode: String, payload: AiEntryCacheResponseDto) {
        aiCache[entryId to sourceMode] = payload
    }

    override fun getAiCache(entryId: Long, sourceMode: String): AiEntryCacheResponseDto? =
        aiCache[entryId to sourceMode]

    override fun applyLocalEntryState(entryId: Long, read: Boolean?, starred: Boolean?) {
        entries[entryId]?.let { e ->
            entries[entryId] = e.copy(read = read ?: e.read, starred = starred ?: e.starred)
        }
        contents[entryId]?.let { d ->
            contents[entryId] = d.copy(read = read ?: d.read, starred = starred ?: d.starred)
        }
    }

    override fun applyLocalBatchState(ids: List<Long>, read: Boolean?, starred: Boolean?) {
        ids.forEach { applyLocalEntryState(it, read, starred) }
    }

    override fun applyLocalMarkAllRead(feedId: Long?, group: String?) {
        val groupMap = feeds.associate { it.id to it.groupName }
        entries.values
            .filter { feedId == null || it.feedId == feedId }
            .filter { feedId != null || group.isNullOrBlank() || groupMap[it.feedId] == group }
            .forEach { applyLocalEntryState(it.id, read = true, starred = null) }
    }

    override fun enqueueMutation(kind: PendingMutationKind, entryId: Long?, payloadJson: String): Long {
        if (kind == PendingMutationKind.SET_STATE && entryId != null) {
            val idx = mutations.indexOfLast { it.kind == PendingMutationKind.SET_STATE && it.entryId == entryId }
            if (idx >= 0) {
                val prev = json.decodeFromString<SetStateMutationPayload>(mutations[idx].payloadJson)
                val next = json.decodeFromString<SetStateMutationPayload>(payloadJson)
                val merged = SetStateMutationPayload(
                    entryId = entryId,
                    read = next.read ?: prev.read,
                    starred = next.starred ?: prev.starred,
                )
                val updated = mutations[idx].copy(payloadJson = json.encodeToString(merged))
                mutations[idx] = updated
                return updated.id
            }
        }
        val id = nextId.getAndIncrement()
        mutations.add(PendingMutationRecord(id, kind, entryId, payloadJson))
        return id
    }

    override fun listPendingMutations(): List<PendingMutationRecord> = mutations.toList()

    override fun deleteMutation(id: Long) {
        mutations.removeAll { it.id == id }
    }

    override fun incrementRetry(id: Long) {
        val idx = mutations.indexOfFirst { it.id == id }
        if (idx >= 0) {
            mutations[idx] = mutations[idx].copy(retryCount = mutations[idx].retryCount + 1)
        }
    }

    override fun getCacheStats(): LocalCacheStats = LocalCacheStats(
        cachedEntries = entries.size,
        cachedContents = contents.size,
        cachedAi = aiCache.size,
        pendingMutations = mutations.size,
        dbSizeBytes = 1024L,
    )

    override fun clearContentCache() {
        contents.clear()
        aiCache.clear()
    }

    override fun clearAll() {
        feeds.clear()
        entries.clear()
        contents.clear()
        aiCache.clear()
        mutations.clear()
        syncCursors.clear()
    }
}

class OfflineAndReadLaterTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun detectsFeedUrlsAndExtractsSharedTitles() {
        assertTrue(RssFormatters.looksLikeFeedUrl("https://example.com/feed.xml"))
        assertTrue(RssFormatters.looksLikeFeedUrl("https://example.com/rss"))
        assertTrue(RssFormatters.looksLikeFeedUrl("https://example.com/blog/atom.xml?lang=zh"))
        assertFalse(RssFormatters.looksLikeFeedUrl("https://example.com/posts/hello-world"))
        assertFalse(RssFormatters.looksLikeFeedUrl("https://mp.weixin.qq.com/s/abcdef"))

        assertEquals(
            "离线优先架构实践",
            RssFormatters.extractSharedTitle("离线优先架构实践 https://example.com/post", "https://example.com/post"),
        )
        assertNull(
            RssFormatters.extractSharedTitle("https://example.com/post", "https://example.com/post"),
        )
        assertEquals("512 B", RssFormatters.formatBytes(512L))
        assertEquals("2.0 KB", RssFormatters.formatBytes(2048L))
    }

    @Test
    fun localSearchTokenizerHandlesCjkBigramsEnglishAndSingleCharFallback() {
        val cjk = LocalSearchTokenizer.tokenize("离线缓存架构")
        assertTrue(cjk.contains("离线"))
        assertTrue(cjk.contains("线缓"))
        assertTrue(cjk.contains("缓存"))
        assertTrue(cjk.contains("存架"))
        assertTrue(cjk.contains("架构"))

        val mixed = LocalSearchTokenizer.tokenize("Kotlin 离线SQLite优化!")
        assertTrue(mixed.contains("kotlin"))
        assertTrue(mixed.contains("sqlite"))
        assertTrue(mixed.contains("离线"))
        assertTrue(mixed.contains("优化"))

        assertEquals(null, LocalSearchTokenizer.buildMatchQuery("测"))
        assertEquals(null, LocalSearchTokenizer.buildMatchQuery("a"))
        assertEquals(null, LocalSearchTokenizer.buildMatchQuery("   "))
        assertEquals("缓存 存架 架构", LocalSearchTokenizer.buildMatchQuery("缓存架构"))
    }

    @Test
    fun htmlBuilderNoLongerIncludesHorizontalSwipeNavigation() {
        val detail = EntryDetailDto(
            id = 42L,
            feedId = 1L,
            feedTitle = "测试源",
            title = "手势测试文章",
            feedHtml = "<p>正文内容</p>",
        )
        val html = ArticleHtmlBuilder.buildDocument(
            entry = detail,
            bodyHtml = detail.feedHtml,
            serverBase = "https://rss.example.com",
            isDark = true,
            fontSizeSp = 16,
            lineHeight = 1.75f,
        )
        assertFalse(html.contains("bridge.onHorizontalSwipe"))
        assertFalse(html.contains("isInHorizontalScroller"))
        assertFalse(html.contains("__scrollByViewport"))
    }

    @Test
    fun localStorageCoalescesStateMutationsAndFiltersOfflineTimeline() {
        val store = InMemoryLocalRssStorage()
        store.replaceFeeds(
            listOf(
                FeedDto(id = 1L, url = "https://a.example/rss", title = "源A", groupName = "科技"),
                FeedDto(id = 2L, url = "https://b.example/rss", title = "源B", groupName = "生活"),
            ),
        )
        store.upsertEntries(
            listOf(
                EntrySummaryDto(id = 10L, feedId = 1L, title = "Kotlin 离线缓存", snippet = "SQLite", publishedAt = 200L, read = false, starred = false, labels = listOf("安卓")),
                EntrySummaryDto(id = 11L, feedId = 2L, title = "周末做饭", snippet = "家常菜", publishedAt = 100L, read = true, starred = true),
            ),
        )

        val unread = store.queryTimeline(EntryFilter.UNREAD)
        assertEquals(1, unread.items.size)
        assertEquals(10L, unread.items.first().id)

        val starred = store.queryTimeline(EntryFilter.STARRED)
        assertEquals(1, starred.items.size)
        assertEquals(11L, starred.items.first().id)

        val searched = store.queryTimeline(EntryFilter.ALL, query = "SQLite")
        assertEquals(1, searched.items.size)

        // Coalesce read + starred mutations for entry 10
        val id1 = store.enqueueMutation(
            PendingMutationKind.SET_STATE,
            10L,
            json.encodeToString(SetStateMutationPayload(entryId = 10L, read = true, starred = null)),
        )
        val id2 = store.enqueueMutation(
            PendingMutationKind.SET_STATE,
            10L,
            json.encodeToString(SetStateMutationPayload(entryId = 10L, read = null, starred = true)),
        )
        assertEquals(id1, id2)
        val pending = store.listPendingMutations()
        assertEquals(1, pending.size)
        val merged = json.decodeFromString<SetStateMutationPayload>(pending.first().payloadJson)
        assertEquals(true, merged.read)
        assertEquals(true, merged.starred)

        val batchPayload = BatchStateMutationPayload(ids = listOf(1L, 2L), read = true)
        assertEquals(batchPayload, json.decodeFromString<BatchStateMutationPayload>(json.encodeToString(batchPayload)))
    }

    @Test
    fun rssClientCallsSyncBatchContentsBatchStateAndThrowsHttpStatusException() = runBlocking {
        val bodies = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex: HttpExchange ->
            val reqBody = ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
            bodies.add("${ex.requestMethod} ${ex.requestURI.path}?${ex.requestURI.rawQuery.orEmpty()} :: $reqBody")
            val (code, resp) = when (ex.requestURI.path) {
                "/api/sync" -> 200 to """{"feeds":[{"id":1,"url":"https://a.example/rss","title":"源A"}],"entries":[{"id":10,"feed_id":1,"title":"文章10","updated_at":500}],"nextSinceTs":500,"nextSinceId":10,"hasMore":false,"unreadTotal":1,"serverTime":999}"""
                "/api/entries/contents" -> 200 to """{"items":[{"id":10,"feed_id":1,"title":"文章10","feed_html":"<p>正文</p>"}],"missingIds":[999]}"""
                "/api/entries/batch-state" -> 200 to """{"updated":2,"ids":[1,2]}"""
                else -> 400 to """{"error":"参数错误"}"""
            }
            val bytes = resp.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = RssClient(OkHttpClient())

            val syncRes = client.sync(base, "tok", sinceTs = 100L, sinceId = 5L, limit = 50).getOrThrow()
            assertEquals(1, syncRes.entries.size)
            assertEquals(500L, syncRes.nextSinceTs)
            assertEquals(10L, syncRes.nextSinceId)
            assertTrue(bodies.any { it.contains("/api/sync?since_ts=100&since_id=5&limit=50") })

            val contents = client.getEntriesContents(base, "tok", listOf(10L, 999L, 10L)).getOrThrow()
            assertEquals(listOf(10L), contents.items.map { it.id })
            assertEquals(listOf(999L), contents.missingIds)
            assertTrue(bodies.any { it.contains("/api/entries/contents") && it.contains("\"ids\":[10,999]") })

            val batch = client.batchEntryState(base, "tok", listOf(1L, 2L, 2L), read = true).getOrThrow()
            assertEquals(2, batch.updated)
            assertTrue(bodies.any { it.contains("/api/entries/batch-state") && it.contains("\"ids\":[1,2]") })

            val err = client.getFeeds(base, "tok").exceptionOrNull()
            assertTrue(err is HttpStatusException)
            assertEquals(400, (err as HttpStatusException).statusCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineMutationReplayerHandlesSuccess4xxAnd5xxRetry() = runBlocking {
        val storage = InMemoryLocalRssStorage()
        val calls = CopyOnWriteArrayList<String>()
        val statusOverride = AtomicInteger(200)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex: HttpExchange ->
            ex.requestBody.use { it.readBytes() }
            val path = ex.requestURI.path
            calls.add(path)
            val overrideCode = statusOverride.get()
            val (code, resp) = when {
                overrideCode >= 500 -> overrideCode to """{"error":"server busy"}"""
                path == "/api/entries/1/state" -> 200 to """{"id":1,"read":true,"starred":true,"updated_at":1}"""
                path == "/api/entries/404/state" -> 404 to """{"error":"missing"}"""
                path == "/api/entries/batch-state" -> 200 to """{"updated":2,"ids":[2,3]}"""
                path == "/api/entries/mark-all-read" -> 200 to """{"updated":5}"""
                else -> 404 to """{"error":"not found"}"""
            }
            val bytes = resp.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = RssClient(OkHttpClient())

            storage.enqueueMutation(
                PendingMutationKind.SET_STATE,
                1L,
                json.encodeToString(SetStateMutationPayload(entryId = 1L, read = true, starred = true)),
            )
            storage.enqueueMutation(
                PendingMutationKind.SET_STATE,
                404L,
                json.encodeToString(SetStateMutationPayload(entryId = 404L, read = true)),
            )
            storage.enqueueMutation(
                PendingMutationKind.BATCH_STATE,
                null,
                json.encodeToString(BatchStateMutationPayload(ids = listOf(2L, 3L), read = true)),
            )
            storage.enqueueMutation(
                PendingMutationKind.MARK_ALL_READ,
                null,
                json.encodeToString(MarkAllReadMutationPayload(feedId = 1L)),
            )

            val outcome = OfflineMutationReplayer.replayPending(storage, client, base, "tok")
            assertFalse(outcome.hitOfflineError)
            assertEquals(3, outcome.flushed)
            assertTrue(storage.listPendingMutations().isEmpty())

            // 5xx keeps mutation in queue and increments retry count
            statusOverride.set(503)
            storage.enqueueMutation(
                PendingMutationKind.SET_STATE,
                9L,
                json.encodeToString(SetStateMutationPayload(entryId = 9L, read = true)),
            )
            val failOutcome = OfflineMutationReplayer.replayPending(storage, client, base, "tok")
            assertTrue(failOutcome.hitOfflineError)
            assertEquals(0, failOutcome.flushed)
            assertEquals(1, storage.listPendingMutations().size)
            assertEquals(1, storage.listPendingMutations().first().retryCount)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun pruneEntriesPreservesStarredItems() {
        val storage = InMemoryLocalRssStorage()
        storage.upsertEntries(
            listOf(
                EntrySummaryDto(id = 1L, feedId = 1L, title = "Old Starred", publishedAt = 10L, starred = true),
                EntrySummaryDto(id = 2L, feedId = 1L, title = "Old Normal", publishedAt = 20L, starred = false),
                EntrySummaryDto(id = 3L, feedId = 1L, title = "Mid Normal", publishedAt = 30L, starred = false),
                EntrySummaryDto(id = 4L, feedId = 1L, title = "New Normal", publishedAt = 40L, starred = false),
            ),
        )
        storage.pruneEntries(maxEntries = 2)
        val remainingIds = storage.queryTimeline(EntryFilter.ALL, limit = 10).items.map { it.id }.toSet()
        assertEquals(setOf(1L, 3L, 4L), remainingIds)
    }
}
