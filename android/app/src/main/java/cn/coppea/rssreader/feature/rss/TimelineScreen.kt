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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconDropdown
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiPageMenuHost
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

private val PRIMARY_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL, EntryFilter.STARRED)
private val PRIMARY_FILTER_LABELS = persistentListOf("未读", "全部", "星标")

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
    var menuOpen by remember { mutableStateOf(false) }
    var confirmMarkAll by remember { mutableStateOf(false) }
    val actionSheet = rememberSaveableMochiSheetState()

    val menuItems = remember {
        persistentListOf(
            MochiItem(label = PRIMARY_FILTER_LABELS[0]),
            MochiItem(label = PRIMARY_FILTER_LABELS[1]),
            MochiItem(label = PRIMARY_FILTER_LABELS[2]),
            MochiItem(
                label = "全部标为已读",
                divider = true,
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
        )
    }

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
        store.pullRefresh()
            .onSuccess { added ->
                toast.show(if (added > 0) "拉取到 $added 篇新文章" else "已是最新")
            }
            .onFailure { err ->
                toast.show("刷新失败", subtitle = err.message)
            }
    }

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    MochiPageMenuHost {
    MochiLazyCompactTitleScaffold(
        title = "阅读",
        listState = listState,
        actions = {
            if (state.config.isReady) {
                val selectedFilterIdx = PRIMARY_FILTERS.indexOf(state.filter).coerceAtLeast(0)
                MochiBarIconDropdown(
                    expanded = menuOpen,
                    onExpandedChange = { menuOpen = it },
                    items = menuItems,
                    onItemClick = { index ->
                        menuOpen = false
                        when (index) {
                            0 -> scope.launch { store.selectFilter(PRIMARY_FILTERS[0]) }
                            1 -> scope.launch { store.selectFilter(PRIMARY_FILTERS[1]) }
                            2 -> scope.launch { store.selectFilter(PRIMARY_FILTERS[2]) }
                            3 -> confirmMarkAll = true
                        }
                    },
                    selectedIndex = selectedFilterIdx,
                    navId = "timeline.more",
                    contentKey = "more",
                    modifier = Modifier.semantics { contentDescription = "筛选与更多操作" },
                ) {
                    MochiLucideIcon("ellipsis", size = 19.dp)
                }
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
                            status = {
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
                item(key = "error-banner") {
                    Text(
                        text = state.error.orEmpty(),
                        style = MochiTheme.textStyles.footnote,
                        color = cs.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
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
                            state.filter == EntryFilter.UNREAD -> "下拉可刷新最新文章，或前往「订阅」页添加订阅源。"
                            state.filter == EntryFilter.STARRED -> "左滑或阅读时点星标收藏喜欢的内容。"
                            else -> "下拉可刷新最新文章，或前往「订阅」页添加订阅源。"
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
                        footer = "左滑快捷标读或星标，长按批量标为已读。",
                    ) {
                        rows(state.entries, key = { it.id }) { entry ->
                            val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
                            MochiSwipeRow(
                                actions = buildTimelineSwipeActions(
                                    entry = entry,
                                    blue = blue,
                                    slate = slate,
                                    amber = amber,
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                ),
                                fullSwipe = false,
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

                        if (state.hasMore) {
                            row(key = "load-more") {
                                // 触底自动加载一页：只在页脚进入组合时触发一次。
                                // 不能在 LaunchedEffect 的 key 里放 loadingMore/entries.size，否则
                                // loadMore 一改这些状态就会取消正在执行的协程，loadingMore 永远停 true。
                                var autoRequested by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) {
                                    if (!state.loadingMore && state.loadMoreError == null) {
                                        autoRequested = true
                                        scope.launch { store.loadMore() }
                                    }
                                }
                                when {
                                    !state.loadMoreError.isNullOrBlank() -> MochiListRow(
                                        title = "加载更多失败，点此重试",
                                        subtitle = state.loadMoreError,
                                        onClick = { scope.launch { store.loadMore() } },
                                    )
                                    state.loadingMore || !autoRequested -> MochiListRow(
                                        title = "加载更多…",
                                        loading = true,
                                    )
                                    else -> MochiListButton(
                                        text = "加载更多",
                                        centered = true,
                                        onClick = { scope.launch { store.loadMore() } },
                                    )
                                }
                            }
                        }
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
                            .onSuccess { toast.show("已将上方 ${ids.size} 篇标为已读") }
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
                            .onSuccess { toast.show("已将下方 ${ids.size} 篇标为已读") }
                            .onFailure { toast.show("操作失败", subtitle = it.message) }
                    }
                }
            }
        },
    )

    MochiDialog(
        visible = confirmMarkAll,
        onDismissRequest = { confirmMarkAll = false },
        title = "全部标为已读？",
        message = "将所有订阅源的未读文章全部标为已读。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmMarkAll = false
            },
            MochiDialogAction("确认", MochiDialogActionRole.Destructive) {
                confirmMarkAll = false
                scope.launch {
                    store.markAllRead()
                        .onSuccess { count -> toast.show("已标读 $count 篇文章") }
                        .onFailure { toast.show("操作失败", subtitle = it.message) }
                }
            },
        ),
    )
}
