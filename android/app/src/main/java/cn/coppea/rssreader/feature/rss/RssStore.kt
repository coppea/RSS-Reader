package cn.coppea.rssreader.feature.rss

import android.content.Context
import android.content.SharedPreferences
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.security.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

interface RssPrefsEditor {
    fun putString(key: String, value: String)
    fun putInt(key: String, value: Int)
    fun putFloat(key: String, value: Float)
    fun putBoolean(key: String, value: Boolean)
    fun remove(key: String)
}

interface RssPrefsStore {
    fun getString(key: String, default: String? = null): String?
    fun getInt(key: String, default: Int): Int
    fun getFloat(key: String, default: Float): Float
    fun getBoolean(key: String, default: Boolean): Boolean
    fun edit(block: RssPrefsEditor.() -> Unit)
}

class AndroidSharedPrefsStore(
    private val prefs: SharedPreferences,
) : RssPrefsStore {
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun getFloat(key: String, default: Float): Float = prefs.getFloat(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun edit(block: RssPrefsEditor.() -> Unit) {
        val editor = prefs.edit()
        object : RssPrefsEditor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }
            override fun putInt(key: String, value: Int) {
                editor.putInt(key, value)
            }
            override fun putFloat(key: String, value: Float) {
                editor.putFloat(key, value)
            }
            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }
            override fun remove(key: String) {
                editor.remove(key)
            }
        }.block()
        editor.apply()
    }
}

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
    val selectedLabel: String? = null,
    val searchQuery: String = "",
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: String? = null,
    val refreshing: Boolean = false,
    val isOffline: Boolean = false,
    val pendingSyncCount: Int = 0,
    val localCacheStats: LocalCacheStats = LocalCacheStats(),
    val error: String? = null,
    val settingsSummaryError: String? = null,
    val entryCache: Map<Long, EntryDetailDto> = emptyMap(),
    val articleNavIds: List<Long> = emptyList(),
    val entryStateOverrides: Map<Long, Pair<Boolean, Boolean>> = emptyMap(),
    val retentionSummary: RetentionStatusDto? = null,
    val aiSettingsSummary: AiSettingsPublicDto? = null,
    val rules: List<RuleDto> = emptyList(),
    val enabledRulesCount: Int? = null,
) {
    val groups: List<String>
        get() = feeds.filter { it.url != READ_LATER_FEED_URL }
            .map { it.groupName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

    val readLaterFeed: FeedDto?
        get() = feeds.firstOrNull { it.url == READ_LATER_FEED_URL }

    val navigableIds: List<Long>
        get() = entries.map { it.id }
}

class RssStore(
    private val prefsStore: RssPrefsStore,
    private val secretStore: SecretStore,
    private val api: RssClient,
    private val storage: LocalRssStorage,
    private val legacyCacheFile: File? = null,
    private val onScheduleBackgroundSync: ((intervalHours: Int, wifiOnly: Boolean) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(
        context: Context,
        secretStore: SecretStore,
        api: RssClient,
        storage: LocalRssStorage = SqliteLocalRssStorage(context.applicationContext),
        onScheduleBackgroundSync: ((intervalHours: Int, wifiOnly: Boolean) -> Unit)? = null,
    ) : this(
        prefsStore = AndroidSharedPrefsStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        ),
        secretStore = secretStore,
        api = api,
        storage = storage,
        legacyCacheFile = File(context.applicationContext.filesDir, LEGACY_CACHE_FILE_NAME),
        onScheduleBackgroundSync = onScheduleBackgroundSync,
    )

    private val secrets = secretStore.scoped(SECRET_SCOPE)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val reportedHosts = HashSet<String>()
    private val entryViewModes: LinkedHashMap<Long, Int> = loadIntMapPref(KEY_ENTRY_VIEW_MODES)
    private val feedViewModes: LinkedHashMap<Long, Int> = loadIntMapPref(KEY_FEED_VIEW_MODES)

    @Volatile
    private var initialLoadedKey: String? = null

    private fun loadIntMapPref(key: String): LinkedHashMap<Long, Int> {
        val out = LinkedHashMap<Long, Int>()
        val raw = prefsStore.getString(key, null).orEmpty()
        if (raw.isBlank()) return out
        val parsed = runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull() ?: return out
        parsed.forEach { (k, v) ->
            val id = k.toLongOrNull()
            if (id != null && v in 0..2) out[id] = v
        }
        return out
    }

    fun getEntryViewMode(entryId: Long): Int? = synchronized(entryViewModes) {
        entryViewModes[entryId]
    }

    fun setEntryViewMode(entryId: Long, mode: Int) {
        if (mode !in 0..2) return
        val snapshot = synchronized(entryViewModes) {
            entryViewModes.remove(entryId)
            entryViewModes[entryId] = mode
            while (entryViewModes.size > MAX_SAVED_VIEW_MODES) {
                val it = entryViewModes.entries.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            entryViewModes.entries.associate { (k, v) -> k.toString() to v }
        }
        prefsStore.edit {
            putString(KEY_ENTRY_VIEW_MODES, json.encodeToString(snapshot))
        }
    }

    fun getFeedViewMode(feedId: Long): Int? = synchronized(feedViewModes) {
        feedViewModes[feedId]
    }

    fun setFeedViewMode(feedId: Long, mode: Int?) {
        if (mode != null && mode !in 0..2) return
        val snapshot = synchronized(feedViewModes) {
            if (mode == null) {
                feedViewModes.remove(feedId)
            } else {
                feedViewModes[feedId] = mode
            }
            feedViewModes.entries.associate { (k, v) -> k.toString() to v }
        }
        prefsStore.edit {
            putString(KEY_FEED_VIEW_MODES, json.encodeToString(snapshot))
        }
    }

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<RssUiState> = _state.asStateFlow()

    init {
        val initState = _state.value
        if (initState.config.isReady) {
            hydrateCacheAsync(initState.prefs.defaultFilter)
        }
    }

    private fun hydrateCacheAsync(defaultFilter: EntryFilter) {
        ioScope.launch {
            val cachedFeeds = runCatching { storage.getFeeds() }.getOrDefault(emptyList())
            val cachedTimeline = runCatching {
                storage.queryTimeline(filter = defaultFilter, limit = 30, offset = 0)
            }.getOrNull()
            val stats = runCatching { storage.getCacheStats() }.getOrDefault(LocalCacheStats())
            _state.update { cur ->
                val fillFeeds = cur.feeds.isEmpty() && cachedFeeds.isNotEmpty()
                val fillEntries = cur.entries.isEmpty() && cachedTimeline != null && cachedTimeline.items.isNotEmpty()
                cur.copy(
                    feeds = if (fillFeeds) cachedFeeds else cur.feeds,
                    entries = if (fillEntries) cachedTimeline!!.items else cur.entries,
                    unreadTotal = if (fillEntries) cachedTimeline!!.unreadTotal else cur.unreadTotal,
                    pendingSyncCount = stats.pendingMutations,
                    localCacheStats = stats,
                )
            }
        }
    }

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
            defaultFilter = EntryFilter.fromWire(prefsStore.getString(KEY_DEFAULT_FILTER, "unread") ?: "unread"),
            volumeKeyScroll = prefsStore.getBoolean(KEY_VOLUME_SCROLL, false),
            useCustomTabsForLinks = prefsStore.getBoolean(KEY_CUSTOM_TABS_LINKS, true),
            originalPageInCustomTabs = prefsStore.getBoolean(KEY_CUSTOM_TABS_ORIG, false),
            rightSwipeAction = SwipeGestureAction.fromWire(prefsStore.getString(KEY_RIGHT_SWIPE, "toggle_read") ?: "toggle_read"),
            leftSwipeAction = SwipeGestureAction.fromWire(
                prefsStore.getString(KEY_LEFT_SWIPE, null),
                default = SwipeGestureAction.TOGGLE_STAR,
            ),
            markReadOnScroll = prefsStore.getBoolean(KEY_MARK_READ_ON_SCROLL, false),
            swipeArticleNav = prefsStore.getBoolean(KEY_SWIPE_ARTICLE_NAV, true),
            bgSyncIntervalHours = prefsStore.getInt(KEY_BG_SYNC_HOURS, 2).coerceIn(0, 6),
            offlineWifiOnly = prefsStore.getBoolean(KEY_OFFLINE_WIFI_ONLY, true),
            offlineMaxArticles = prefsStore.getInt(KEY_OFFLINE_MAX_ARTICLES, 200).coerceIn(100, 500),
        )

        return RssUiState(
            config = RssServerConfig(base = savedBase, apiToken = savedToken),
            configError = configError,
            prefs = prefs,
            filter = prefs.defaultFilter,
        )
    }

    private fun isOfflineError(err: Throwable?): Boolean =
        OfflineMutationReplayer.isOfflineError(err)

    private suspend fun refreshPendingSyncCount() {
        val count = withContext(ioDispatcher) {
            runCatching { storage.getPendingMutationCount() }.getOrDefault(0)
        }
        _state.update { cur ->
            if (cur.pendingSyncCount == count) cur else cur.copy(pendingSyncCount = count)
        }
    }

    private fun capOverrides(map: Map<Long, Pair<Boolean, Boolean>>): Map<Long, Pair<Boolean, Boolean>> {
        if (map.size <= MAX_OVERRIDES) return map
        val trimmed = LinkedHashMap<Long, Pair<Boolean, Boolean>>()
        val entries = map.entries.toList().takeLast(MAX_OVERRIDES)
        for ((k, v) in entries) trimmed[k] = v
        return trimmed
    }

    fun refreshCacheStats() {
        ioScope.launch {
            val stats = withContext(ioDispatcher) {
                runCatching { storage.getCacheStats() }.getOrDefault(LocalCacheStats())
            }
            _state.update {
                it.copy(
                    pendingSyncCount = stats.pendingMutations,
                    localCacheStats = stats,
                )
            }
        }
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
            initialLoadedKey = null
            _state.update { it.copy(config = next, configError = null, error = null) }
            next
        }
    }

    fun clearConfig(): Result<Unit> = runCatching {
        initialLoadedKey = null
        secrets.clear()
        runCatching { legacyCacheFile?.delete() }
        runCatching { storage.clearAll() }
        synchronized(entryViewModes) { entryViewModes.clear() }
        synchronized(feedViewModes) { feedViewModes.clear() }
        prefsStore.edit {
            remove(KEY_ENTRY_VIEW_MODES)
            remove(KEY_FEED_VIEW_MODES)
        }
        _state.update {
            it.copy(
                config = RssServerConfig(),
                configError = null,
                feeds = emptyList(),
                entries = emptyList(),
                unreadTotal = 0,
                nextCursor = null,
                hasMore = false,
                loadMoreError = null,
                selectedLabel = null,
                entryCache = emptyMap(),
                articleNavIds = emptyList(),
                entryStateOverrides = emptyMap(),
                retentionSummary = null,
                aiSettingsSummary = null,
                settingsSummaryError = null,
                rules = emptyList(),
                enabledRulesCount = null,
                isOffline = false,
                pendingSyncCount = 0,
                localCacheStats = LocalCacheStats(),
                error = null,
            )
        }
    }

    fun setArticleNavIds(ids: List<Long>) {
        _state.update { it.copy(articleNavIds = ids) }
    }

    fun updatePrefs(transform: (ReaderPrefs) -> ReaderPrefs) {
        val prev = _state.value.prefs
        val next = transform(prev)
        prefsStore.edit {
            putInt(KEY_FONT_SIZE, next.fontSizeSp)
            putFloat(KEY_LINE_HEIGHT, next.lineHeight)
            putBoolean(KEY_SHOW_THUMBNAILS, next.showThumbnails)
            putString(KEY_DEFAULT_FILTER, next.defaultFilter.wire)
            putBoolean(KEY_VOLUME_SCROLL, next.volumeKeyScroll)
            putBoolean(KEY_CUSTOM_TABS_LINKS, next.useCustomTabsForLinks)
            putBoolean(KEY_CUSTOM_TABS_ORIG, next.originalPageInCustomTabs)
            putString(KEY_RIGHT_SWIPE, next.rightSwipeAction.wire)
            putString(KEY_LEFT_SWIPE, next.leftSwipeAction.wire)
            putBoolean(KEY_MARK_READ_ON_SCROLL, next.markReadOnScroll)
            putBoolean(KEY_SWIPE_ARTICLE_NAV, next.swipeArticleNav)
            putInt(KEY_BG_SYNC_HOURS, next.bgSyncIntervalHours)
            putBoolean(KEY_OFFLINE_WIFI_ONLY, next.offlineWifiOnly)
            putInt(KEY_OFFLINE_MAX_ARTICLES, next.offlineMaxArticles)
        }
        _state.update { it.copy(prefs = next) }
        if (prev.bgSyncIntervalHours != next.bgSyncIntervalHours || prev.offlineWifiOnly != next.offlineWifiOnly) {
            onScheduleBackgroundSync?.invoke(next.bgSyncIntervalHours, next.offlineWifiOnly)
        }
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

    suspend fun flushPendingMutations(): Int = flushMutex.withLock {
        val cfg = _state.value.config
        if (!cfg.isReady) return 0
        val outcome = withContext(ioDispatcher) {
            OfflineMutationReplayer.replayPending(
                storage = storage,
                api = api,
                base = cfg.normalizedBase,
                token = cfg.apiToken,
                onSavedEntry = { entry -> putEntryInMemoryCache(entry) },
            )
        }
        refreshPendingSyncCount()
        if (outcome.hitOfflineError) {
            _state.update { it.copy(isOffline = true) }
        } else if (outcome.flushed > 0) {
            _state.update { it.copy(isOffline = false) }
        }
        return outcome.flushed
    }

    suspend fun prefetchUnreadContents(maxFetch: Int = 20): Int {
        val cfg = _state.value.config
        if (!cfg.isReady) return 0
        val ids = withContext(ioDispatcher) {
            runCatching { storage.getUncachedUnreadEntryIds(maxFetch) }.getOrDefault(emptyList())
        }
        if (ids.isEmpty()) return 0
        val sem = Semaphore(4)
        val details = coroutineScope {
            ids.map { id ->
                async {
                    sem.withPermit {
                        api.getEntry(cfg.normalizedBase, cfg.apiToken, id).getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }
        withContext(ioDispatcher) {
            for (detail in details) {
                runCatching { storage.upsertEntryDetail(detail) }
            }
            runCatching {
                storage.pruneContents(_state.value.prefs.offlineMaxArticles)
                storage.pruneEntries()
            }
        }
        refreshCacheStats()
        return details.size
    }

    suspend fun clearLocalCache() {
        withContext(ioDispatcher) {
            runCatching { storage.clearContentCache() }
        }
        _state.update { it.copy(entryCache = emptyMap()) }
        refreshCacheStats()
    }

    suspend fun ensureInitialLoaded() {
        val cfg = _state.value.config
        if (!cfg.isReady) return
        val key = "${cfg.normalizedBase}|${cfg.apiToken}"
        if (initialLoadedKey == key) return
        initialLoadedKey = key
        loadInitial(forceFeeds = true)
    }

    suspend fun loadInitial(forceFeeds: Boolean = true) {
        val cfg = _state.value.config
        if (!cfg.isReady) return
        initialLoadedKey = "${cfg.normalizedBase}|${cfg.apiToken}"
        flushPendingMutations()
        coroutineScope {
            val feedsDef = if (forceFeeds) {
                async {
                    api.getFeeds(cfg.normalizedBase, cfg.apiToken)
                        .onSuccess { feeds ->
                            withContext(ioDispatcher) { runCatching { storage.replaceFeeds(feeds) } }
                            _state.update { it.copy(feeds = feeds, isOffline = false) }
                        }
                        .onFailure { err ->
                            if (isOfflineError(err)) {
                                _state.update { it.copy(isOffline = true) }
                            }
                        }
                }
            } else {
                null
            }
            val tlDef = async {
                reloadTimeline(showSpinner = _state.value.entries.isEmpty())
            }
            feedsDef?.await()
            tlDef.await()
        }
    }

    suspend fun reloadFeeds(): Result<List<FeedDto>> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getFeeds(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { feeds ->
                withContext(ioDispatcher) { runCatching { storage.replaceFeeds(feeds) } }
                _state.update { it.copy(feeds = feeds, isOffline = false) }
            }
    }

    suspend fun reloadTimeline(showSpinner: Boolean = true): Result<TimelineResponseDto> {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        _state.update { it.copy(loading = showSpinner, error = null, loadMoreError = null) }
        val res = api.getTimeline(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            filter = st.filter,
            label = st.selectedLabel,
            query = st.searchQuery,
            cursor = null,
            limit = 30,
        )
        return res.onSuccess { body ->
            withContext(ioDispatcher) { runCatching { storage.upsertEntries(body.items) } }
            val freshIds = body.items.asSequence().map { it.id }.toHashSet()
            _state.update {
                it.copy(
                    entries = body.items,
                    unreadTotal = body.unreadTotal,
                    nextCursor = body.nextCursor,
                    hasMore = body.hasMore,
                    loading = false,
                    isOffline = false,
                    error = null,
                    entryStateOverrides = it.entryStateOverrides - freshIds,
                )
            }
        }.recoverCatching { err ->
            if (!isOfflineError(err)) throw err
            val cached = withContext(ioDispatcher) {
                storage.queryTimeline(
                    filter = st.filter,
                    label = st.selectedLabel,
                    query = st.searchQuery,
                    limit = 30,
                    offset = 0,
                )
            }
            _state.update {
                it.copy(
                    entries = cached.items,
                    unreadTotal = cached.unreadTotal,
                    nextCursor = cached.nextCursor,
                    hasMore = cached.hasMore,
                    loading = false,
                    isOffline = true,
                    error = if (cached.items.isEmpty()) (err.message ?: "当前离线，暂无本地缓存") else null,
                )
            }
            cached
        }.onFailure { err ->
            _state.update { it.copy(loading = false, error = err.message ?: "加载失败") }
        }
    }

    suspend fun loadMore() {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady || !st.hasMore || st.loadingMore || st.nextCursor.isNullOrBlank()) return
        _state.update { it.copy(loadingMore = true, loadMoreError = null) }

        if (st.isOffline) {
            val offset = st.nextCursor.toIntOrNull() ?: st.entries.size
            val cached = withContext(ioDispatcher) {
                runCatching {
                    storage.queryTimeline(
                        filter = st.filter,
                        label = st.selectedLabel,
                        query = st.searchQuery,
                        limit = 30,
                        offset = offset,
                    )
                }.getOrNull()
            }
            _state.update { cur ->
                if (cached == null) {
                    cur.copy(loadingMore = false, loadMoreError = "离线缓存读取失败")
                } else {
                    val seen = cur.entries.asSequence().map { it.id }.toHashSet()
                    cur.copy(
                        entries = cur.entries + cached.items.filter { seen.add(it.id) },
                        unreadTotal = cached.unreadTotal,
                        nextCursor = cached.nextCursor,
                        hasMore = cached.hasMore,
                        loadingMore = false,
                        loadMoreError = null,
                    )
                }
            }
            return
        }

        api.getTimeline(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            filter = st.filter,
            label = st.selectedLabel,
            query = st.searchQuery,
            cursor = st.nextCursor,
            limit = 30,
        ).onSuccess { res ->
            withContext(ioDispatcher) { runCatching { storage.upsertEntries(res.items) } }
            val freshIds = res.items.asSequence().map { it.id }.toHashSet()
            _state.update { cur ->
                val seen = cur.entries.asSequence().map { it.id }.toHashSet()
                val appended = res.items.filter { seen.add(it.id) }
                cur.copy(
                    entries = cur.entries + appended,
                    unreadTotal = res.unreadTotal,
                    nextCursor = res.nextCursor,
                    hasMore = res.hasMore,
                    loadingMore = false,
                    loadMoreError = null,
                    isOffline = false,
                    entryStateOverrides = cur.entryStateOverrides - freshIds,
                )
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    loadingMore = false,
                    isOffline = it.isOffline || isOfflineError(err),
                    loadMoreError = err.message ?: "加载更多失败",
                )
            }
        }
    }

    suspend fun fetchTimelinePage(
        filter: EntryFilter,
        feedId: Long? = null,
        group: String? = null,
        label: String? = null,
        query: String = "",
        cursor: String? = null,
        limit: Int = 30,
    ): Result<TimelineResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getTimeline(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            filter = filter,
            feedId = feedId,
            group = group,
            label = label,
            query = query,
            cursor = cursor,
            limit = limit,
        ).onSuccess { res ->
            withContext(ioDispatcher) { runCatching { storage.upsertEntries(res.items) } }
            _state.update { it.copy(isOffline = false) }
        }.recoverCatching { err ->
            if (!isOfflineError(err)) throw err
            _state.update { it.copy(isOffline = true) }
            val offset = cursor?.toIntOrNull() ?: 0
            withContext(ioDispatcher) {
                storage.queryTimeline(
                    filter = filter,
                    feedId = feedId,
                    group = group,
                    label = label,
                    query = query,
                    limit = limit,
                    offset = offset,
                )
            }
        }
    }

    suspend fun refreshScope(feedId: Long?, reloadGlobalTimeline: Boolean = true): Result<Int> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        _state.update { it.copy(refreshing = true) }
        return try {
            flushPendingMutations()
            val added = if (feedId != null) {
                api.refreshFeed(cfg.normalizedBase, cfg.apiToken, feedId).getOrThrow().added
            } else {
                api.refreshAllFeeds(cfg.normalizedBase, cfg.apiToken).getOrThrow().results.sumOf { it.added }
            }
            coroutineScope {
                val feedsDef = async { reloadFeeds() }
                val tlDef = if (reloadGlobalTimeline) async { reloadTimeline(showSpinner = false) } else null
                feedsDef.await()
                tlDef?.await()
            }
            Result.success(added)
        } catch (err: Throwable) {
            if (isOfflineError(err)) _state.update { it.copy(isOffline = true) }
            Result.failure(err)
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    suspend fun pullRefresh(): Result<Int> = refreshScope(feedId = null, reloadGlobalTimeline = true)

    suspend fun refreshSingleFeed(feedId: Long, reloadGlobalTimeline: Boolean = true): Result<RefreshFeedResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.refreshFeed(cfg.normalizedBase, cfg.apiToken, feedId)
            .onSuccess {
                coroutineScope {
                    val feedsDef = async { reloadFeeds() }
                    val tlDef = if (reloadGlobalTimeline) async { reloadTimeline(showSpinner = false) } else null
                    feedsDef.await()
                    tlDef?.await()
                }
            }
    }

    suspend fun createFeed(
        url: String,
        title: String? = null,
        groupName: String = "",
        useProxy: Boolean = false,
        fetchFulltext: Boolean = false,
    ): Result<CreateFeedResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.createFeed(cfg.normalizedBase, cfg.apiToken, url, title, groupName, useProxy, fetchFulltext)
            .onSuccess {
                coroutineScope {
                    val f = async { reloadFeeds() }
                    val t = async { reloadTimeline(showSpinner = false) }
                    f.await()
                    t.await()
                }
            }
    }

    suspend fun updateFeed(
        feedId: Long,
        title: String? = null,
        groupName: String? = null,
        enabled: Boolean? = null,
        useProxy: Boolean? = null,
        fetchFulltext: Boolean? = null,
    ): Result<FeedDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.updateFeed(cfg.normalizedBase, cfg.apiToken, feedId, title, groupName, enabled, useProxy, fetchFulltext)
            .onSuccess { reloadFeeds() }
    }

    suspend fun deleteFeed(feedId: Long): Result<Unit> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.deleteFeed(cfg.normalizedBase, cfg.apiToken, feedId)
            .onSuccess {
                coroutineScope {
                    val f = async { reloadFeeds() }
                    val t = async { reloadTimeline(showSpinner = false) }
                    f.await()
                    t.await()
                }
            }
    }

    suspend fun saveUrl(
        url: String,
        title: String? = null,
        useProxy: Boolean = false,
        star: Boolean = false,
    ): Result<SaveUrlOutcome> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return Result.failure(IllegalArgumentException("链接为空"))

        val res = api.saveUrl(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            url = cleanUrl,
            title = title,
            useProxy = useProxy,
            star = star,
        )
        return res.map { body ->
            runCatching { storage.upsertEntryDetail(body.entry) }
            putEntryInMemoryCache(body.entry)
            _state.update { it.copy(isOffline = false) }
            reloadFeeds()
            reloadTimeline(showSpinner = false)
            SaveUrlOutcome.Saved(entry = body.entry, created = body.created) as SaveUrlOutcome
        }.recoverCatching { err ->
            if (!isOfflineError(err)) throw err
            val payload = SaveUrlMutationPayload(
                url = cleanUrl,
                title = title?.trim()?.takeIf { it.isNotEmpty() },
                useProxy = useProxy,
                star = star,
            )
            withContext(ioDispatcher) {
                storage.enqueueMutation(
                    kind = PendingMutationKind.SAVE_URL,
                    entryId = null,
                    payloadJson = json.encodeToString(payload),
                )
            }
            _state.update { it.copy(isOffline = true) }
            refreshPendingSyncCount()
            SaveUrlOutcome.QueuedOffline(cleanUrl)
        }
    }

    suspend fun seedDefaultFeeds(): Result<SeedDefaultsResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.seedDefaultFeeds(cfg.normalizedBase, cfg.apiToken)
            .onSuccess {
                reloadFeeds()
                reloadTimeline(showSpinner = false)
            }
    }

    suspend fun importOpml(xml: String): Result<OpmlImportResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.importOpml(cfg.normalizedBase, cfg.apiToken, xml)
            .onSuccess { reloadFeeds() }
    }

    suspend fun exportOpml(): Result<String> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.exportOpml(cfg.normalizedBase, cfg.apiToken)
    }

    suspend fun loadRetention(): Result<RetentionStatusDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getRetention(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { status -> _state.update { it.copy(retentionSummary = status) } }
    }

    suspend fun saveRetentionDays(days: Int): Result<RetentionStatusDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.saveRetentionDays(cfg.normalizedBase, cfg.apiToken, days)
            .onSuccess { status -> _state.update { it.copy(retentionSummary = status) } }
    }

    suspend fun purgeExpired(days: Int? = null): Result<PurgeResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.purgeExpired(cfg.normalizedBase, cfg.apiToken, days)
            .onSuccess {
                reloadFeeds()
                reloadTimeline(showSpinner = false)
                loadRetention()
            }
    }

    suspend fun loadRules(): Result<List<RuleDto>> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getRules(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { list ->
                _state.update {
                    it.copy(
                        rules = list,
                        enabledRulesCount = list.count { r -> r.enabled },
                    )
                }
            }
    }

    private suspend fun reloadAfterRuleChange() {
        coroutineScope {
            val r = async { loadRules() }
            val f = async { reloadFeeds() }
            val t = async { reloadTimeline(showSpinner = false) }
            r.await()
            f.await()
            t.await()
        }
    }

    suspend fun createRule(input: RuleInputDto): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.createRule(cfg.normalizedBase, cfg.apiToken, input)
            .onSuccess { reloadAfterRuleChange() }
    }

    suspend fun updateRule(ruleId: Long, input: RuleInputDto): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.updateRule(cfg.normalizedBase, cfg.apiToken, ruleId, input)
            .onSuccess { reloadAfterRuleChange() }
    }

    suspend fun previewRule(input: RuleInputDto): Result<RulePreviewResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.previewRule(cfg.normalizedBase, cfg.apiToken, input)
    }

    suspend fun toggleRuleEnabled(ruleId: Long, enabled: Boolean): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.setRuleEnabled(cfg.normalizedBase, cfg.apiToken, ruleId, enabled, replayAfter = true)
            .onSuccess { reloadAfterRuleChange() }
    }

    suspend fun deleteRule(ruleId: Long): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.deleteRule(cfg.normalizedBase, cfg.apiToken, ruleId, replay = true)
            .onSuccess { reloadAfterRuleChange() }
    }

    suspend fun replayRules(): Result<RuleReplayResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.replayRules(cfg.normalizedBase, cfg.apiToken)
            .onSuccess {
                coroutineScope {
                    val f = async { reloadFeeds() }
                    val t = async { reloadTimeline(showSpinner = false) }
                    f.await()
                    t.await()
                }
            }
    }

    suspend fun loadAiSettings(): Result<AiSettingsPublicDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getAiSettings(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { s -> _state.update { it.copy(aiSettingsSummary = s) } }
    }

    suspend fun saveAiSettings(input: UpdateAiSettingsInput): Result<AiSettingsPublicDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.saveAiSettings(cfg.normalizedBase, cfg.apiToken, input)
            .onSuccess { s -> _state.update { it.copy(aiSettingsSummary = s) } }
    }

    suspend fun refreshSettingsSummaries(): Result<Unit> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        _state.update { it.copy(settingsSummaryError = null) }
        val firstErr = coroutineScope {
            val retDef = async { loadRetention() }
            val aiDef = async { loadAiSettings() }
            val rulesDef = async { loadRules() }
            listOf(
                retDef.await().exceptionOrNull(),
                aiDef.await().exceptionOrNull(),
                rulesDef.await().exceptionOrNull(),
            ).firstOrNull { it != null }
        }
        refreshCacheStats()
        return if (firstErr != null) {
            _state.update { it.copy(settingsSummaryError = firstErr.message ?: "读取服务器设置失败") }
            Result.failure(firstErr)
        } else {
            _state.update { it.copy(settingsSummaryError = null) }
            Result.success(Unit)
        }
    }

    suspend fun testAiChannel(channel: String): Result<AiTestResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.testAiChannel(cfg.normalizedBase, cfg.apiToken, channel)
    }

    suspend fun getEntryAiCache(entryId: Long, sourceMode: String): Result<AiEntryCacheResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getEntryAiCache(cfg.normalizedBase, cfg.apiToken, entryId, sourceMode)
            .onSuccess { payload ->
                if (payload.summary != null || payload.translation != null) {
                    withContext(ioDispatcher) {
                        runCatching { storage.upsertAiCache(entryId, sourceMode, payload) }
                    }
                }
            }
            .recoverCatching { err ->
                val local = withContext(ioDispatcher) {
                    runCatching { storage.getAiCache(entryId, sourceMode) }.getOrNull()
                }
                if (local != null) local else throw err
            }
    }

    suspend fun streamEntrySummary(
        entryId: Long,
        sourceMode: String,
        force: Boolean,
        onMeta: (SseMetaDto) -> Unit,
        onDelta: (String) -> Unit,
        onDone: (AiSummaryPayloadDto) -> Unit,
    ): Result<AiSummaryPayloadDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.streamEntrySummary(cfg.normalizedBase, cfg.apiToken, entryId, sourceMode, force, onMeta, onDelta, onDone)
            .onSuccess { done ->
                withContext(ioDispatcher) {
                    runCatching {
                        val existing = storage.getAiCache(entryId, sourceMode) ?: AiEntryCacheResponseDto()
                        storage.upsertAiCache(entryId, sourceMode, existing.copy(summary = done))
                    }
                }
            }
    }

    suspend fun streamEntryTranslate(
        entryId: Long,
        sourceMode: String,
        title: String,
        blocks: List<TranslatableBlockDto>,
        force: Boolean,
        onStart: (SseTranslateStartDto) -> Unit,
        onTitle: (SseTranslateTitleDto) -> Unit,
        onBlock: (SseTranslateBlockDto) -> Unit,
        onDone: (AiTranslationPayloadDto) -> Unit,
    ): Result<AiTranslationPayloadDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.streamEntryTranslate(
            cfg.normalizedBase,
            cfg.apiToken,
            entryId,
            sourceMode,
            title,
            blocks,
            force,
            onStart,
            onTitle,
            onBlock,
            onDone,
        ).onSuccess { done ->
            if (!done.skippedSameLang) {
                withContext(ioDispatcher) {
                    runCatching {
                        val existing = storage.getAiCache(entryId, sourceMode) ?: AiEntryCacheResponseDto()
                        storage.upsertAiCache(entryId, sourceMode, existing.copy(translation = done))
                    }
                }
            }
        }
    }

    suspend fun selectFilter(filter: EntryFilter) {
        if (_state.value.filter == filter) return
        _state.update { it.copy(filter = filter, nextCursor = null, hasMore = false, loadMoreError = null) }
        reloadTimeline(showSpinner = true)
    }

    suspend fun selectLabel(label: String?) {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.selectedLabel == clean) return
        _state.update { it.copy(selectedLabel = clean, nextCursor = null, hasMore = false, loadMoreError = null) }
        reloadTimeline(showSpinner = true)
    }

    suspend fun applySearchQuery(query: String) {
        val clean = query.trim()
        if (_state.value.searchQuery == clean) return
        _state.update { it.copy(searchQuery = clean, nextCursor = null, hasMore = false, loadMoreError = null) }
        reloadTimeline(showSpinner = false)
    }

    private fun putEntryInMemoryCache(detail: EntryDetailDto) {
        _state.update { cur ->
            val nextCache = LinkedHashMap<Long, EntryDetailDto>(cur.entryCache)
            nextCache[detail.id] = detail
            while (nextCache.size > MAX_ENTRY_CACHE) {
                val firstKey = nextCache.keys.firstOrNull() ?: break
                nextCache.remove(firstKey)
            }
            cur.copy(entryCache = nextCache)
        }
    }

    suspend fun loadEntry(entryId: Long, force: Boolean = false): Result<EntryDetailDto> {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        if (!force) {
            st.entryCache[entryId]?.let { return Result.success(it) }
            val localDetail = withContext(ioDispatcher) {
                runCatching { storage.getEntryDetail(entryId) }.getOrNull()
            }
            if (localDetail != null) {
                val ov = st.entryStateOverrides[entryId]
                val merged = if (ov != null) {
                    localDetail.copy(read = ov.first, starred = ov.second)
                } else {
                    localDetail
                }
                putEntryInMemoryCache(merged)
                return Result.success(merged)
            }
        }
        return api.getEntry(cfg.normalizedBase, cfg.apiToken, entryId)
            .onSuccess { detail ->
                putEntryInMemoryCache(detail)
                _state.update { cur ->
                    if (cur.entryStateOverrides.containsKey(entryId)) {
                        cur.copy(entryStateOverrides = cur.entryStateOverrides - entryId)
                    } else {
                        cur
                    }
                }
                withContext(ioDispatcher) {
                    runCatching {
                        storage.upsertEntryDetail(detail)
                        storage.pruneContents(_state.value.prefs.offlineMaxArticles)
                        storage.pruneEntries()
                    }
                }
            }
    }

    suspend fun extractEntry(entryId: Long): Result<ExtractResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.extractEntry(cfg.normalizedBase, cfg.apiToken, entryId)
            .onSuccess { res ->
                var updatedDetail: EntryDetailDto? = null
                _state.update { cur ->
                    val existing = cur.entryCache[entryId]
                    val nextCache = if (existing != null) {
                        val updated = existing.copy(
                            extractedHtml = res.extractedHtml ?: existing.extractedHtml,
                            plainText = res.plainText.ifBlank { existing.plainText },
                            extractionStatus = res.status,
                            extractionError = res.error,
                        )
                        updatedDetail = updated
                        cur.entryCache + (entryId to updated)
                    } else {
                        cur.entryCache
                    }
                    val nextEntries = cur.entries.map { item ->
                        if (item.id == entryId) item.copy(extractionStatus = res.status) else item
                    }
                    cur.copy(entryCache = nextCache, entries = nextEntries)
                }
                updatedDetail?.let { d ->
                    withContext(ioDispatcher) {
                        runCatching { storage.upsertEntryDetail(d) }
                    }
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
        val prevOverride = _state.value.entryStateOverrides[entryId]
        val prevFeeds = _state.value.feeds

        val wasRead = prevOverride?.first ?: prevItem?.read ?: prevDetail?.read ?: false
        val wasStarred = prevOverride?.second ?: prevItem?.starred ?: prevDetail?.starred ?: false
        val targetRead = read ?: wasRead
        val targetStarred = starred ?: wasStarred
        val unreadDelta = when {
            !wasRead && targetRead -> -1
            wasRead && !targetRead -> 1
            else -> 0
        }

        // Optimistic update (memory + local SQLite)
        _state.update { cur ->
            val nextEntries = cur.entries.map { item ->
                if (item.id == entryId) item.copy(read = targetRead, starred = targetStarred) else item
            }
            val nextCache = if (cur.entryCache.containsKey(entryId)) {
                val d = cur.entryCache.getValue(entryId)
                cur.entryCache + (entryId to d.copy(read = targetRead, starred = targetStarred))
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
                entryStateOverrides = capOverrides(cur.entryStateOverrides + (entryId to (targetRead to targetStarred))),
            )
        }
        withContext(ioDispatcher) {
            runCatching { storage.applyLocalEntryState(entryId, read = read, starred = starred) }
        }

        return api.updateEntryState(cfg.normalizedBase, cfg.apiToken, entryId, read = read, starred = starred)
            .onSuccess {
                _state.update { it.copy(isOffline = false) }
            }
            .recoverCatching { err ->
                if (isOfflineError(err)) {
                    val payload = SetStateMutationPayload(entryId = entryId, read = read, starred = starred)
                    withContext(ioDispatcher) {
                        storage.enqueueMutation(
                            kind = PendingMutationKind.SET_STATE,
                            entryId = entryId,
                            payloadJson = json.encodeToString(payload),
                        )
                    }
                    _state.update { it.copy(isOffline = true) }
                    refreshPendingSyncCount()
                    EntryStateResponseDto(
                        id = entryId,
                        read = targetRead,
                        starred = targetStarred,
                        updatedAt = System.currentTimeMillis(),
                    )
                } else {
                    // Roll back on permanent 4xx errors
                    withContext(ioDispatcher) {
                        runCatching { storage.applyLocalEntryState(entryId, read = wasRead, starred = wasStarred) }
                    }
                    _state.update { cur ->
                        val restoredCache = if (prevDetail != null) cur.entryCache + (entryId to prevDetail) else cur.entryCache
                        val restoredOverrides = if (prevOverride != null) {
                            cur.entryStateOverrides + (entryId to prevOverride)
                        } else {
                            cur.entryStateOverrides - entryId
                        }
                        cur.copy(
                            entries = prevEntries,
                            feeds = prevFeeds,
                            unreadTotal = prevUnread,
                            entryCache = restoredCache,
                            entryStateOverrides = restoredOverrides,
                        )
                    }
                    throw err
                }
            }
    }

    private data class OptimisticSnapshot(
        val entries: List<EntrySummaryDto>,
        val feeds: List<FeedDto>,
        val unreadTotal: Int,
        val entryCache: Map<Long, EntryDetailDto>,
        val entryStateOverrides: Map<Long, Pair<Boolean, Boolean>>,
    )

    private fun captureSnapshot(): OptimisticSnapshot {
        val st = _state.value
        return OptimisticSnapshot(
            entries = st.entries,
            feeds = st.feeds,
            unreadTotal = st.unreadTotal,
            entryCache = st.entryCache,
            entryStateOverrides = st.entryStateOverrides,
        )
    }

    private fun restoreSnapshot(snap: OptimisticSnapshot) {
        _state.update { cur ->
            cur.copy(
                entries = snap.entries,
                feeds = snap.feeds,
                unreadTotal = snap.unreadTotal,
                entryCache = snap.entryCache,
                entryStateOverrides = snap.entryStateOverrides,
            )
        }
    }

    suspend fun batchSetEntryState(
        ids: List<Long>,
        read: Boolean? = null,
        starred: Boolean? = null,
    ): Result<Int> {
        val cleanIds = ids.distinct()
        if (cleanIds.isEmpty() || (read == null && starred == null)) return Result.success(0)
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))

        val snapshot = captureSnapshot()
        val idSet = cleanIds.toHashSet()
        val feedDeltas = HashMap<Long, Int>()
        var unreadDelta = 0

        // Optimistically update memory only; persist to SQLite once confirmed or queued offline
        _state.update { cur ->
            val nextOverrides = LinkedHashMap(cur.entryStateOverrides)
            val nextEntries = cur.entries.map { item ->
                if (item.id !in idSet) {
                    item
                } else {
                    val prevOv = cur.entryStateOverrides[item.id]
                    val wasRead = prevOv?.first ?: item.read
                    val wasStarred = prevOv?.second ?: item.starred
                    val nextRead = read ?: wasRead
                    val nextStarred = starred ?: wasStarred
                    if (wasRead != nextRead) {
                        val d = if (nextRead) -1 else 1
                        unreadDelta += d
                        feedDeltas[item.feedId] = (feedDeltas[item.feedId] ?: 0) + d
                    }
                    nextOverrides[item.id] = nextRead to nextStarred
                    item.copy(read = nextRead, starred = nextStarred)
                }
            }
            val nextCache = cur.entryCache.mapValues { (id, d) ->
                if (id !in idSet) {
                    d
                } else {
                    val ov = nextOverrides[id]
                    val nextRead = ov?.first ?: (read ?: d.read)
                    val nextStarred = ov?.second ?: (starred ?: d.starred)
                    nextOverrides[id] = nextRead to nextStarred
                    d.copy(read = nextRead, starred = nextStarred)
                }
            }
            val nextFeeds = if (feedDeltas.isNotEmpty()) {
                cur.feeds.map { f ->
                    val d = feedDeltas[f.id] ?: 0
                    if (d != 0) f.copy(unreadCount = (f.unreadCount + d).coerceAtLeast(0)) else f
                }
            } else {
                cur.feeds
            }
            cur.copy(
                entries = nextEntries,
                entryCache = nextCache,
                feeds = nextFeeds,
                unreadTotal = (cur.unreadTotal + unreadDelta).coerceAtLeast(0),
                entryStateOverrides = capOverrides(nextOverrides),
            )
        }

        return api.batchEntryState(cfg.normalizedBase, cfg.apiToken, cleanIds, read = read, starred = starred)
            .map { it.updated }
            .onSuccess {
                withContext(ioDispatcher) {
                    runCatching { storage.applyLocalBatchState(cleanIds, read = read, starred = starred) }
                }
                _state.update { it.copy(isOffline = false) }
            }
            .recoverCatching { err ->
                if (isOfflineError(err)) {
                    val payload = BatchStateMutationPayload(ids = cleanIds, read = read, starred = starred)
                    withContext(ioDispatcher) {
                        runCatching { storage.applyLocalBatchState(cleanIds, read = read, starred = starred) }
                        storage.enqueueMutation(
                            kind = PendingMutationKind.BATCH_STATE,
                            entryId = null,
                            payloadJson = json.encodeToString(payload),
                        )
                    }
                    _state.update { it.copy(isOffline = true) }
                    refreshPendingSyncCount()
                    cleanIds.size
                } else {
                    restoreSnapshot(snapshot)
                    throw err
                }
            }
    }

    suspend fun markAllRead(feedId: Long? = null, group: String? = null): Result<Int> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))

        val snapshot = captureSnapshot()
        val cleanGroup = group?.trim()?.takeIf { it.isNotEmpty() }
        val affectedFeedIds = snapshot.feeds
            .filter { f ->
                when {
                    feedId != null -> f.id == feedId
                    cleanGroup != null -> f.groupName.trim().ifEmpty { "默认" } == cleanGroup
                    else -> true
                }
            }
            .map { it.id }
            .toHashSet()

        val updatedFeeds = snapshot.feeds.map { f ->
            if (f.id in affectedFeedIds) f.copy(unreadCount = 0) else f
        }
        // Optimistically update memory only; persist to SQLite once confirmed or queued offline
        _state.update { cur ->
            val nextOverrides = cur.entryStateOverrides.toMutableMap()
            val nextEntries = cur.entries.map { e ->
                if (e.feedId in affectedFeedIds) {
                    nextOverrides[e.id] = true to (nextOverrides[e.id]?.second ?: e.starred)
                    e.copy(read = true)
                } else {
                    e
                }
            }
            val nextCache = cur.entryCache.mapValues { (_, d) ->
                if (d.feedId in affectedFeedIds) {
                    nextOverrides[d.id] = true to (nextOverrides[d.id]?.second ?: d.starred)
                    d.copy(read = true)
                } else {
                    d
                }
            }
            cur.copy(
                feeds = updatedFeeds,
                entries = nextEntries,
                entryCache = nextCache,
                entryStateOverrides = capOverrides(nextOverrides),
                unreadTotal = updatedFeeds.sumOf { it.unreadCount },
            )
        }

        return api.markAllRead(cfg.normalizedBase, cfg.apiToken, feedId = feedId, group = cleanGroup)
            .map { it.updated }
            .onSuccess {
                withContext(ioDispatcher) {
                    runCatching {
                        storage.applyLocalMarkAllRead(feedId = feedId, group = cleanGroup)
                        storage.replaceFeeds(updatedFeeds)
                    }
                }
                coroutineScope {
                    val f = async { reloadFeeds() }
                    val t = async { reloadTimeline(showSpinner = false) }
                    f.await()
                    t.await()
                }
            }
            .recoverCatching { err ->
                if (!isOfflineError(err)) {
                    restoreSnapshot(snapshot)
                    throw err
                }
                val payload = MarkAllReadMutationPayload(feedId = feedId, group = cleanGroup)
                withContext(ioDispatcher) {
                    runCatching {
                        storage.applyLocalMarkAllRead(feedId = feedId, group = cleanGroup)
                        storage.replaceFeeds(updatedFeeds)
                    }
                    storage.enqueueMutation(
                        kind = PendingMutationKind.MARK_ALL_READ,
                        entryId = null,
                        payloadJson = json.encodeToString(payload),
                    )
                }
                _state.update { it.copy(isOffline = true) }
                refreshPendingSyncCount()
                reloadTimeline(showSpinner = false)
                0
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
        ioScope.launch {
            api.reportImgHost(cfg.normalizedBase, cfg.apiToken, clean)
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
        const val KEY_VOLUME_SCROLL = "volume_key_scroll"
        const val KEY_CUSTOM_TABS_LINKS = "custom_tabs_links"
        const val KEY_CUSTOM_TABS_ORIG = "custom_tabs_original_page"
        const val KEY_RIGHT_SWIPE = "right_swipe_action"
        const val KEY_LEFT_SWIPE = "left_swipe_action"
        const val KEY_MARK_READ_ON_SCROLL = "mark_read_on_scroll"
        const val KEY_SWIPE_ARTICLE_NAV = "swipe_article_nav"
        const val KEY_BG_SYNC_HOURS = "bg_sync_interval_hours"
        const val KEY_OFFLINE_WIFI_ONLY = "offline_wifi_only"
        const val KEY_OFFLINE_MAX_ARTICLES = "offline_max_articles"
        const val KEY_ENTRY_VIEW_MODES = "entry_view_modes_json"
        const val KEY_FEED_VIEW_MODES = "feed_view_modes_json"
        const val MAX_SAVED_VIEW_MODES = 200
        const val MAX_OVERRIDES = 200
        const val LEGACY_CACHE_FILE_NAME = "rss_cache_v1.json"
        const val MAX_ENTRY_CACHE = 24
    }
}
