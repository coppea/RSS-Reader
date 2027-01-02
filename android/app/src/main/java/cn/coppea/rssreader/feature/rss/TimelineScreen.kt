package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appIsDark
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.AppChip
import cn.coppea.rssreader.core.ui.AppChipGroup
import cn.coppea.rssreader.core.ui.AppEmptyState
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.LoadMoreEffect
import cn.coppea.rssreader.core.ui.LoadMoreState
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixButton
import cn.coppea.rssreader.core.ui.MiuixLazyScaffold
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListStatusChip
import cn.coppea.rssreader.core.ui.miuixListSection
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import cn.coppea.rssreader.core.ui.rememberAppSheetState
import coil.ImageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text

private data class TimelineScreenSlice(
    val isReady: Boolean = false,
    val initialConfigLoading: Boolean = false,
    val configError: String? = null,
    val normalizedBase: String = "",
    val apiToken: String = "",
    val showThumbnails: Boolean = true,
    val feeds: List<FeedDto> = emptyList(),
    val entries: List<EntrySummaryDto> = emptyList(),
    val filter: EntryFilter = EntryFilter.UNREAD,
    val selectedGroup: String? = null,
    val selectedLabel: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: String? = null,
    val hasMore: Boolean = false,
    val isOffline: Boolean = false,
    val pendingSyncCount: Int = 0,
    val error: String? = null,
)

private fun buildTimelineSlice(st: RssUiState): TimelineScreenSlice = TimelineScreenSlice(
    isReady = st.config.isReady,
    initialConfigLoading = st.initialConfigLoading,
    configError = st.configError,
    normalizedBase = st.config.normalizedBase,
    apiToken = st.config.apiToken,
    showThumbnails = st.prefs.showThumbnails,
    feeds = st.feeds,
    entries = st.entries,
    filter = st.filter,
    selectedGroup = st.selectedGroup,
    selectedLabel = st.selectedLabel,
    loading = st.loading,
    loadingMore = st.loadingMore,
    loadMoreError = st.loadMoreError,
    hasMore = st.hasMore,
    isOffline = st.isOffline,
    pendingSyncCount = st.pendingSyncCount,
    error = st.error,
)

@Composable
fun TimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: AppToastState,
    onOpenArticle: (Long) -> Unit,
    onOpenServerSettings: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    webViewPool: ArticleWebViewPool? = null,
) {
    val initialSlice = remember(store) { buildTimelineSlice(store.state.value) }
    val sliceFlow = remember(store) {
        store.state.map(::buildTimelineSlice).distinctUntilChanged()
    }
    val slice by sliceFlow.collectAsState(initial = initialSlice)

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isDark = appIsDark()
    val groupChips = remember(slice.feeds) { groupFilterChips(slice.feeds) }

    var expandedCollapsedIds by remember(slice.filter) { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val actionSheet = rememberAppSheetState()

    LaunchedEffect(slice.normalizedBase, slice.apiToken) {
        if (slice.isReady) {
            store.ensureInitialLoaded()
        }
    }

    LaunchedEffect(slice.filter) {
        if (slice.filter == EntryFilter.HIDDEN) {
            store.selectFilter(EntryFilter.UNREAD)
        }
    }

    val performRefresh: suspend () -> Unit = {
        val res = store.pullRefresh()
        if (res.isFailure) {
            toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
        }
    }

    val markGroupRead: (String?) -> Unit = { group ->
        markAllReadWithUndo(
            scope = scope,
            store = store,
            toast = toast,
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

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = slice.loading,
        loadingMore = slice.loadingMore,
        loadMoreError = slice.loadMoreError,
        hasMore = slice.hasMore && slice.error.isNullOrBlank() && slice.entries.isNotEmpty(),
    )

    LoadMoreEffect(
        listState = listState,
        state = if (slice.isReady) loadMoreState else LoadMoreState.End,
        onLoadMore = { scope.launch { store.loadMore() } },
    )

    ViewportArticlePrefetchEffect(
        listState = listState,
        entries = slice.entries,
        isReady = slice.isReady,
        store = store,
    )

    val unreadOnly = slice.filter == EntryFilter.UNREAD

    MiuixLazyScaffold(
        title = "阅读",
        listState = listState,
        contentSpacing = 10.dp,
        // 2B: TopAppBar right slot holds only the always-available Unread/All toggle
        actions = if (slice.isReady) {
            {
                MiuixBarButton(
                    text = if (unreadOnly) "仅未读" else "全部",
                    onClick = {
                        scope.launch {
                            store.selectFilter(if (unreadOnly) EntryFilter.ALL else EntryFilter.UNREAD)
                        }
                    },
                    modifier = Modifier.semantics {
                        contentDescription = if (unreadOnly) "当前仅看未读，点击切换为全部" else "当前查看全部，点击切换为仅未读"
                        stateDescription = if (unreadOnly) "仅未读" else "全部"
                    },
                )
            }
        } else {
            null
        },
        searchBar = if (slice.isReady && groupChips.isNotEmpty()) {
            {
                GroupFilterChipRow(
                    chips = groupChips,
                    selectedGroup = slice.selectedGroup,
                    onSelect = { group ->
                        scope.launch {
                            store.selectGroup(group)
                            listState.scrollToItem(0)
                        }
                    },
                    onMarkGroupRead = markGroupRead,
                )
            }
        } else {
            null
        },
        onRefresh = if (slice.isReady) {
            { performRefresh() }
        } else {
            null
        },
    ) {
        if (!slice.isReady) {
            if (slice.initialConfigLoading) {
                item(key = "config-loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 96.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(size = 24.dp)
                    }
                }
            } else {
                item(key = "unconfigured") {
                    AppEmptyState(
                        title = slice.configError ?: "尚未连接 RSS 服务",
                        message = "配置服务器地址（如 https://rss.example.com）与 APP_TOKEN 后即可开始阅读。",
                        icon = { AppIcon("rss", size = 34.dp, tint = orange) },
                        action = {
                            MiuixButton(onClick = onOpenServerSettings) {
                                Text("前往配置服务器")
                            }
                        },
                        modifier = Modifier.padding(top = 56.dp),
                    )
                }
            }
            return@MiuixLazyScaffold
        }

        if (slice.isOffline || slice.pendingSyncCount > 0) {
            miuixListSection(key = "offline-banner") {
                row(key = "offline-banner-row") {
                    MiuixListRow(
                        title = if (slice.isOffline) "当前离线，展示本地缓存" else "有 ${slice.pendingSyncCount} 条操作待同步",
                        subtitle = if (slice.isOffline && slice.pendingSyncCount > 0) {
                            "${slice.pendingSyncCount} 条离线操作将在联网后自动回传"
                        } else {
                            "点此立即重试同步"
                        },
                        trailing = {
                            MiuixListStatusChip(
                                text = if (slice.isOffline) "离线" else "待同步",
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

        if (!slice.selectedLabel.isNullOrBlank()) {
            miuixListSection(key = "label-filter") {
                row(key = "label-filter-row") {
                    MiuixListRow(
                        title = "标签筛选：${slice.selectedLabel}",
                        value = "清除",
                        onClick = { scope.launch { store.selectLabel(null) } },
                    )
                }
            }
        }

        val errorText = slice.error
        if (!errorText.isNullOrBlank()) {
            timelineErrorBanner(
                error = errorText,
                onRetry = { scope.launch { store.reloadTimeline(showSpinner = false) } },
            )
        }

        when {
            slice.loading && slice.entries.isEmpty() -> {
                item(key = "loading", contentType = "skeleton") {
                    TimelineLoadingSkeleton(showThumbnails = slice.showThumbnails)
                }
            }

            slice.entries.isEmpty() -> {
                item(key = "empty") {
                    val selectedGroup = slice.selectedGroup
                    val emptyMsg = when {
                        slice.filter == EntryFilter.UNREAD -> if (selectedGroup == null) {
                            "未读已读完，点右上角「仅未读」可切换查看全部文章。"
                        } else {
                            "「$selectedGroup」的未读已读完，点右上角「仅未读」可切换查看全部文章。"
                        }
                        else -> if (selectedGroup == null) {
                            "下拉刷新，或前往「订阅」页添加订阅源。"
                        } else {
                            "「$selectedGroup」里还没有文章，下拉刷新试试。"
                        }
                    }
                    TimelineEmptyState(message = emptyMsg, slate = slate)
                }
            }

            else -> {
                timelineEntriesSection(
                    sectionKey = "entries",
                    entries = slice.entries,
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
                        val navEntries = slice.entries.filter { it.ruleState != "hidden" }
                        store.setArticleNavIds(
                            ids = navEntries.map { it.id },
                            titles = navEntries.associate { it.id to it.title },
                        )
                        onOpenArticle(entry.id)
                    },
                    onLabelClick = { lbl ->
                        scope.launch {
                            store.selectLabel(if (slice.selectedLabel == lbl) null else lbl)
                        }
                    },
                    onHostFallback = { host -> store.reportImgHost(host) },
                    onLongPress = { entry ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        actionEntry = entry
                        actionSheet.show()
                    },
                    onTouchDownEntry = webViewPool?.let { pool ->
                        { entry -> prerenderArticleOnTouchDown(entry, store, pool, isDark, scope) }
                    },
                    scope = scope,
                    store = store,
                    toast = toast,
                    loadMoreState = loadMoreState,
                    onLoadMore = { scope.launch { store.loadMore() } },
                    footer = if (groupChips.isEmpty()) {
                        TIMELINE_SWIPE_FOOTER
                    } else {
                        "右滑星标，左滑标为已读/未读，长按文章批量标为已读，长按上方分组胶囊整组标为已读。"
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
            markRangeReadWithUndo(scope, store, toast, slice.entries, e.id, above = true)
        },
        onMarkBelowRead = { e ->
            markRangeReadWithUndo(scope, store, toast, slice.entries, e.id, above = false)
        },
    )
}

/**
 * 阅读页标题区下的分组筛选行：纯 Squircle 分组胶囊，分组名与未读数分层显示。
 * 长按任意一颗把该分组整体标为已读（「全部分组」= 全部标为已读）。
 */
@Composable
private fun GroupFilterChipRow(
    chips: List<GroupFilterChip>,
    selectedGroup: String?,
    onSelect: (String?) -> Unit,
    onMarkGroupRead: (String?) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    AppChipGroup(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
    ) {
        chips.forEach { chip ->
            val chipKey = chip.group ?: "all"
            key(chipKey) {
                val description = if (chip.group == null) {
                    "全部分组，未读 ${chip.unreadCount} 篇"
                } else {
                    "分组 ${chip.title}，未读 ${chip.unreadCount} 篇"
                }
                val markReadLabel = if (chip.group == null) {
                    "把全部文章标为已读"
                } else {
                    "把「${chip.title}」分组标为已读"
                }
                Box(
                    modifier = Modifier.onLongPressOverlay(
                        key = "group-chip-$chipKey",
                        onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onMarkGroupRead(chip.group)
                        },
                    ),
                ) {
                    AppChip(
                        label = chip.title,
                        badge = chip.unreadCount.toString(),
                        selected = selectedGroup == chip.group,
                        onClick = { onSelect(chip.group) },
                        modifier = Modifier.semantics {
                            contentDescription = description
                            customActions = listOf(
                                CustomAccessibilityAction(markReadLabel) {
                                    onMarkGroupRead(chip.group)
                                    true
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}
