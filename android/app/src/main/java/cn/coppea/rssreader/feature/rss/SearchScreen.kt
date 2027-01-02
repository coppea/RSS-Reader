package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.LoadMoreEffect
import cn.coppea.rssreader.core.ui.LoadMoreState
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixLazyScaffold
import cn.coppea.rssreader.core.ui.MiuixSearchField
import cn.coppea.rssreader.core.ui.rememberAppSheetState
import coil.ImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class SearchScreenSlice(
    val isReady: Boolean = false,
    val normalizedBase: String = "",
    val showThumbnails: Boolean = true,
    val isOffline: Boolean = false,
    val entryStateOverrides: Map<Long, Pair<Boolean, Boolean>> = emptyMap(),
)

private fun buildSearchSlice(st: RssUiState): SearchScreenSlice = SearchScreenSlice(
    isReady = st.config.isReady,
    normalizedBase = st.config.normalizedBase,
    showThumbnails = st.prefs.showThumbnails,
    isOffline = st.isOffline,
    entryStateOverrides = st.entryStateOverrides,
)

/**
 * 独立「搜索文章」页：从「订阅」页入口进入，跨全部订阅搜索标题与正文（含已读文章）。
 * 与 ScopedTimelineScreen 同一套做法：本页自己持有结果列表与游标，走 [RssStore.fetchTimelinePage]，
 * 不碰阅读页的全局时间线状态；离线时由 fetchTimelinePage 自动回退本地缓存（仅标题/摘要）。
 */
@Composable
fun SearchScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: AppToastState,
    onOpenArticle: (Long) -> Unit,
) {
    val initialSlice = remember(store) { buildSearchSlice(store.state.value) }
    val sliceFlow = remember(store) {
        store.state.map(::buildSearchSlice).distinctUntilChanged()
    }
    val slice by sliceFlow.collectAsState(initial = initialSlice)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    var searchInput by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<EntrySummaryDto>>(emptyList()) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var expandedCollapsedIds by remember { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val actionSheet = rememberAppSheetState()

    suspend fun loadPage(reset: Boolean) {
        val q = searchQuery
        if (q.isBlank()) return
        if (reset) {
            errorText = null
            loadMoreError = null
            // 1. Instant local FTS4/cache search (~2ms) before hitting network
            val local = store.queryLocalTimelinePage(
                filter = EntryFilter.ALL,
                query = q,
                limit = 30,
                offset = 0,
            )
            if (q != searchQuery) return
            if (local.items.isNotEmpty()) {
                entries = local.items
                nextCursor = local.nextCursor?.let { "local:$it" }
                hasMore = local.hasMore
                loading = false
            } else {
                entries = emptyList()
                nextCursor = null
                hasMore = false
                loading = true
            }
            // Brief settle window so rapid typing cancels unnecessary server requests
            delay(120L)
            if (q != searchQuery) return
            val res = store.fetchTimelinePage(
                filter = EntryFilter.ALL,
                query = q,
                cursor = null,
                limit = 30,
            )
            if (q != searchQuery) return
            res.onSuccess { page ->
                entries = page.items
                nextCursor = page.nextCursor
                hasMore = page.hasMore
                errorText = null
                loadMoreError = null
            }.onFailure { err ->
                if (local.items.isEmpty()) {
                    errorText = err.message ?: "搜索失败"
                }
            }
            loading = false
            return
        }

        val curCursor = nextCursor
        if (!hasMore || loadingMore || curCursor.isNullOrBlank()) return
        loadingMore = true
        loadMoreError = null
        if (curCursor.startsWith("local:")) {
            val offset = curCursor.removePrefix("local:").toIntOrNull() ?: entries.size
            val localMore = store.queryLocalTimelinePage(
                filter = EntryFilter.ALL,
                query = q,
                limit = 30,
                offset = offset,
            )
            if (q != searchQuery) return
            val seen = entries.asSequence().map { it.id }.toHashSet()
            entries = entries + localMore.items.filter { seen.add(it.id) }
            nextCursor = localMore.nextCursor?.let { "local:$it" }
            hasMore = localMore.hasMore
            loadingMore = false
            return
        }
        val res = store.fetchTimelinePage(
            filter = EntryFilter.ALL,
            query = q,
            cursor = curCursor,
            limit = 30,
        )
        // 输入已变（防抖后发了新查询）：丢弃旧关键词的结果，避免慢响应覆盖新结果
        if (q != searchQuery) return
        res.onSuccess { page ->
            val seen = entries.asSequence().map { it.id }.toHashSet()
            entries = entries + page.items.filter { seen.add(it.id) }
            nextCursor = page.nextCursor
            hasMore = page.hasMore
            errorText = null
            loadMoreError = null
        }.onFailure { err ->
            loadMoreError = err.message ?: "加载更多失败"
        }
        loadingMore = false
    }

    LaunchedEffect(searchInput) {
        delay(80L)
        searchQuery = searchInput.trim()
    }

    LaunchedEffect(searchQuery, slice.isReady) {
        if (!slice.isReady) return@LaunchedEffect
        if (searchQuery.isBlank()) {
            entries = emptyList()
            nextCursor = null
            hasMore = false
            loading = false
            loadingMore = false
            errorText = null
            loadMoreError = null
            return@LaunchedEffect
        }
        loadPage(reset = true)
    }

    val displayedEntries = remember(entries, slice.entryStateOverrides) {
        entries.map { it.withStateOverride(slice.entryStateOverrides) }
    }

    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = loading,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        hasMore = hasMore && errorText.isNullOrBlank() && displayedEntries.isNotEmpty(),
    )

    LoadMoreEffect(
        listState = listState,
        state = if (slice.isReady) loadMoreState else LoadMoreState.End,
        onLoadMore = { scope.launch { loadPage(reset = false) } },
    )

    MiuixLazyScaffold(
        title = "搜索文章",
        listState = listState,
        contentSpacing = 10.dp,
        navigationIcon = { MiuixBackButton() },
        searchBar = {
            MiuixSearchField(
                query = searchInput,
                onQueryChange = { searchInput = it },
                placeholder = "搜索标题或正文",
                autoFocus = true,
            )
        },
    ) {
        val errorBanner = errorText
        if (!errorBanner.isNullOrBlank()) {
            timelineErrorBanner(
                error = errorBanner,
                onRetry = { scope.launch { loadPage(reset = true) } },
            )
        }

        when {
            searchQuery.isBlank() -> {
                item(key = "search-hint") {
                    TimelineEmptyState(
                        message = "输入标题或正文关键词，搜索全部文章（含已读）。",
                        slate = slate,
                    )
                }
            }

            loading && displayedEntries.isEmpty() -> {
                item(key = "loading", contentType = "skeleton") {
                    TimelineLoadingSkeleton(showThumbnails = slice.showThumbnails)
                }
            }

            displayedEntries.isEmpty() && errorText.isNullOrBlank() -> {
                item(key = "empty") {
                    TimelineEmptyState(
                        message = "没有找到相关文章，换个关键词试试。",
                        slate = slate,
                    )
                }
            }

            displayedEntries.isEmpty() -> Unit

            else -> {
                timelineEntriesSection(
                    sectionKey = "search-entries",
                    entries = displayedEntries,
                    serverBase = slice.normalizedBase,
                    showThumbnails = slice.showThumbnails,
                    showHiddenReason = false,
                    imageLoader = imageLoader,
                    blue = blue,
                    amber = amber,
                    slate = slate,
                    expandedCollapsedIds = expandedCollapsedIds,
                    onExpandCollapsed = { entry ->
                        expandedCollapsedIds = expandedCollapsedIds + entry.id
                    },
                    onOpenEntry = { entry ->
                        val navEntries = displayedEntries.filter { it.ruleState != "hidden" }
                        store.setArticleNavIds(
                            ids = navEntries.map { it.id },
                            titles = navEntries.associate { it.id to it.title },
                        )
                        onOpenArticle(entry.id)
                    },
                    onLabelClick = { lbl -> searchInput = lbl },
                    onHostFallback = { host -> store.reportImgHost(host) },
                    onLongPress = { entry ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        actionEntry = entry
                        actionSheet.show()
                    },
                    scope = scope,
                    store = store,
                    toast = toast,
                    loadMoreState = loadMoreState,
                    onLoadMore = { scope.launch { loadPage(reset = false) } },
                    footer = if (slice.isOffline) {
                        "离线：仅搜索本地缓存的标题与摘要。"
                    } else {
                        "点文章进入正文；长按可批量标为已读。"
                    },
                )
            }
        }
    }

    val targetEntry = actionEntry

    EntryQuickActionSheet(
        state = actionSheet,
        entry = targetEntry,
        onMarkAboveRead = { e ->
            markRangeReadWithUndo(scope, store, toast, displayedEntries, e.id, above = true)
        },
        onMarkBelowRead = { e ->
            markRangeReadWithUndo(scope, store, toast, displayedEntries, e.id, above = false)
        },
    )
}
