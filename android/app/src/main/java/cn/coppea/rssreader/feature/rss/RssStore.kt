package cn.coppea.rssreader.feature.rss

import android.content.Context
import android.content.SharedPreferences
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.security.SecretStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

data class MarkAllReadOutcome(
    val updated: Int,
    val undoIds: List<Long>,
)

data class RssUiState(
    val config: RssServerConfig = RssServerConfig(),
    val configError: String? = null,
    // 冷启动时密钥解密在后台进行，期间 UI 不应闪现“尚未连接 RSS 服务”
    val initialConfigLoading: Boolean = false,
    val prefs: ReaderPrefs = ReaderPrefs(),
    val feeds: List<FeedDto> = emptyList(),
    val entries: List<EntrySummaryDto> = emptyList(),
    val unreadTotal: Int = 0,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val filter: EntryFilter = EntryFilter.UNREAD,
    val selectedLabel: String? = null,
    // 阅读页分组筛选：null = 「全部」；与 filter / selectedLabel 同时生效（服务端独立 AND）
    val selectedGroup: String? = null,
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
    val articleNavTitles: Map<Long, String> = emptyMap(),
    val entryStateOverrides: Map<Long, Pair<Boolean, Boolean>> = emptyMap(),
    val retentionSummary: RetentionStatusDto? = null,
    val aiSettingsSummary: AiSettingsPublicDto? = null,
    val rules: List<RuleDto> = emptyList(),
    val enabledRulesCount: Int? = null,
) {
    // 每次状态实例按需计算一次并缓存，避免重组或后台预取频繁 copy 时重复 map/distinct/sort 分配
    val groups: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        feeds
            .map { it.groupName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    val navigableIds: List<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        entries.map { it.id }
    }
}

class RssStore(
    private val prefsStore: RssPrefsStore,
    private val secretStore: SecretStore,
    private val api: RssClient,
    private val storage: LocalRssStorage,
    private val legacyCacheFile: File? = null,
    private val onScheduleBackgroundSync: ((intervalHours: Int, wifiOnly: Boolean) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // 生产环境（带 Context 的构造）把 Keystore 解密放到 IO 线程，避免冷启动主线程阻塞
    private val deferSecretLoad: Boolean = false,
    private val autoPrefetchAfterSync: Boolean = false,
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
        deferSecretLoad = true,
        autoPrefetchAfterSync = true,
    )

    private val secrets = secretStore.scoped(SECRET_SCOPE)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushMutex = Mutex()
    private val syncMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val reportedHosts = HashSet<String>()
    private val prefetchInFlightLock = Any()
    private val prefetchInFlightIds = HashSet<Long>()

    @Volatile
    private var autoPrefetchJob: Job? = null

    @Volatile
    private var delayedSyncJob: Job? = null

    @Volatile
    private var initialLoadedKey: String? = null

    // 配置写入代数：异步读取密钥期间用户若保存/清空了配置，旧结果直接作废
    @Volatile
    private var configWriteEpoch: Int = 0

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<RssUiState> = _state.asStateFlow()

    init {
        // 阅读器已收敛为单一正文视图，清掉旧版“记住此订阅源默认视图”遗留的本地偏好。
        if (prefsStore.getString(LEGACY_KEY_FEED_VIEW_MODES, null) != null) {
            runCatching { prefsStore.edit { remove(LEGACY_KEY_FEED_VIEW_MODES) } }
        }
        val initState = _state.value
        if (deferSecretLoad) {
            // 本地缓存不依赖服务器配置，先展示缓存，密钥解密在 IO 线程完成后再补齐 config
            hydrateCacheAsync(initState.prefs.defaultFilter)
            ioScope.launch { loadDeferredSecrets() }
        } else if (initState.config.isReady) {
            hydrateCacheAsync(initState.prefs.defaultFilter)
        }
    }

    private fun loadDeferredSecrets() {
        val epoch = configWriteEpoch
        var configError: String? = null
        val savedBase = runCatching { secrets.get(KEY_BASE).orEmpty() }
            .onFailure { configError = it.message }
            .getOrDefault("")
        val savedToken = runCatching { secrets.get(KEY_TOKEN).orEmpty() }
            .onFailure { if (configError == null) configError = it.message }
            .getOrDefault("")
        val loadedConfig = RssServerConfig(base = savedBase, apiToken = savedToken)
        _state.update { cur ->
            when {
                configWriteEpoch == epoch && cur.config == RssServerConfig() -> cur.copy(
                    config = loadedConfig,
                    configError = configError,
                    initialConfigLoading = false,
                )
                cur.initialConfigLoading -> cur.copy(initialConfigLoading = false)
                else -> cur
            }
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
        val prefs = ReaderPrefs(
            showThumbnails = prefsStore.getBoolean(KEY_SHOW_THUMBNAILS, true),
            defaultFilter = EntryFilter.fromWire(prefsStore.getString(KEY_DEFAULT_FILTER, "unread") ?: "unread"),
            volumeKeySwitch = prefsStore.getBoolean(KEY_VOLUME_KEY_SWITCH, false),
            articleFontSizeSp = prefsStore.getInt(KEY_ARTICLE_FONT_SIZE_SP, ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP)
                .coerceIn(ReaderPrefs.MIN_ARTICLE_FONT_SIZE_SP, ReaderPrefs.MAX_ARTICLE_FONT_SIZE_SP),
            articleLineHeight = prefsStore.getFloat(KEY_ARTICLE_LINE_HEIGHT, ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT)
                .coerceIn(1.4f, 2.2f),
            bgSyncIntervalHours = prefsStore.getInt(KEY_BG_SYNC_HOURS, 2).coerceIn(0, 6),
            offlineWifiOnly = prefsStore.getBoolean(KEY_OFFLINE_WIFI_ONLY, true),
            offlineMaxArticles = prefsStore.getInt(KEY_OFFLINE_MAX_ARTICLES, OFFLINE_MAX_ARTICLES_DEFAULT)
                .coerceIn(OFFLINE_MAX_ARTICLES_MIN, OFFLINE_MAX_ARTICLES_MAX),
            updateProxyCustomUrl = prefsStore.getString(KEY_UPDATE_PROXY_CUSTOM_URL, "") ?: "",
        )
        if (deferSecretLoad) {
            return RssUiState(
                prefs = prefs,
                filter = prefs.defaultFilter,
                initialConfigLoading = true,
            )
        }

        var configError: String? = null
        val savedBase = runCatching { secrets.get(KEY_BASE).orEmpty() }
            .onFailure { configError = it.message }
            .getOrDefault("")
        val savedToken = runCatching { secrets.get(KEY_TOKEN).orEmpty() }
            .onFailure { if (configError == null) configError = it.message }
            .getOrDefault("")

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
            configWriteEpoch += 1
            _state.update { it.copy(config = next, configError = null, initialConfigLoading = false, error = null) }
            next
        }
    }

    fun clearConfig(): Result<Unit> = runCatching {
        initialLoadedKey = null
        secrets.clear()
        configWriteEpoch += 1
        runCatching { legacyCacheFile?.delete() }
        runCatching { storage.clearAll() }
        _state.update {
            it.copy(
                config = RssServerConfig(),
                configError = null,
                initialConfigLoading = false,
                feeds = emptyList(),
                entries = emptyList(),
                unreadTotal = 0,
                nextCursor = null,
                hasMore = false,
                loadMoreError = null,
                selectedLabel = null,
                entryCache = emptyMap(),
                articleNavIds = emptyList(),
                articleNavTitles = emptyMap(),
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

    fun setArticleNavIds(ids: List<Long>, titles: Map<Long, String> = emptyMap()) {
        _state.update { it.copy(articleNavIds = ids, articleNavTitles = titles) }
    }

    fun updatePrefs(transform: (ReaderPrefs) -> ReaderPrefs) {
        val prev = _state.value.prefs
        val next = transform(prev)
        prefsStore.edit {
            putBoolean(KEY_SHOW_THUMBNAILS, next.showThumbnails)
            putString(KEY_DEFAULT_FILTER, next.defaultFilter.wire)
            putBoolean(KEY_VOLUME_KEY_SWITCH, next.volumeKeySwitch)
            putInt(KEY_ARTICLE_FONT_SIZE_SP, next.articleFontSizeSp)
            putFloat(KEY_ARTICLE_LINE_HEIGHT, next.articleLineHeight)
            putInt(KEY_BG_SYNC_HOURS, next.bgSyncIntervalHours)
            putBoolean(KEY_OFFLINE_WIFI_ONLY, next.offlineWifiOnly)
            putInt(KEY_OFFLINE_MAX_ARTICLES, next.offlineMaxArticles)
            putString(KEY_UPDATE_PROXY_CUSTOM_URL, next.updateProxyCustomUrl)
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
            runCatching { storage.getUncachedUnreadEntryIds(maxFetch.coerceIn(1, 60)) }
                .getOrDefault(emptyList())
        }
        if (ids.isEmpty()) return 0
        val fetched = mutableListOf<EntryDetailDto>()
        for (chunk in ids.chunked(30)) {
            val res = api.getEntriesContents(cfg.normalizedBase, cfg.apiToken, chunk)
            res.onSuccess { batch ->
                fetched.addAll(batch.items)
            }
        }
        if (fetched.isEmpty()) return 0
        withContext(ioDispatcher) {
            runCatching {
                storage.upsertEntryDetails(fetched)
                storage.pruneContents(_state.value.prefs.offlineMaxArticles)
                storage.pruneEntries()
            }
        }
        refreshCacheStats()
        return fetched.size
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

    suspend fun syncIncremental(
        showSpinner: Boolean = false,
        forceFull: Boolean = false,
    ): Result<SyncResponseDto> = syncMutex.withLock {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return@withLock Result.failure(IllegalStateException("尚未配置服务器"))
        if (showSpinner) {
            _state.update { it.copy(loading = true, error = null, loadMoreError = null) }
        }

        flushPendingMutations()

        var cursor = if (forceFull) {
            SyncCursor(0L, 0L)
        } else {
            withContext(ioDispatcher) {
                runCatching { storage.getSyncCursor(cfg.normalizedBase) }.getOrDefault(SyncCursor())
            }
        }

        var lastPage: SyncResponseDto? = null
        var syncedFeeds: List<FeedDto>? = null
        var lastError: Throwable? = null
        for (pageIdx in 0 until 20) {
            val res = api.sync(
                base = cfg.normalizedBase,
                token = cfg.apiToken,
                sinceTs = cursor.sinceTs,
                sinceId = cursor.sinceId,
                limit = 300,
                includeFeeds = pageIdx == 0,
            )
            val body = res.getOrNull()
            if (body == null) {
                lastError = res.exceptionOrNull()
                break
            }
            lastPage = body
            if (pageIdx == 0 || body.feeds.isNotEmpty()) {
                syncedFeeds = body.feeds
            }
            withContext(ioDispatcher) {
                runCatching {
                    if (pageIdx == 0 || body.feeds.isNotEmpty()) {
                        storage.replaceFeeds(body.feeds)
                    }
                    if (body.entries.isNotEmpty()) {
                        storage.upsertEntries(body.entries)
                    }
                    val nextCursor = SyncCursor(body.nextSinceTs, body.nextSinceId)
                    storage.setSyncCursor(cfg.normalizedBase, nextCursor)
                }
            }
            val advanced = body.nextSinceTs > cursor.sinceTs ||
                (body.nextSinceTs == cursor.sinceTs && body.nextSinceId > cursor.sinceId)
            cursor = SyncCursor(body.nextSinceTs, body.nextSinceId)
            if (!body.hasMore || body.entries.isEmpty() || !advanced) {
                break
            }
        }

        if (lastPage == null) {
            val err = lastError ?: IllegalStateException("同步失败")
            if (isOfflineError(err)) {
                val offlineState = _state.value
                val cached = withContext(ioDispatcher) {
                    storage.queryTimeline(
                        filter = offlineState.filter,
                        group = offlineState.selectedGroup,
                        label = offlineState.selectedLabel,
                        limit = 30,
                        offset = 0,
                    )
                }
                _state.update {
                    it.copy(
                        entries = cached.items,
                        unreadTotal = cached.unreadTotal,
                        nextCursor = cached.nextCursor?.let { off -> "local:$off" },
                        hasMore = cached.hasMore,
                        loading = false,
                        isOffline = true,
                        error = if (cached.items.isEmpty()) (err.message ?: "当前离线，暂无本地缓存") else null,
                    )
                }
            } else {
                _state.update { it.copy(loading = false, error = err.message ?: "同步失败") }
            }
            return@withLock Result.failure(err)
        }

        val current = _state.value
        val effectiveFeeds = syncedFeeds ?: current.feeds
        // 分组被删空 / 改名后，原先选中的分组已不存在：退回「全部」，避免时间线永远空着
        val nextGroup = current.selectedGroup?.takeIf { it in groupFeedNames(effectiveFeeds) }
        _state.update {
            it.copy(
                feeds = effectiveFeeds,
                selectedGroup = nextGroup,
                unreadTotal = lastPage.unreadTotal,
                isOffline = false,
                error = null,
                entryStateOverrides = emptyMap(),
            )
        }
        val localPage = withContext(ioDispatcher) {
            storage.queryTimeline(
                filter = current.filter,
                group = nextGroup,
                label = current.selectedLabel,
                limit = 30,
                offset = 0,
            )
        }
        _state.update {
            it.copy(
                entries = localPage.items,
                unreadTotal = lastPage.unreadTotal,
                nextCursor = localPage.nextCursor?.let { off -> "local:$off" },
                hasMore = localPage.hasMore,
                loading = false,
                loadMoreError = null,
            )
        }
        refreshCacheStats()
        triggerBackgroundUnreadPrefetch(maxFetch = 15)
        Result.success(lastPage)
    }

    suspend fun loadInitial(forceFeeds: Boolean = true) {
        val cfg = _state.value.config
        if (!cfg.isReady) return
        initialLoadedKey = "${cfg.normalizedBase}|${cfg.apiToken}"
        val shouldSpin = _state.value.entries.isEmpty()
        if (forceFeeds) {
            syncIncremental(showSpinner = shouldSpin)
        } else {
            flushPendingMutations()
            reloadTimeline(showSpinner = shouldSpin)
        }
    }

    suspend fun reloadFeeds(): Result<List<FeedDto>> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.getFeeds(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { feeds ->
                withContext(ioDispatcher) { runCatching { storage.replaceFeeds(feeds) } }
                val prevGroup = _state.value.selectedGroup
                val nextGroup = prevGroup?.takeIf { it in groupFeedNames(feeds) }
                _state.update { it.copy(feeds = feeds, selectedGroup = nextGroup, isOffline = false) }
                // 选中的分组被改名 / 删空：时间线还停在旧分组，立刻退回「全部」重拉
                if (prevGroup != null && nextGroup == null) {
                    reloadTimeline(showSpinner = false)
                }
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
            group = st.selectedGroup,
            label = st.selectedLabel,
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
                    group = st.selectedGroup,
                    label = st.selectedLabel,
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

        if (st.isOffline || st.nextCursor.startsWith("local:")) {
            val offset = st.nextCursor.removePrefix("local:").toIntOrNull() ?: st.entries.size
            val cached = withContext(ioDispatcher) {
                runCatching {
                    storage.queryTimeline(
                        filter = st.filter,
                        group = st.selectedGroup,
                        label = st.selectedLabel,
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
                    val cursorPrefix = if (cur.nextCursor?.startsWith("local:") == true) "local:" else ""
                    cur.copy(
                        entries = cur.entries + cached.items.filter { seen.add(it.id) },
                        unreadTotal = cached.unreadTotal,
                        nextCursor = cached.nextCursor?.let { "$cursorPrefix$it" },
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
            group = st.selectedGroup,
            label = st.selectedLabel,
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
            if (reloadGlobalTimeline) {
                syncIncremental(showSpinner = false)
            } else {
                reloadFeeds()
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

    private fun sortFeeds(feeds: List<FeedDto>): List<FeedDto> =
        feeds.sortedWith(
            compareBy<FeedDto> { it.groupName.trim().ifEmpty { "默认" } }
                .thenBy { it.title }
                .thenBy { it.id },
        )

    private fun sortRules(rules: List<RuleDto>): List<RuleDto> =
        rules.sortedWith(compareBy<RuleDto> { it.priority }.thenBy { it.id })

    private fun scheduleDelayedSync(delayMs: Long) {
        delayedSyncJob?.cancel()
        delayedSyncJob = ioScope.launch {
            delay(delayMs)
            runCatching { syncIncremental(showSpinner = false) }
        }
    }

    private fun scheduleBackgroundSyncAfterRuleChange() {
        scheduleDelayedSync(250L)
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
        return api.createFeed(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            url = url,
            title = title,
            groupName = groupName,
            useProxy = useProxy,
            fetchFulltext = fetchFulltext,
            asyncFetch = true,
        ).onSuccess { res ->
            withContext(ioDispatcher) { runCatching { storage.upsertFeed(res.feed) } }
            _state.update { cur ->
                val nextFeeds = sortFeeds(cur.feeds.filterNot { it.id == res.feed.id } + res.feed)
                cur.copy(feeds = nextFeeds, isOffline = false)
            }
            if (res.refresh?.status == "queued") {
                scheduleDelayedSync(3000L)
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
        val prevState = _state.value
        val prevFeeds = prevState.feeds
        val prevSelectedGroup = prevState.selectedGroup

        _state.update { cur ->
            val nextFeeds = sortFeeds(
                cur.feeds.map { f ->
                    if (f.id != feedId) {
                        f
                    } else {
                        f.copy(
                            title = title?.trim()?.ifEmpty { f.title } ?: f.title,
                            groupName = groupName?.trim()?.ifEmpty { "默认" } ?: f.groupName,
                            enabled = enabled ?: f.enabled,
                            useProxy = useProxy ?: f.useProxy,
                            fetchFulltextOnIngest = fetchFulltext ?: f.fetchFulltextOnIngest,
                        )
                    }
                },
            )
            cur.copy(feeds = nextFeeds)
        }

        return api.updateFeed(cfg.normalizedBase, cfg.apiToken, feedId, title, groupName, enabled, useProxy, fetchFulltext)
            .onSuccess { updated ->
                withContext(ioDispatcher) { runCatching { storage.upsertFeed(updated) } }
                var groupCleared = false
                _state.update { cur ->
                    val nextFeeds = sortFeeds(cur.feeds.filterNot { it.id == updated.id } + updated)
                    val nextGroup = cur.selectedGroup?.takeIf { it in groupFeedNames(nextFeeds) }
                    if (cur.selectedGroup != null && nextGroup == null) {
                        groupCleared = true
                    }
                    cur.copy(feeds = nextFeeds, selectedGroup = nextGroup, isOffline = false)
                }
                if (groupCleared) {
                    applyLocalTimelineSwitch()
                }
            }
            .onFailure {
                _state.update { cur ->
                    cur.copy(feeds = prevFeeds, selectedGroup = prevSelectedGroup)
                }
            }
    }

    suspend fun deleteFeed(feedId: Long): Result<Unit> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.deleteFeed(cfg.normalizedBase, cfg.apiToken, feedId)
            .onSuccess {
                withContext(ioDispatcher) { runCatching { storage.resetSyncCursor(cfg.normalizedBase) } }
                syncIncremental(showSpinner = false, forceFull = true)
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
                withContext(ioDispatcher) { runCatching { storage.resetSyncCursor(cfg.normalizedBase) } }
                syncIncremental(showSpinner = false, forceFull = true)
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

    suspend fun createRule(input: RuleInputDto): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val asyncInput = input.copy(asyncReplay = input.replayAfter)
        return api.createRule(cfg.normalizedBase, cfg.apiToken, asyncInput)
            .onSuccess { res ->
                res.rule?.let { created ->
                    _state.update { cur ->
                        val nextRules = sortRules(cur.rules.filterNot { it.id == created.id } + created)
                        cur.copy(
                            rules = nextRules,
                            enabledRulesCount = nextRules.count { it.enabled },
                        )
                    }
                }
                if (input.replayAfter) {
                    scheduleBackgroundSyncAfterRuleChange()
                }
            }
    }

    suspend fun updateRule(ruleId: Long, input: RuleInputDto): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val asyncInput = input.copy(asyncReplay = input.replayAfter)
        return api.updateRule(cfg.normalizedBase, cfg.apiToken, ruleId, asyncInput)
            .onSuccess { res ->
                res.rule?.let { updated ->
                    _state.update { cur ->
                        val nextRules = sortRules(cur.rules.filterNot { it.id == updated.id } + updated)
                        cur.copy(
                            rules = nextRules,
                            enabledRulesCount = nextRules.count { it.enabled },
                        )
                    }
                }
                if (input.replayAfter) {
                    scheduleBackgroundSyncAfterRuleChange()
                }
            }
    }

    suspend fun previewRule(input: RuleInputDto): Result<RulePreviewResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.previewRule(cfg.normalizedBase, cfg.apiToken, input)
    }

    suspend fun toggleRuleEnabled(ruleId: Long, enabled: Boolean): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val prevRules = _state.value.rules
        val prevEnabledCount = _state.value.enabledRulesCount
        _state.update { cur ->
            val nextRules = cur.rules.map { r -> if (r.id == ruleId) r.copy(enabled = enabled) else r }
            cur.copy(
                rules = nextRules,
                enabledRulesCount = nextRules.count { it.enabled },
            )
        }
        return api.setRuleEnabled(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            ruleId = ruleId,
            enabled = enabled,
            replayAfter = true,
            asyncReplay = true,
        )
            .onSuccess { res ->
                res.rule?.let { updated ->
                    _state.update { cur ->
                        val nextRules = sortRules(cur.rules.filterNot { it.id == updated.id } + updated)
                        cur.copy(
                            rules = nextRules,
                            enabledRulesCount = nextRules.count { it.enabled },
                        )
                    }
                }
                scheduleBackgroundSyncAfterRuleChange()
            }
            .onFailure {
                _state.update { cur ->
                    cur.copy(rules = prevRules, enabledRulesCount = prevEnabledCount)
                }
            }
    }

    suspend fun deleteRule(ruleId: Long): Result<RuleMutateResponseDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val prevRules = _state.value.rules
        val prevEnabledCount = _state.value.enabledRulesCount
        _state.update { cur ->
            val nextRules = cur.rules.filterNot { it.id == ruleId }
            cur.copy(
                rules = nextRules,
                enabledRulesCount = nextRules.count { it.enabled },
            )
        }
        return api.deleteRule(cfg.normalizedBase, cfg.apiToken, ruleId, replay = true, asyncReplay = true)
            .onSuccess { scheduleBackgroundSyncAfterRuleChange() }
            .onFailure {
                _state.update { cur ->
                    cur.copy(rules = prevRules, enabledRulesCount = prevEnabledCount)
                }
            }
    }

    suspend fun replayRules(): Result<RuleReplayResultDto> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        return api.replayRules(cfg.normalizedBase, cfg.apiToken)
            .onSuccess { syncIncremental(showSpinner = false) }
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

    suspend fun getLocalEntryAiCache(entryId: Long, sourceMode: String): AiEntryCacheResponseDto? =
        withContext(ioDispatcher) {
            runCatching { storage.getAiCache(entryId, sourceMode) }.getOrNull()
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

    suspend fun isLocallySynced(): Boolean {
        val cfg = _state.value.config
        if (!cfg.isReady) return false
        return withContext(ioDispatcher) {
            runCatching { storage.getSyncCursor(cfg.normalizedBase).sinceTs > 0L }.getOrDefault(false)
        }
    }

    suspend fun queryLocalTimelinePage(
        filter: EntryFilter,
        feedId: Long? = null,
        group: String? = null,
        label: String? = null,
        query: String = "",
        limit: Int = 30,
        offset: Int = 0,
    ): TimelineResponseDto = withContext(ioDispatcher) {
        runCatching {
            storage.queryTimeline(
                filter = filter,
                feedId = feedId,
                group = group,
                label = label,
                query = query,
                limit = limit,
                offset = offset,
            )
        }.getOrDefault(TimelineResponseDto())
    }

    private suspend fun applyLocalTimelineSwitch() {
        val st = _state.value
        val synced = isLocallySynced()
        val cached = queryLocalTimelinePage(
            filter = st.filter,
            group = st.selectedGroup,
            label = st.selectedLabel,
            limit = 30,
            offset = 0,
        )
        if (synced) {
            _state.update { cur ->
                cur.copy(
                    entries = cached.items,
                    nextCursor = cached.nextCursor?.let { off -> "local:$off" },
                    hasMore = cached.hasMore,
                    loading = false,
                    error = null,
                    loadMoreError = null,
                )
            }
            return
        }
        if (cached.items.isNotEmpty()) {
            _state.update { cur ->
                cur.copy(
                    entries = cached.items,
                    nextCursor = cached.nextCursor?.let { off -> "local:$off" },
                    hasMore = cached.hasMore,
                    loading = false,
                    error = null,
                    loadMoreError = null,
                )
            }
        }
        reloadTimeline(showSpinner = cached.items.isEmpty())
    }

    suspend fun selectFilter(filter: EntryFilter) {
        if (_state.value.filter == filter) return
        _state.update { it.copy(filter = filter, nextCursor = null, hasMore = false, loadMoreError = null) }
        applyLocalTimelineSwitch()
    }

    suspend fun selectLabel(label: String?) {
        val clean = label?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.selectedLabel == clean) return
        _state.update { it.copy(selectedLabel = clean, nextCursor = null, hasMore = false, loadMoreError = null) }
        applyLocalTimelineSwitch()
    }

    /**
     * 阅读页分组胶囊切换：[group] 为 null 表示「全部」。
     * 已同步时直接走本地 SQLite 秒切，未同步时先展示已有缓存再拉取第一页。
     */
    suspend fun selectGroup(group: String?) {
        val clean = group?.trim()?.takeIf { it.isNotEmpty() }
        if (_state.value.selectedGroup == clean) return
        _state.update { it.copy(selectedGroup = clean, nextCursor = null, hasMore = false, loadMoreError = null) }
        applyLocalTimelineSwitch()
    }

    private fun triggerBackgroundUnreadPrefetch(maxFetch: Int = 15) {
        if (!autoPrefetchAfterSync) return
        if (autoPrefetchJob?.isActive == true) return
        autoPrefetchJob = ioScope.launch {
            runCatching { prefetchUnreadContents(maxFetch = maxFetch) }
            val topIds = _state.value.entries
                .asSequence()
                .filter { it.ruleState != "hidden" }
                .take(6)
                .map { it.id }
                .toList()
            if (topIds.isNotEmpty()) {
                runCatching { prefetchEntries(topIds) }
            }
        }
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

    /**
     * Best-effort adjacent/viewport article prefetch with in-flight deduplication:
     * warms memory cache from SQLite first, then batch-fetches any remaining uncached IDs from the server.
     */
    suspend fun prefetchEntries(entryIds: List<Long>) {
        val st = _state.value
        val cfg = st.config
        if (!cfg.isReady) return
        val claimed = synchronized(prefetchInFlightLock) {
            entryIds.distinct()
                .filter { !st.entryCache.containsKey(it) && prefetchInFlightIds.add(it) }
        }
        if (claimed.isEmpty()) return

        try {
            val missing = mutableListOf<Long>()
            val localHits = withContext(ioDispatcher) {
                val hits = mutableListOf<EntryDetailDto>()
                for (id in claimed) {
                    val local = runCatching { storage.getEntryDetail(id) }.getOrNull()
                    if (local != null) {
                        hits.add(local)
                    } else {
                        missing.add(id)
                    }
                }
                hits
            }
            for (detail in localHits) {
                val ov = _state.value.entryStateOverrides[detail.id]
                val merged = if (ov != null) detail.copy(read = ov.first, starred = ov.second) else detail
                putEntryInMemoryCache(merged)
            }
            if (missing.isEmpty()) return

            for (chunk in missing.chunked(30)) {
                val res = api.getEntriesContents(cfg.normalizedBase, cfg.apiToken, chunk)
                val fetched = res.getOrNull()?.items.orEmpty()
                if (fetched.isEmpty()) continue
                withContext(ioDispatcher) {
                    runCatching { storage.upsertEntryDetails(fetched) }
                }
                for (detail in fetched) {
                    val ov = _state.value.entryStateOverrides[detail.id]
                    val merged = if (ov != null) detail.copy(read = ov.first, starred = ov.second) else detail
                    putEntryInMemoryCache(merged)
                }
            }
        } finally {
            synchronized(prefetchInFlightLock) {
                prefetchInFlightIds.removeAll(claimed.toSet())
            }
        }
    }

    /**
     * Touch-Down warm helper: resolves cached article detail immediately from memory
     * or SQLite so WebView prerendering can race the 80-150ms tap window.
     */
    fun warmEntryForTouchDown(entryId: Long, onReady: (EntryDetailDto) -> Unit) {
        val st = _state.value
        st.entryCache[entryId]?.let { cached ->
            onReady(cached)
            return
        }
        ioScope.launch {
            val local = runCatching { storage.getEntryDetail(entryId) }.getOrNull() ?: return@launch
            val ov = _state.value.entryStateOverrides[entryId]
            val merged = if (ov != null) local.copy(read = ov.first, starred = ov.second) else local
            putEntryInMemoryCache(merged)
            onReady(merged)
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

        val snapshot = captureSnapshot()
        val prevDetail = snapshot.entryCache[entryId]
        val prevItem = snapshot.entries.firstOrNull { it.id == entryId }
        val prevOverride = snapshot.entryStateOverrides[entryId]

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
            val nextCache = cur.entryCache[entryId]?.let { d ->
                cur.entryCache + (entryId to d.copy(read = targetRead, starred = targetStarred))
            } ?: cur.entryCache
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
                    restoreSnapshot(snapshot)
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

    suspend fun markAllRead(feedId: Long? = null, group: String? = null): Result<Int> =
        markAllReadWithIds(feedId = feedId, group = group).map { it.updated }

    suspend fun markAllReadWithIds(feedId: Long? = null, group: String? = null): Result<MarkAllReadOutcome> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))

        val snapshot = captureSnapshot()
        val cleanGroup = group?.trim()?.takeIf { it.isNotEmpty() }
        val localUndoIds = withContext(ioDispatcher) {
            runCatching {
                storage.getUnreadEntryIds(feedId = feedId, group = cleanGroup, limit = 2000)
            }.getOrDefault(emptyList())
        }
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
            .map { resp ->
                withContext(ioDispatcher) {
                    runCatching {
                        storage.applyLocalMarkAllRead(feedId = feedId, group = cleanGroup)
                        storage.replaceFeeds(updatedFeeds)
                    }
                }
                _state.update { it.copy(isOffline = false) }
                if (isLocallySynced()) {
                    val cur = _state.value
                    val localPage = queryLocalTimelinePage(
                        filter = cur.filter,
                        group = cur.selectedGroup,
                        label = cur.selectedLabel,
                        limit = 30,
                        offset = 0,
                    )
                    _state.update {
                        it.copy(
                            entries = localPage.items,
                            nextCursor = localPage.nextCursor?.let { off -> "local:$off" },
                            hasMore = localPage.hasMore,
                            loading = false,
                            loadMoreError = null,
                        )
                    }
                }
                MarkAllReadOutcome(
                    updated = resp.updated,
                    undoIds = resp.ids.ifEmpty { localUndoIds },
                )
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
                MarkAllReadOutcome(updated = localUndoIds.size, undoIds = localUndoIds)
            }
    }

    /**
     * 预取某个订阅源 / 分组下当前未读文章 id（最多翻 [maxPages] 页），
     * 给「全部标为已读」后的撤销用：撤销时用 batchSetEntryState 把这些文章恢复未读。
     * 失败或超限时返回已拿到的部分，调用方据此决定是否提供撤销。
     */
    suspend fun fetchUnreadEntryIds(
        feedId: Long? = null,
        group: String? = null,
        maxPages: Int = 20,
    ): List<Long> {
        val cleanGroup = group?.trim()?.takeIf { it.isNotEmpty() }
        val ids = ArrayList<Long>()
        var cursor: String? = null
        var page = 0
        while (page < maxPages) {
            val res = fetchTimelinePage(
                filter = EntryFilter.UNREAD,
                feedId = feedId,
                group = cleanGroup,
                cursor = cursor,
                limit = 100,
            ).getOrNull() ?: break
            res.items.forEach { ids.add(it.id) }
            val next = res.nextCursor
            if (!res.hasMore || next.isNullOrBlank() || next == cursor) break
            cursor = next
            page += 1
        }
        return ids
    }

    /**
     * 重命名分组：通过原子接口 POST /api/groups/rename 单事务更新订阅源与分组规则，
     * 立即乐观更新内存并在失败时回滚，彻底消除原先的 N+1 PATCH 风暴。
     */
    suspend fun renameGroup(oldName: String, newName: String): Result<GroupRenameResult> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val from = oldName.trim()
        val to = newName.trim()
        if (from.isEmpty()) return Result.failure(IllegalArgumentException("分组名称不能为空"))
        if (to.isEmpty()) return Result.failure(IllegalArgumentException("新分组名称不能为空"))
        if (from == DEFAULT_FEED_GROUP) return Result.failure(IllegalArgumentException("默认分组不能重命名"))
        if (to == DEFAULT_FEED_GROUP) return Result.failure(IllegalArgumentException("「默认」是保留分组名，请换一个名称"))
        if (from == to) return Result.success(GroupRenameResult(0, 0, 0))

        val prevState = _state.value
        val targets = prevState.feeds.filter { feedGroupKey(it) == from }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("分组不存在"))

        val prevFeeds = prevState.feeds
        val prevRules = prevState.rules
        val prevSelectedGroup = prevState.selectedGroup

        _state.update { cur ->
            val nextFeeds = sortFeeds(
                cur.feeds.map { f -> if (feedGroupKey(f) == from) f.copy(groupName = to) else f },
            )
            val nextRules = cur.rules.map { r ->
                if (r.scope == "group" && r.groupName?.trim() == from) r.copy(groupName = to) else r
            }
            val nextSelected = if (cur.selectedGroup == from) to else cur.selectedGroup
            cur.copy(feeds = nextFeeds, rules = nextRules, selectedGroup = nextSelected)
        }

        return api.renameGroup(cfg.normalizedBase, cfg.apiToken, from = from, to = to, updateRules = true)
            .map { res ->
                val authoritativeFeeds = if (res.feeds.isNotEmpty()) res.feeds else _state.value.feeds
                withContext(ioDispatcher) { runCatching { storage.replaceFeeds(authoritativeFeeds) } }
                _state.update { cur ->
                    val nextSelected = if (cur.selectedGroup == from) to else cur.selectedGroup
                    cur.copy(feeds = authoritativeFeeds, selectedGroup = nextSelected, isOffline = false)
                }
                GroupRenameResult(
                    feedsUpdated = res.feedsUpdated,
                    rulesUpdated = res.rulesUpdated,
                    rulesFailed = 0,
                )
            }
            .onFailure {
                _state.update { cur ->
                    cur.copy(feeds = prevFeeds, rules = prevRules, selectedGroup = prevSelectedGroup)
                }
            }
    }

    /** 解散分组：通过原子接口把该分组下的订阅源移到「默认」分组，不修改分组规则。 */
    suspend fun dissolveGroup(groupName: String): Result<Int> {
        val cfg = _state.value.config
        if (!cfg.isReady) return Result.failure(IllegalStateException("尚未配置服务器"))
        val from = groupName.trim()
        if (from.isEmpty()) return Result.failure(IllegalArgumentException("分组名称不能为空"))
        if (from == DEFAULT_FEED_GROUP) return Result.failure(IllegalArgumentException("默认分组不能解散"))
        val prevState = _state.value
        val targets = prevState.feeds.filter { feedGroupKey(it) == from }
        if (targets.isEmpty()) return Result.success(0)

        val prevFeeds = prevState.feeds
        val prevSelectedGroup = prevState.selectedGroup

        _state.update { cur ->
            val nextFeeds = sortFeeds(
                cur.feeds.map { f ->
                    if (feedGroupKey(f) == from) f.copy(groupName = DEFAULT_FEED_GROUP) else f
                },
            )
            val nextSelected = if (cur.selectedGroup == from) null else cur.selectedGroup
            cur.copy(feeds = nextFeeds, selectedGroup = nextSelected)
        }

        return api.renameGroup(
            base = cfg.normalizedBase,
            token = cfg.apiToken,
            from = from,
            to = DEFAULT_FEED_GROUP,
            updateRules = false,
        )
            .map { res ->
                val authoritativeFeeds = if (res.feeds.isNotEmpty()) res.feeds else _state.value.feeds
                withContext(ioDispatcher) { runCatching { storage.replaceFeeds(authoritativeFeeds) } }
                _state.update { cur ->
                    val nextSelected = if (cur.selectedGroup == from) null else cur.selectedGroup
                    cur.copy(feeds = authoritativeFeeds, selectedGroup = nextSelected, isOffline = false)
                }
                res.feedsUpdated
            }
            .onFailure {
                _state.update { cur ->
                    cur.copy(feeds = prevFeeds, selectedGroup = prevSelectedGroup)
                }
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

    internal companion object {
        const val SECRET_SCOPE = "rss_server"
        const val KEY_BASE = "base_url"
        const val KEY_TOKEN = "app_token"
        const val PREFS_NAME = "rss_reader_prefs_v1"
        const val KEY_SHOW_THUMBNAILS = "show_thumbnails"
        const val KEY_DEFAULT_FILTER = "default_filter"
        // 沿用旧 key，之前开过“音量键翻页”的用户升级后开关保持开启，只是行为变为切篇。
        const val KEY_VOLUME_KEY_SWITCH = "volume_key_scroll"
        const val KEY_ARTICLE_FONT_SIZE_SP = "article_font_size_sp"
        const val KEY_ARTICLE_LINE_HEIGHT = "article_line_height"
        const val KEY_BG_SYNC_HOURS = "bg_sync_interval_hours"
        const val KEY_OFFLINE_WIFI_ONLY = "offline_wifi_only"
        const val KEY_OFFLINE_MAX_ARTICLES = "offline_max_articles"
        const val OFFLINE_MAX_ARTICLES_DEFAULT = 200
        const val OFFLINE_MAX_ARTICLES_MIN = 100
        const val OFFLINE_MAX_ARTICLES_MAX = 500
        const val KEY_UPDATE_PROXY_CUSTOM_URL = "update_proxy_custom_url"
        const val LEGACY_KEY_FEED_VIEW_MODES = "feed_view_modes_json"
        const val MAX_OVERRIDES = 200
        const val LEGACY_CACHE_FILE_NAME = "rss_cache_v1.json"
        const val MAX_ENTRY_CACHE = 64
    }
}
