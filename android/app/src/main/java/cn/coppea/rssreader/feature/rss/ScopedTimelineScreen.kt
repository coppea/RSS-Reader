package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiBarIconDropdown
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiPageMenuHost
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiLoadMore
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

private val SCOPED_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL, EntryFilter.STARRED)
private val SCOPED_FILTER_LABELS = persistentListOf("未读", "全部", "星标")

@Composable
fun ScopedTimelineScreen(
    route: AppRoute.ScopedTimeline,
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onOpenArticle: (Long) -> Unit,
    onCreateRuleForFeed: (Long) -> Unit = {},
    onCreateRuleForGroup: (String) -> Unit = {},
    onOpenRules: () -> Unit = {},
    onFeedDeleted: () -> Unit = {},
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val isHiddenLocked = route.filterWire == EntryFilter.HIDDEN.wire
    val isStarredLocked = route.filterWire == EntryFilter.STARRED.wire
    val isLocked = isHiddenLocked || isStarredLocked
    var activeFilter by rememberSaveable(route.feedId, route.group, route.filterWire) {
        val initial = when {
            isLocked -> EntryFilter.fromWire(route.filterWire)
            !route.filterWire.isNullOrBlank() -> EntryFilter.fromWire(route.filterWire)
            else -> state.prefs.defaultFilter
        }
        mutableStateOf(if (!isLocked && initial == EntryFilter.HIDDEN) EntryFilter.UNREAD else initial)
    }
    var searchInput by rememberSaveable(route.feedId, route.group, route.filterWire) { mutableStateOf("") }
    var searchQuery by rememberSaveable(route.feedId, route.group, route.filterWire) { mutableStateOf("") }
    var selectedLabel by rememberSaveable(route.feedId, route.group, route.filterWire) { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<EntrySummaryDto>>(emptyList()) }
    var nextCursor by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var confirmDeleteFeed by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var expandedCollapsedIds by remember(activeFilter) { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val editorSheet = rememberSaveableMochiSheetState()
    val actionSheet = rememberSaveableMochiSheetState()

    val currentFeed = route.feedId?.let { id -> state.feeds.firstOrNull { it.id == id } }
    val screenTitle = currentFeed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) } ?: route.title
    val groupName = if (currentFeed == null && !isLocked) route.group?.takeIf { it.isNotBlank() } else null

    suspend fun loadPage(reset: Boolean) {
        if (reset) {
            loading = true
            errorText = null
            loadMoreError = null
        } else {
            if (!hasMore || loadingMore || nextCursor.isNullOrBlank()) return
            loadingMore = true
            loadMoreError = null
        }
        store.fetchTimelinePage(
            filter = activeFilter,
            feedId = route.feedId,
            group = if (route.feedId == null) route.group else null,
            label = selectedLabel,
            query = searchQuery,
            cursor = if (reset) null else nextCursor,
            limit = 30,
        ).onSuccess { res ->
            entries = if (reset) {
                res.items
            } else {
                val seen = entries.asSequence().map { it.id }.toHashSet()
                entries + res.items.filter { seen.add(it.id) }
            }
            nextCursor = res.nextCursor
            hasMore = res.hasMore
            errorText = null
            loadMoreError = null
        }.onFailure { err ->
            if (reset) {
                errorText = err.message ?: "加载失败"
            } else {
                loadMoreError = err.message ?: "加载更多失败"
            }
        }
        if (reset) loading = false else loadingMore = false
    }

    LaunchedEffect(route.feedId, route.group, activeFilter, selectedLabel, searchQuery, state.config.isReady) {
        if (state.config.isReady) {
            loadPage(reset = true)
        }
    }

    LaunchedEffect(searchInput) {
        delay(350L)
        searchQuery = searchInput.trim()
    }

    val displayedEntries = remember(entries, state.entryStateOverrides) {
        val overridden = entries.map { it.withStateOverride(state.entryStateOverrides) }
        // 星标列表里取消星标后立即移除该条，不必等重新拉取。
        if (isStarredLocked) overridden.filter { it.starred } else overridden
    }

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val selectedFilterIdx = SCOPED_FILTERS.indexOf(activeFilter).coerceAtLeast(0)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = loading,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        hasMore = hasMore && errorText.isNullOrBlank() && displayedEntries.isNotEmpty(),
    )

    MochiLoadMoreEffect(
        listState = listState,
        state = loadMoreState,
        onLoadMore = { scope.launch { loadPage(reset = false) } },
    )

    val feedMenuItems = remember {
        persistentListOf(
            MochiItem(
                label = "编辑订阅源",
                icon = { tint -> MochiLucideIcon("pencil", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "刷新此订阅源",
                icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "全部标为已读",
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "为此源新建规则",
                divider = true,
                icon = { tint -> MochiLucideIcon("filter", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "管理内容规则",
                icon = { tint -> MochiLucideIcon("sliders-horizontal", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "删除订阅源",
                divider = true,
                icon = { tint -> MochiLucideIcon("trash-2", size = 18.dp, tint = tint) },
            ),
        )
    }

    val groupMenuItems = remember {
        persistentListOf(
            MochiItem(
                label = "全部标为已读",
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "为此分组新建规则",
                divider = true,
                icon = { tint -> MochiLucideIcon("filter", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "管理内容规则",
                icon = { tint -> MochiLucideIcon("sliders-horizontal", size = 18.dp, tint = tint) },
            ),
        )
    }

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = screenTitle,
            listState = listState,
            navigationIcon = { MochiBackButton(history = backTitle) },
            actions = {
                when {
                    currentFeed != null -> {
                        MochiBarIconDropdown(
                            expanded = menuOpen,
                            onExpandedChange = { menuOpen = it },
                            items = feedMenuItems,
                            onItemClick = { index ->
                                menuOpen = false
                                when (index) {
                                    0 -> editorSheet.show()
                                    1 -> scope.launch {
                                        store.refreshSingleFeed(currentFeed.id, reloadGlobalTimeline = false)
                                            .onSuccess { res ->
                                                toast.show(screenTitle, subtitle = formatFeedRefreshResult(res))
                                                loadPage(reset = true)
                                            }
                                            .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                    }
                                    2 -> markAllReadWithUndo(
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                        feedId = currentFeed.id,
                                        onSuccess = { scope.launch { loadPage(reset = true) } },
                                        onUndone = { scope.launch { loadPage(reset = true) } },
                                    )
                                    3 -> onCreateRuleForFeed(currentFeed.id)
                                    4 -> onOpenRules()
                                    5 -> confirmDeleteFeed = true
                                }
                            },
                            navId = "scoped.feed.menu",
                            contentKey = "feed-menu",
                            modifier = Modifier.semantics { contentDescription = "订阅源操作" },
                        ) {
                            MochiLucideIcon("ellipsis", size = 19.dp)
                        }
                    }

                    groupName != null -> {
                        MochiBarIconDropdown(
                            expanded = menuOpen,
                            onExpandedChange = { menuOpen = it },
                            items = groupMenuItems,
                            onItemClick = { index ->
                                menuOpen = false
                                when (index) {
                                    0 -> markAllReadWithUndo(
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                        group = groupName,
                                        onSuccess = { scope.launch { loadPage(reset = true) } },
                                        onUndone = { scope.launch { loadPage(reset = true) } },
                                    )
                                    1 -> onCreateRuleForGroup(groupName)
                                    2 -> onOpenRules()
                                }
                            },
                            navId = "scoped.group.menu",
                            contentKey = "group-menu",
                            modifier = Modifier.semantics { contentDescription = "分组操作" },
                        ) {
                            MochiLucideIcon("ellipsis", size = 19.dp)
                        }
                    }

                    !isLocked && displayedEntries.any { !it.read } -> {
                        MochiBarIconButton(
                            onClick = {
                                markAllReadWithUndo(
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                    feedId = route.feedId,
                                    group = if (route.feedId == null) route.group else null,
                                    onSuccess = { scope.launch { loadPage(reset = true) } },
                                    onUndone = { scope.launch { loadPage(reset = true) } },
                                )
                            },
                            navId = "scoped.markall",
                            contentKey = "markall",
                            modifier = Modifier.semantics { contentDescription = "全部标为已读" },
                        ) {
                            MochiLucideIcon("check-check", size = 19.dp)
                        }
                    }
                }
            },
            searchBar = {
                MochiSearchBar(
                    query = searchInput,
                    onQueryChange = { searchInput = it },
                    placeholder = "搜索当前列表",
                )
            },
            onRefresh = {
                val res = store.refreshScope(route.feedId, reloadGlobalTimeline = false)
                if (res.isFailure) {
                    toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
                }
                loadPage(reset = true)
            },
        ) {
            if (!isLocked) {
                item(key = "filter-segment") {
                    MochiSegmentedControl(
                        selectedIndex = selectedFilterIdx,
                        onSelect = { idx ->
                            activeFilter = SCOPED_FILTERS.getOrElse(idx) { EntryFilter.UNREAD }
                        },
                        items = SCOPED_FILTER_LABELS,
                        behavior = MochiSegmentedDefaults.behavior(height = 34.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (!selectedLabel.isNullOrBlank()) {
                mochiListSection(key = "label-filter") {
                    row(key = "label-filter-row") {
                        MochiListRow(
                            title = "标签筛选：$selectedLabel",
                            value = "清除",
                            onClick = { selectedLabel = null },
                        )
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                mochiListSection(key = "error-banner") {
                    row(key = "error-banner-row") {
                        MochiListRow(
                            title = "加载失败",
                            subtitle = errorText,
                            trailing = {
                                MochiListTrailingValue("重试")
                            },
                            onClick = {
                                scope.launch { loadPage(reset = true) }
                            },
                        )
                    }
                }
            }

            when {
                loading && displayedEntries.isEmpty() -> {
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

                displayedEntries.isEmpty() -> {
                    item(key = "empty") {
                        val emptyMsg = when {
                            searchQuery.isNotBlank() -> "换个关键词试试，或切换到「全部」。"
                            activeFilter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
                            activeFilter == EntryFilter.STARRED -> "右滑或阅读时点星标收藏喜欢的内容。"
                            else -> "当前筛选下没有文章，下拉可刷新。"
                        }
                        MochiEmptyState(
                            title = "暂无文章",
                            message = emptyMsg,
                            icon = {
                                MochiLucideIcon(
                                    name = "inbox",
                                    size = 34.dp,
                                    tint = slate,
                                )
                            },
                            modifier = Modifier.padding(top = 36.dp),
                        )
                    }
                }

                else -> {
                    mochiListSection(
                        key = "scoped-entries",
                        footer = "右滑星标，左滑标为已读/未读，长按批量标为已读。",
                    ) {
                        rows(displayedEntries, key = { it.id }) { entry ->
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
                                            showHiddenReason = isHiddenLocked,
                                            imageLoader = imageLoader,
                                            orange = orange,
                                            blue = blue,
                                            amber = amber,
                                            purple = purple,
                                            onHostFallback = { host -> store.reportImgHost(host) },
                                            onLabelClick = { lbl ->
                                                selectedLabel = if (selectedLabel == lbl) null else lbl
                                            },
                                            onClick = {
                                                val navIds = displayedEntries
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
                                onLoadMore = { scope.launch { loadPage(reset = false) } },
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
    }

    val targetEntry = actionEntry

    EntryQuickActionSheet(
        state = actionSheet,
        entry = targetEntry,
        onMarkAboveRead = { e ->
            val idx = displayedEntries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = displayedEntries.subList(0, idx + 1).filter { !it.read }.map { it.id }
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
            val idx = displayedEntries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = displayedEntries.subList(idx, displayedEntries.size).filter { !it.read }.map { it.id }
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

    if (currentFeed != null) {
        FeedEditorSheet(
            state = editorSheet,
            editingFeed = currentFeed,
            store = store,
            toast = toast,
            onCreateRuleForFeed = onCreateRuleForFeed,
            onDeleted = onFeedDeleted,
        )

        ConfirmDeleteFeedDialog(
            visible = confirmDeleteFeed,
            feedDisplayName = screenTitle,
            onDismiss = { confirmDeleteFeed = false },
            onConfirm = {
                confirmDeleteFeed = false
                scope.launch {
                    store.deleteFeed(currentFeed.id)
                        .onSuccess {
                            toast.show("已删除订阅源")
                            onFeedDeleted()
                        }
                        .onFailure { toast.show("删除失败", subtitle = it.message) }
                }
            },
        )
    }
}
