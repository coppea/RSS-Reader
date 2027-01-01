package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.MochiCompactSurface
import coil.ImageLoader
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiLoadMoreState
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun TimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    onOpenArticle: (Long) -> Unit,
    onOpenServerSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenStarred: () -> Unit,
    onOpenManageFeeds: () -> Unit,
    onOpenSettings: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val cs = MochiTheme.colorScheme

    var drawerOpen by rememberSaveable { mutableStateOf(false) }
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

    val performRefresh: suspend () -> Unit = {
        val res = store.pullRefresh()
        if (res.isFailure) {
            toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
        }
    }

    // 抽屉里长按分组 / 订阅源：整组（整源）标已读，成功后 markAllRead 自己会重拉时间线与订阅源；
    // 撤销走批量恢复未读，本地列表与各分组未读数要重新拉一次才对得上
    val markScopeRead: (Long?, String?) -> Unit = { feedId, group ->
        markAllReadWithUndo(
            scope = scope,
            store = store,
            toast = toast,
            feedId = feedId,
            group = group,
            onUndone = {
                scope.launch {
                    store.reloadFeeds()
                    store.reloadTimeline(showSpinner = false)
                }
            },
        )
    }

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

    // 未读/全部：眼睛斜杠=只看未读（隐藏已读），眼睛=显示全部；沿用原 state.filter 语义
    val unreadOnly = state.filter == EntryFilter.UNREAD

    // 当前阅读范围标题：全部 = 「阅读」，分组 = 分组名，订阅源 = 源名
    val selectedGroup = state.selectedGroup
    val selectedFeed = state.selectedFeedId?.let { id -> state.feeds.firstOrNull { it.id == id } }
    val scopeTitle = when {
        selectedFeed != null -> RssFormatters.displayFeedName(selectedFeed.title, selectedFeed.siteUrl)
        !selectedGroup.isNullOrBlank() -> selectedGroup
        else -> "阅读"
    }

    Box(modifier = Modifier.fillMaxSize()) {
    MochiLazyCompactTitleScaffold(
        title = scopeTitle,
        listState = listState,
        navigationIcon = {
            MochiBarIconButton(
                onClick = { drawerOpen = true },
                modifier = Modifier.semantics { contentDescription = "打开导航" },
            ) {
                MochiLucideIcon("menu", size = 19.dp)
            }
        },
        // 未读/全部开关留在顶栏右侧（双态高亮）：眼睛斜杠 = 只看未读，眼睛 = 显示全部
        actions = {
            MochiCompactSurface(
                onClick = {
                    scope.launch {
                        store.selectFilter(if (unreadOnly) EntryFilter.ALL else EntryFilter.UNREAD)
                    }
                },
                color = if (unreadOnly) softTint(blue) else Color.Transparent,
                contentColor = if (unreadOnly) blue else cs.onSurfaceVariant,
                modifier = Modifier
                    .size(36.dp)
                    .semantics {
                        contentDescription = if (unreadOnly) "只看未读，点击显示全部" else "显示全部，点击只看未读"
                        stateDescription = if (unreadOnly) "只看未读" else "显示全部"
                    },
            ) {
                MochiLucideIcon(
                    name = if (unreadOnly) "eye-off" else "eye",
                    size = 18.dp,
                    tint = if (unreadOnly) blue else cs.onSurfaceVariant,
                )
            }
        },
        onRefresh = if (state.config.isReady) {
            { performRefresh() }
        } else {
            null
        },
    ) {
            if (!state.config.isReady) {
                if (state.initialConfigLoading) {
                    item(key = "config-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 96.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            MochiActivityIndicator(size = 24.dp, color = orange)
                        }
                    }
                } else {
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

            val errorText = state.error
            if (!errorText.isNullOrBlank()) {
                timelineErrorBanner(
                    error = errorText,
                    onRetry = { scope.launch { store.reloadTimeline(showSpinner = false) } },
                )
            }

            when {
                state.loading && state.entries.isEmpty() -> {
                    item(key = "loading") {
                        TimelineLoadingItem(orange)
                    }
                }

                state.entries.isEmpty() -> {
                    item(key = "empty") {
                        val scopeName = selectedGroup ?: selectedFeed?.let {
                            RssFormatters.displayFeedName(it.title, it.siteUrl)
                        }
                        val emptyMsg = when {
                            state.filter == EntryFilter.UNREAD -> if (scopeName == null) {
                                "未读已读完，点右上角眼睛图标可看已读文章。"
                            } else {
                                "「$scopeName」的未读已读完，点右上角眼睛图标看已读文章。"
                            }
                            else -> if (scopeName == null) {
                                "下拉刷新，或前往「订阅」页添加订阅源。"
                            } else {
                                "「$scopeName」里还没有文章，下拉刷新试试。"
                            }
                        }
                        TimelineEmptyState(message = emptyMsg, slate = slate)
                    }
                }

                else -> {
                    timelineEntriesSection(
                        sectionKey = "entries",
                        entries = state.entries,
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
                            val navIds = state.entries
                                .filter { it.ruleState != "hidden" }
                                .map { it.id }
                            store.setArticleNavIds(navIds)
                            onOpenArticle(entry.id)
                        },
                        onLabelClick = { lbl ->
                            scope.launch {
                                store.selectLabel(if (state.selectedLabel == lbl) null else lbl)
                            }
                        },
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
                        onLoadMore = { scope.launch { store.loadMore() } },
                    )
                }
            }
        }

        FeedDrawer(
            visible = drawerOpen,
            feeds = state.feeds,
            selectedGroup = state.selectedGroup,
            selectedFeedId = state.selectedFeedId,
            onDismiss = { drawerOpen = false },
            onSelectScope = { group, feedId ->
                drawerOpen = false
                scope.launch {
                    store.selectScope(group = group, feedId = feedId)
                    listState.scrollToItem(0)
                }
            },
            onMarkAllRead = markScopeRead,
            onOpenSearch = {
                drawerOpen = false
                onOpenSearch()
            },
            onOpenStarred = {
                drawerOpen = false
                onOpenStarred()
            },
            onOpenManageFeeds = {
                drawerOpen = false
                onOpenManageFeeds()
            },
            onOpenSettings = {
                drawerOpen = false
                onOpenSettings()
            },
        )
    }

    val targetEntry = actionEntry

    EntryQuickActionSheet(
        state = actionSheet,
        entry = targetEntry,
        onMarkAboveRead = { e ->
            markRangeReadWithUndo(scope, store, toast, state.entries, e.id, above = true)
        },
        onMarkBelowRead = { e ->
            markRangeReadWithUndo(scope, store, toast, state.entries, e.id, above = false)
        },
    )
}
