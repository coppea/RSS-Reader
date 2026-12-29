package cn.coppea.rssreader.feature.rss

import android.content.Context
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.security.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class RssUiState(
    val config: RssServerConfig = RssServerConfig(),
    val configError: String? = null,
    val prefs: ReaderPrefs = ReaderPrefs(),
    val feeds: List<FeedDto> = emptyList(),
    val entries: List<EntrySummaryDto> = emptyList(),
    val unreadTotal: Int = 0,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val filter: EntryFilter = EntryFilter.UNREAD,
    val selectedFeedId: Long? = null,
    val selectedGroup: String? = null,
    val searchQuery: String = "",
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val entryCache: Map<Long, EntryDetailDto> = emptyMap(),
) {
    val groups: List<String>
        get() = feeds.map { it.groupName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

    val activeFeed: FeedDto?
        get() = selectedFeedId?.let { id -> feeds.firstOrNull { it.id == id } }

    val screenTitle: String
        get() = when {
            activeFeed != null -> RssFormatters.displayFeedName(activeFeed!!.title, activeFeed!!.siteUrl)
            !selectedGroup.isNullOrBlank() -> selectedGroup
            else -> "RSS 阅读器"
        }

    val navigableIds: List<Long>
        get() = entries.map { it.id }
}

class RssStore(
    context: Context,
    private val secretStore: SecretStore,
    private val api: RssClient,
) {
    private val appContext = context.applicationContext
    private val secrets = secretStore.scoped(SECRET_SCOPE)
    private val prefsStore = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheFile = File(appContext.filesDir, CACHE_FILE_NAME)
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val reportedHosts = HashSet<String>()

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<RssUiState> = _state.asStateFlow()

    private fun loadInitialState(): RssUiState {
        var configError: String? = null
        val savedBase = runCatching { secrets.get(KEY_BASE).orEmpty() }
            .onFailure { configError = it.message }
            .getOrDefault("")
        val savedToken = runCatching { secrets.get(KEY_TOKEN).orEmpty() }
            .onFailure { if (configError == null) configError = it.message }
            .getOrDefault("")

        val prefs = ReaderPrefs(
            fontSizeSp = prefsStore.getInt(KEY_FONT_SIZE, 16).coerceIn(14, 20),
            lineHeight = prefsStore.getFloat(KEY_LINE_HEIGHT, 1.75f).coerceIn(1.4f, 2.2f),
            showThumbnails = prefsStore.getBoolean(KEY_SHOW_THUMBNAILS, true),
            defaultFilter = EntryFilter.fromWire(prefsStore.getString(KEY_DEFAULT_FILTER, "unread")),
        )

        val cached = runCatching {
            if (cacheFile.exists()) {
                json.decodeFromString<RssCacheSnapshot>(cacheFile.readText(Charsets.UTF_8))
            } else {
                null
            }
        }.getOrNull()

        return RssUiState(
            config = RssServerConfig(base = savedBase, apiToken = savedToken),
            configError = configError,
            prefs = prefs,
            feeds = cached?.feeds.orEmpty(),
            entries = cached?.entries.orEmpty(),
            unreadTotal = cached?.unreadTotal ?: 0,
            filter = prefs.defaultFilter,
        )
    }

    fun saveConfig(rawBase: String, rawToken: String): Result<RssServerConfig> {
        val parsed = BaseUrl.parse(rawBase, strict = true)
        if (parsed.origin.isEmpty()) {
            return Result.failure(IllegalArgumentException(parsed.message))
        }
        val cleanToken = rawToken.trim()
        if (cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("请填写 APP_TOKEN"))
        }
        return runCatching {
            secrets.writeAtomic(
                mapOf(
                    KEY_BASE to parsed.origin,
                    KEY_TOKEN to cleanToken,
                ),
            )
            val next = RssServerConfig(base = parsed.origin, apiToken = cleanToken)
            _state.update { it.copy(config = next, configError = null, error = null) }
            next
        }
    }

    fun clearConfig(): Result<Unit> = runCatching {
        secrets.clear()
        runCatching { cacheFile.delete() }
        _state.update {
            it.copy(
                config = RssServerConfig(),
                configError = null,
                feeds = emptyList(),
                entries = emptyList(),
                unreadTotal = 0,
                nextCursor = null,
                hasMore = false,
                selectedFeedId = null,
                selectedGroup = null,
                entryCache = emptyMap(),
                error = null,
            )
        }
    }

    fun updatePrefs(transform: (ReaderPrefs) -> ReaderPrefs) {
        val next = transform(_state.value.prefs)
        prefsStore.edit()
            .putInt(KEY_FONT_SIZE, next.fontSizeSp)
            .putFloat(KEY_LINE_HEIGHT, next.lineHeight)
            .putBoolean(KEY_SHOW_THUMBNAILS, next.showThumbnails)
            .putString(KEY_DEFAULT_FILTER, next.defaultFilter.wire)
            .apply()
        _state.update { it.copy(prefs = next) }
    }

    suspend fun testConnection(rawBase: String, rawToken: String): Result<ConnectionCheckResult> {
        val parsed = BaseUrl.parse(rawBase, strict = true)
        if (parsed.origin.isEmpty()) {
            return Result.failure(IllegalArgumentException(parsed.message))
        }
        val cleanToken = rawToken.trim()
        if (cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先填写 APP_TOKEN"))
        }
        return api.checkConnection(parsed.origin, cleanToken)
    }

    suspend fun loadInitial(forceFeeds: Boolean = true) {
        val cfg = _state.value.config
        if (!cfg.isReady) return
        if (forceFeeds) {
            api.getFeeds(cfg.normalizedBase, cfg.apiToken)
                .onSuccess { feeds ->
                    _state.update { it.copy(feeds = feeds) }
                    persistCacheAsync()
                }
        }
        reloadTimeline(showSpinner = _state.value.entries.isEmpty())
    }

    suspend fun reloadFeeds(): Result<List<FeedDto>> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getFeeds(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { feeds ->
                _state.update { it.copy(feeds = feeds) }
                persistCacheAsync()
            }
    }

    suspend fun reloadTimeline(showSpinner: Boolean = true): Result<TimelineResponseDto> {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        _state.update { it.copy(loading = showSpinner, error = null) }
        return api.getTimeline(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            filter = st.filter,
            feedId = st.selectedFeedId,
            group = st.selectedGroup,
            query = st.searchQuery,
            cursor = null,
            limit = 30,
        ).onSuccess { res ->
            _state.update {
                it.copy(
                    entries = res.items,
                    unreadTotal = res.unreadTotal,
                    nextCursor = res.nextCursor,
                    hasMore = res.hasMore,
                    loading = false,
                    error = null,
                )
            }
            if (st.selectedFeedId == null && st.selectedGroup == null && st.searchQuery.isBlank()) {
                persistCacheAsync()
            }
        }.onFailure { err ->
            _state.update { it.copy(loading = false, error = err.message ?: "加载失败") }
        }
    }

    suspend fun loadMore() {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady || !st.hasMore || st.loadingMore || st.nextCursor.isNullOrBlank()) return
        _state.update { it.copy(loadingMore = true) }
        api.getTimeline(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            filter = st.filter,
            feedId = st.selectedFeedId,
            group = st.selectedGroup,
            query = st.searchQuery,
            cursor = st.nextCursor,
            limit = 30,
        ).onSuccess { res ->
            _state.update { cur ->
                val seen = cur.entries.asSequence().map { it.id }.toHashSet()
                val appended = res.items.filter { seen.add(it.id) }
                cur.copy(
                    entries = cur.entries + appended,
                    unreadTotal = res.unreadTotal,
                    nextCursor = res.nextCursor,
                    hasMore = res.hasMore,
                    loadingMore = false,
                )
            }
        }.onFailure {
            _state.update { it.copy(loadingMore = false) }
        }
    }

    suspend fun pullRefresh(): Result<Int> {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        _state.update { it.copy(refreshing = true) }
        return try {
            val added = if (st.selectedFeedId != null) {
                api.refreshFeed(cfg.normalizedBase, cfg.apiToken, st.selectedFeedId).getOrThrow().added
            } else {
                api.refreshAllFeeds(cfg.normalizedBase, cfg.apiToken).getOrThrow().results.sumOf { it.added }
            }
            reloadFeeds()
            reloadTimeline(showSpinner = false)
            Result.success(added)
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    suspend fun refreshSingleFeed(feedId: Long): Result<RefreshFeedResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.refreshFeed(cfg.normalizedBase, cfg.apiToken, feedId)
            .onSuccess {
                reloadFeeds()
                if (_state.value.selectedFeedId == null || _state.value.selectedFeedId == feedId) {
                    reloadTimeline(showSpinner = false)
                }
            }
    }

    suspend fun selectFilter(filter: EntryFilter) {
        if (_state.value.filter == filter) return
        _state.update { it.copy(filter = filter, nextCursor = null, hasMore = false) }
        reloadTimeline(showSpinner = true)
    }

    suspend fun selectGroup(group: String?) {
        val clean = group?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.selectedGroup == clean && _state.value.selectedFeedId == null) return
        _state.update {
            it.copy(
                selectedGroup = clean,
                selectedFeedId = null,
                nextCursor = null,
                hasMore = false,
            )
        }
        reloadTimeline(showSpinner = true)
    }

    suspend fun selectFeed(feedId: Long?) {
        if (_state.value.selectedFeedId == feedId && _state.value.selectedGroup == null) return
        _state.update {
            it.copy(
                selectedFeedId = feedId,
                selectedGroup = null,
                nextCursor = null,
                hasMore = false,
            )
        }
        reloadTimeline(showSpinner = true)
    }

    suspend fun applySearchQuery(query: String) {
        val clean = query.trim()
        if (_state.value.searchQuery == clean) return
        _state.update { it.copy(searchQuery = clean, nextCursor = null, hasMore = false) }
        reloadTimeline(showSpinner = false)
    }

    suspend fun loadEntry(entryId: Long, force: Boolean = false): Result<EntryDetailDto> {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        if (!force) {
            st.entryCache[entryId]?.let { return Result.success(it) }
        }
        return api.getEntry(cfg.normalizedBase, cfg.apiToken, entryId)
            .onSuccess { detail ->
                _state.update { cur ->
                    val nextCache = LinkedHashMap<Long, EntryDetailDto>(cur.entryCache)
                    nextCache[entryId] = detail
                    while (nextCache.size > MAX_ENTRY_CACHE) {
                        val firstKey = nextCache.keys.firstOrNull() ?: break
                        nextCache.remove(firstKey)
                    }
                    cur.copy(entryCache = nextCache)
                }
            }
    }

    suspend fun extractEntry(entryId: Long): Result<ExtractResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.extractEntry(cfg.normalizedBase, cfg.apiToken, entryId)
            .onSuccess { res ->
                _state.update { cur ->
                    val existing = cur.entryCache[entryId]
                    val nextCache = if (existing != null) {
                        cur.entryCache + (
                            entryId to existing.copy(
                                extractedHtml = res.extractedHtml ?: existing.extractedHtml,
                                plainText = res.plainText.ifBlank { existing.plainText },
                                extractionStatus = res.status,
                                extractionError = res.error,
                            )
                        )
                    } else {
                        cur.entryCache
                    }
                    val nextEntries = cur.entries.map { item ->
                        if (item.id == entryId) item.copy(extractionStatus = res.status) else item
                    }
                    cur.copy(entryCache = nextCache, entries = nextEntries)
                }
            }
    }

    suspend fun setEntryState(
        entryId: Long,
        read: Boolean? = null,
        starred: Boolean? = null,
    ): Result<EntryStateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))

        val prevEntries = _state.value.entries
        val prevUnread = _state.value.unreadTotal
        val prevDetail = _state.value.entryCache[entryId]
        val prevItem = prevEntries.firstOrNull { it.id == entryId }

        val targetRead = read ?: prevItem?.read ?: prevDetail?.read ?: false
        val wasRead = prevItem?.read ?: prevDetail?.read ?: targetRead
        val unreadDelta = when {
            !wasRead && targetRead -> -1
            wasRead && !targetRead -> 1
            else -> 0
        }

        // Optimistic update
        _state.update { cur ->
            val nextEntries = cur.entries.map { item ->
                if (item.id == entryId) {
                    item.copy(
                        read = read ?: item.read,
                        starred = starred ?: item.starred,
                    )
                } else {
                    item
                }
            }
            val nextCache = if (cur.entryCache.containsKey(entryId)) {
                val d = cur.entryCache.getValue(entryId)
                cur.entryCache + (
                    entryId to d.copy(
                        read = read ?: d.read,
                        starred = starred ?: d.starred,
                    )
                )
            } else {
                cur.entryCache
            }
            val feedId = prevItem?.feedId ?: prevDetail?.feedId
            val nextFeeds = if (feedId != null && unreadDelta != 0) {
                cur.feeds.map { f ->
                    if (f.id == feedId) f.copy(unreadCount = (f.unreadCount + unreadDelta).coerceAtLeast(0)) else f
                }
            } else {
                cur.feeds
            }
            cur.copy(
                entries = nextEntries,
                entryCache = nextCache,
                feeds = nextFeeds,
                unreadTotal = (cur.unreadTotal + unreadDelta).coerceAtLeast(0),
            )
        }

        return api.updateEntryState(cfg.normalizedBase, cfg.apiToken, entryId, read = read, starred = starred)
            .onFailure {
                // Roll back on failure
                _state.update { cur ->
                    val restoredCache = if (prevDetail != null) cur.entryCache + (entryId to prevDetail) else cur.entryCache
                    cur.copy(entries = prevEntries, unreadTotal = prevUnread, entryCache = restoredCache)
                }
            }
    }

    suspend fun markAllRead(feedId: Long? = null, group: String? = null): Result<Int> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.markAllRead(cfg.normalizedBase, cfg.apiToken, feedId = feedId, group = group)
            .map { it.updated }
            .onSuccess {
                reloadFeeds()
                reloadTimeline(showSpinner = false)
            }
    }

    fun reportImgHost(host: String) {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return
        synchronized(reportedHosts) {
            if (!reportedHosts.add(clean)) return
        }
        val cfg = _state.value.config
        if (!cfg.isReady) return
        cacheScope.launch {
            api.reportImgHost(cfg.normalizedBase, cfg.apiToken, clean)
        }
    }

    private fun persistCacheAsync() {
        val snapshot = _state.value.let {
            RssCacheSnapshot(
                feeds = it.feeds,
                entries = it.entries.take(40),
                unreadTotal = it.unreadTotal,
                filterWire = it.filter.wire,
                savedAt = System.currentTimeMillis(),
            )
        }
        cacheScope.launch {
            runCatching {
                cacheFile.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            }
        }
    }

    private companion object {
        const val SECRET_SCOPE = "rss_server"
        const val KEY_BASE = "base_url"
        const val KEY_TOKEN = "app_token"
        const val PREFS_NAME = "rss_reader_prefs_v1"
        const val KEY_FONT_SIZE = "font_size_sp"
        const val KEY_LINE_HEIGHT = "line_height"
        const val KEY_SHOW_THUMBNAILS = "show_thumbnails"
        const val KEY_DEFAULT_FILTER = "default_filter"
        const val CACHE_FILE_NAME = "rss_cache_v1.json"
        const val MAX_ENTRY_CACHE = 24
    }
}
