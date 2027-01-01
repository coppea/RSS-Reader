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
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixSearchField
import coil.ImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiPageMenuHost
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiLoadMoreState
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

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
    backTitle: (String) -> String,
    onOpenArticle: (Long) -> Unit,
) {
    val state by store.state.collectAsState()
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
    val actionSheet = rememberSaveableMochiSheetState()

    suspend fun loadPage(reset: Boolean) {
        val q = searchQuery
        if (q.isBlank()) return
        if (reset) {
            entries = emptyList()
            nextCursor = null
            hasMore = false
            loading = true
            errorText = null
            loadMoreError = null
        } else {
            if (!hasMore || loadingMore || nextCursor.isNullOrBlank()) return
            loadingMore = true
            loadMoreError = null
        }
        val res = store.fetchTimelinePage(
            filter = EntryFilter.ALL,
            query = q,
            cursor = if (reset) null else nextCursor,
            limit = 30,
        )
        // 输入已变（防抖后发了新查询）：丢弃旧关键词的结果，避免慢响应覆盖新结果
        if (q != searchQuery) return
        res.onSuccess { page ->
            entries = if (reset) {
                page.items
            } else {
                val seen = entries.asSequence().map { it.id }.toHashSet()
                entries + page.items.filter { seen.add(it.id) }
            }
            nextCursor = page.nextCursor
            hasMore = page.hasMore
            errorText = null
            loadMoreError = null
        }.onFailure { err ->
            if (reset) {
                errorText = err.message ?: "搜索失败"
            } else {
                loadMoreError = err.message ?: "加载更多失败"
            }
        }
        if (reset) loading = false else loadingMore = false
    }

    LaunchedEffect(searchInput) {
        delay(350L)
        searchQuery = searchInput.trim()
    }

    LaunchedEffect(searchQuery, state.config.isReady) {
        if (!state.config.isReady) return@LaunchedEffect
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

    val displayedEntries = remember(entries, state.entryStateOverrides) {
        entries.map { it.withStateOverride(state.entryStateOverrides) }
    }

    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = loading,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        hasMore = hasMore && errorText.isNullOrBlank() && displayedEntries.isNotEmpty(),
    )

    MochiLoadMoreEffect(
        listState = listState,
        state = if (state.config.isReady) loadMoreState else MochiLoadMoreState.End,
        onLoadMore = { scope.launch { loadPage(reset = false) } },
    )

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = "搜索文章",
            listState = listState,
            navigationIcon = { MochiBackButton(history = backTitle) },
            searchBar = {
                MiuixSearchField(
                    query = searchInput,
                    onQueryChange = { searchInput = it },
                    placeholder = "搜索标题或正文",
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
                    item(key = "loading") {
                        TimelineLoadingItem(orange)
                    }
                }

                displayedEntries.isEmpty() -> {
                    item(key = "empty") {
                        TimelineEmptyState(
                            message = "没有找到相关文章，换个关键词试试。",
                            slate = slate,
                        )
                    }
                }

                else -> {
                    timelineEntriesSection(
                        sectionKey = "search-entries",
                        entries = displayedEntries,
                        serverBase = state.config.normalizedBase,
                        showThumbnails = state.prefs.showThumbnails,
                        showHiddenReason = false,
                        imageLoader = imageLoader,
                        orange = orange,
                        blue = blue,
                        amber = amber,
                        slate = slate,
                        purple = purple,
                        expandedCollapsedIds = expandedCollapsedIds,
                        onExpandCollapsed = { entry ->
                            expandedCollapsedIds = expandedCollapsedIds + entry.id
                        },
                        onOpenEntry = { entry ->
                            val navIds = displayedEntries
                                .filter { it.ruleState != "hidden" }
                                .map { it.id }
                            store.setArticleNavIds(navIds)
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
                        footer = if (state.isOffline) {
                            "离线：仅搜索本地缓存的标题与摘要。"
                        } else {
                            "点文章进入正文；长按可批量标为已读。"
                        },
                    )
                }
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
