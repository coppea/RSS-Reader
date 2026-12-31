package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.MochiLoadMore
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiLoadMoreState
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

private val PRIMARY_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL)
private val PRIMARY_FILTER_LABELS = persistentListOf("未读", "全部")

@Composable
fun TimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    onOpenArticle: (Long) -> Unit,
    onOpenServerSettings: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var searchInput by rememberSaveable { mutableStateOf(state.searchQuery) }
    var expandedCollapsedIds by remember(state.filter) { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val actionSheet = rememberSaveableMochiSheetState()

    LaunchedEffect(state.config.normalizedBase, state.config.apiToken) {
        if (state.config.isReady) {
            store.ensureInitialLoaded()
        }
    }

    LaunchedEffect(state.filter) {
        if (state.filter == EntryFilter.HIDDEN) {
            store.selectFilter(EntryFilter.UNREAD)
        }
    }

    LaunchedEffect(searchInput, state.config.isReady) {
        if (!state.config.isReady) return@LaunchedEffect
        delay(350L)
        store.applySearchQuery(searchInput)
    }

    val performRefresh: suspend () -> Unit = {
        val res = store.pullRefresh()
        if (res.isFailure) {
            toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
        }
    }

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = state.loading,
        loadingMore = state.loadingMore,
        loadMoreError = state.loadMoreError,
        hasMore = state.hasMore && state.error.isNullOrBlank() && state.entries.isNotEmpty(),
    )

    MochiLoadMoreEffect(
        listState = listState,
        state = if (state.config.isReady) loadMoreState else MochiLoadMoreState.End,
        onLoadMore = { scope.launch { store.loadMore() } },
    )

    MochiLazyCompactTitleScaffold(
        title = "阅读",
        listState = listState,
        actions = {
            if (state.config.isReady) {
                val selectedFilterIdx = PRIMARY_FILTERS.indexOf(state.filter).coerceAtLeast(0)
                MochiSegmentedControl(
                    selectedIndex = selectedFilterIdx,
                    onSelect = { idx ->
                        val target = PRIMARY_FILTERS.getOrElse(idx) { EntryFilter.UNREAD }
                        scope.launch { store.selectFilter(target) }
                    },
                    items = PRIMARY_FILTER_LABELS,
                    behavior = MochiSegmentedDefaults.behavior(height = 32.dp, segmentPadding = 12.dp),
                )
            }
        },
        searchBar = if (state.config.isReady) {
            {
                MochiSearchBar(
                    query = searchInput,
                    onQueryChange = { searchInput = it },
                    placeholder = "搜索标题或正文",
                )
            }
        } else {
            null
        },
        onRefresh = if (state.config.isReady) {
            { performRefresh() }
        } else {
            null
        },
    ) {
            if (!state.config.isReady) {
                item(key = "unconfigured") {
                    MochiEmptyState(
                        title = state.configError ?: "尚未连接 RSS 服务",
                        message = "配置服务器地址（如 https://rss.example.com）与 APP_TOKEN 后即可开始阅读。",
                        icon = { MochiLucideIcon("rss", size = 34.dp, tint = orange) },
                        action = {
                            MochiButton(onClick = onOpenServerSettings) {
                                Text("前往配置服务器")
                            }
                        },
                        modifier = Modifier.padding(top = 56.dp),
                    )
                }
                return@MochiLazyCompactTitleScaffold
            }

            if (state.isOffline || state.pendingSyncCount > 0) {
                mochiListSection(key = "offline-banner") {
                    row(key = "offline-banner-row") {
                        MochiListRow(
                            title = if (state.isOffline) "当前离线，展示本地缓存" else "有 ${state.pendingSyncCount} 条操作待同步",
                            subtitle = if (state.isOffline && state.pendingSyncCount > 0) {
                                "${state.pendingSyncCount} 条离线操作将在联网后自动回传"
                            } else {
                                "点此立即重试同步"
                            },
                            trailing = {
                                MochiListStatusChip(
                                    text = if (state.isOffline) "离线" else "待同步",
                                    containerColor = softTint(amber),
                                    contentColor = amber,
                                )
                            },
                            onClick = {
                                scope.launch {
                                    val flushed = store.flushPendingMutations()
                                    store.reloadFeeds()
                                    store.reloadTimeline(showSpinner = false)
                                    toast.show(if (flushed > 0) "已同步 $flushed 条操作" else "已重试连接")
                                }
                            },
                        )
                    }
                }
            }

            if (!state.selectedLabel.isNullOrBlank()) {
                mochiListSection(key = "label-filter") {
                    row(key = "label-filter-row") {
                        MochiListRow(
                            title = "标签筛选：${state.selectedLabel}",
                            value = "清除",
                            onClick = { scope.launch { store.selectLabel(null) } },
                        )
                    }
                }
            }

            if (!state.error.isNullOrBlank()) {
                mochiListSection(key = "error-banner") {
                    row(key = "error-banner-row") {
                        MochiListRow(
                            title = "加载失败",
                            subtitle = state.error,
                            trailing = {
                                MochiListTrailingValue("重试")
                            },
                            onClick = {
                                scope.launch { store.reloadTimeline(showSpinner = false) }
                            },
                        )
                    }
                }
            }

            when {
                state.loading && state.entries.isEmpty() -> {
                    item(key = "loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 64.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            MochiActivityIndicator(size = 24.dp, color = orange)
                        }
                    }
                }

                state.entries.isEmpty() -> {
                    item(key = "empty") {
                        val emptyMsg = when {
                            state.searchQuery.isNotBlank() -> "换个关键词试试，或切换到「全部」。"
                            state.filter == EntryFilter.UNREAD -> "未读已读完，可切换到「全部」看看。"
                            else -> "下拉刷新，或前往「订阅」页添加订阅源。"
                        }
                        MochiEmptyState(
                            title = "暂无文章",
                            message = emptyMsg,
                            icon = { MochiLucideIcon("inbox", size = 34.dp, tint = slate) },
                            modifier = Modifier.padding(top = 36.dp),
                        )
                    }
                }

                else -> {
                    mochiListSection(
                        key = "entries",
                        footer = "右滑星标，左滑标为已读/未读，长按批量标为已读。",
                    ) {
                        rows(state.entries, key = { it.id }) { entry ->
                            val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
                            MochiSwipeRow(
                                actions = listOf(
                                    buildTimelineReadAction(
                                        entry = entry,
                                        blue = blue,
                                        slate = slate,
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                    ),
                                ),
                                leadingActions = listOf(
                                    buildTimelineStarAction(
                                        entry = entry,
                                        amber = amber,
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                    ),
                                ),
                                fullSwipeFraction = TimelineSwipeFullFraction,
                                actionWidth = TimelineSwipeActionWidth,
                            ) {
                                Box(
                                    modifier = Modifier.onLongPressOverlay(entry.id) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        actionEntry = entry
                                        actionSheet.show()
                                    },
                                ) {
                                    if (isCollapsed) {
                                        CollapsedEntryRow(
                                            entry = entry,
                                            slate = slate,
                                            onExpand = { expandedCollapsedIds = expandedCollapsedIds + entry.id },
                                        )
                                    } else {
                                        TimelineEntryRow(
                                            entry = entry,
                                            serverBase = state.config.normalizedBase,
                                            showThumbnail = state.prefs.showThumbnails,
                                            showHiddenReason = false,
                                            imageLoader = imageLoader,
                                            orange = orange,
                                            blue = blue,
                                            amber = amber,
                                            purple = purple,
                                            onHostFallback = { host -> store.reportImgHost(host) },
                                            onLabelClick = { lbl ->
                                                scope.launch {
                                                    store.selectLabel(if (state.selectedLabel == lbl) null else lbl)
                                                }
                                            },
                                            onClick = {
                                                val navIds = state.entries
                                                    .filter { it.ruleState != "hidden" }
                                                    .map { it.id }
                                                store.setArticleNavIds(navIds)
                                                onOpenArticle(entry.id)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        row(key = "load-more") {
                            MochiLoadMore(
                                state = loadMoreState,
                                onLoadMore = { scope.launch { store.loadMore() } },
                                retryText = "重试",
                                loadText = "加载更多",
                                loadingText = "加载更多…",
                                endText = "已全部加载",
                            )
                        }
                    }
                }
            }
        }

    val targetEntry = actionEntry

    EntryQuickActionSheet(
        state = actionSheet,
        entry = targetEntry,
        onMarkAboveRead = { e ->
            val idx = state.entries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = state.entries.subList(0, idx + 1).filter { !it.read }.map { it.id }
                if (ids.isEmpty()) {
                    toast.show("上方暂无未读文章")
                } else {
                    scope.launch {
                        store.batchSetEntryState(ids, read = true)
                            .onSuccess {
                                toast.showUndo(
                                    title = "已将上方 ${ids.size} 篇标为已读",
                                    actionLabel = "撤销",
                                    onUndo = {
                                        scope.launch {
                                            store.batchSetEntryState(ids, read = false)
                                                .onSuccess { toast.show("已恢复为未读") }
                                                .onFailure { toast.show("撤销失败", subtitle = it.message) }
                                        }
                                    },
                                )
                            }
                            .onFailure { toast.show("操作失败", subtitle = it.message) }
                    }
                }
            }
        },
        onMarkBelowRead = { e ->
            val idx = state.entries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = state.entries.subList(idx, state.entries.size).filter { !it.read }.map { it.id }
                if (ids.isEmpty()) {
                    toast.show("下方暂无未读文章")
                } else {
                    scope.launch {
                        store.batchSetEntryState(ids, read = true)
                            .onSuccess {
                                toast.showUndo(
                                    title = "已将下方 ${ids.size} 篇标为已读",
                                    actionLabel = "撤销",
                                    onUndo = {
                                        scope.launch {
                                            store.batchSetEntryState(ids, read = false)
                                                .onSuccess { toast.show("已恢复为未读") }
                                                .onFailure { toast.show("撤销失败", subtitle = it.message) }
                                        }
                                    },
                                )
                            }
                            .onFailure { toast.show("操作失败", subtitle = it.message) }
                    }
                }
            }
        },
    )
}
