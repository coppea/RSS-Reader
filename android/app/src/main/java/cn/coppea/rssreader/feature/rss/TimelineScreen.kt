package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiBarIconDropdown
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiItem
import ui.feice.mochi.basic.MochiPageMenuHost
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiLoadMoreState
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

private val PRIMARY_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL)
private val PRIMARY_FILTER_LABELS = persistentListOf("未读", "全部")
private val SCOPED_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL, EntryFilter.STARRED)
private val SCOPED_FILTER_LABELS = persistentListOf("未读", "全部", "星标")

/**
 * 时间线的两个入口：全局「阅读」tab（数据走 RssStore.state 的共享列表状态），
 * 以及订阅源 / 分组 / 隐藏 / 星标等作用域列表（本地分页状态）。
 * 两者共用同一套列表主体、空态、错误/离线横幅与行交互。
 */
sealed interface TimelineScope {
    data object Global : TimelineScope
    data class Scoped(val route: AppRoute.ScopedTimeline) : TimelineScope
}

private data class TimelineEntryColors(
    val orange: Color,
    val blue: Color,
    val amber: Color,
    val slate: Color,
    val purple: Color,
)

private data class TimelineListSpec(
    val configReady: Boolean,
    val configLoading: Boolean,
    val configError: String?,
    val isOffline: Boolean,
    val pendingSyncCount: Int,
    val selectedLabel: String?,
    val errorText: String?,
    val loading: Boolean,
    val entries: List<EntrySummaryDto>,
    val emptyMessage: String,
    val sectionKey: String,
    val showHiddenReason: Boolean,
    val serverBase: String,
    val showThumbnails: Boolean,
    val expandedCollapsedIds: Set<Long>,
    val loadMoreState: MochiLoadMoreState,
    val imageLoader: ImageLoader,
    val colors: TimelineEntryColors,
)

private class TimelineListActions(
    val onOpenServerSettings: () -> Unit,
    val onRetrySync: () -> Unit,
    val onClearLabel: () -> Unit,
    val onRetryError: () -> Unit,
    val onLoadMore: () -> Unit,
    val onOpenArticle: (Long) -> Unit,
    val onLabelClick: (String) -> Unit,
    val onHostFallback: (String) -> Unit,
    val onLongPress: (EntrySummaryDto) -> Unit,
    val onExpandCollapsed: (EntrySummaryDto) -> Unit,
)

@Composable
fun TimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    onOpenArticle: (Long) -> Unit,
    onOpenServerSettings: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    timelineScope: TimelineScope = TimelineScope.Global,
    backTitle: (String) -> String = { it },
    onCreateRuleForFeed: (Long) -> Unit = {},
    onCreateRuleForGroup: (String) -> Unit = {},
    onOpenRules: () -> Unit = {},
    onFeedDeleted: () -> Unit = {},
) {
    when (timelineScope) {
        TimelineScope.Global -> GlobalTimelineScreen(
            store = store,
            imageLoader = imageLoader,
            toast = toast,
            onOpenArticle = onOpenArticle,
            onOpenServerSettings = onOpenServerSettings,
            listState = listState,
        )

        is TimelineScope.Scoped -> ScopedTimelineScreen(
            route = timelineScope.route,
            store = store,
            imageLoader = imageLoader,
            toast = toast,
            backTitle = backTitle,
            onOpenArticle = onOpenArticle,
            onCreateRuleForFeed = onCreateRuleForFeed,
            onCreateRuleForGroup = onCreateRuleForGroup,
            onOpenRules = onOpenRules,
            onFeedDeleted = onFeedDeleted,
            onOpenServerSettings = onOpenServerSettings,
        )
    }
}

@Composable
private fun GlobalTimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    onOpenArticle: (Long) -> Unit,
    onOpenServerSettings: () -> Unit,
    listState: LazyListState,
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

    val colors = TimelineEntryColors(
        orange = appTone(AppTone.Orange),
        blue = appTone(AppTone.Blue),
        amber = appTone(AppTone.Amber),
        slate = appTone(AppTone.Slate),
        purple = appTone(AppTone.Purple),
    )
    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = state.loading,
        loadingMore = state.loadingMore,
        loadMoreError = state.loadMoreError,
        hasMore = state.hasMore && state.error.isNullOrBlank() && state.entries.isNotEmpty(),
    )
    val emptyMessage = when {
        state.searchQuery.isNotBlank() -> "换个关键词试试，或切换到「全部」。"
        state.filter == EntryFilter.UNREAD -> "未读已读完，可切换到「全部」看看。"
        else -> "下拉刷新，或前往「订阅」页添加订阅源。"
    }

    MochiLoadMoreEffect(
        listState = listState,
        state = if (state.config.isReady) loadMoreState else MochiLoadMoreState.End,
        onLoadMore = { scope.launch { store.loadMore() } },
    )

    val listSpec = TimelineListSpec(
        configReady = state.config.isReady,
        configLoading = state.initialConfigLoading,
        configError = state.configError,
        isOffline = state.isOffline,
        pendingSyncCount = state.pendingSyncCount,
        selectedLabel = state.selectedLabel,
        errorText = state.error,
        loading = state.loading,
        entries = state.entries,
        emptyMessage = emptyMessage,
        sectionKey = "entries",
        showHiddenReason = false,
        serverBase = state.config.normalizedBase,
        showThumbnails = state.prefs.showThumbnails,
        expandedCollapsedIds = expandedCollapsedIds,
        loadMoreState = loadMoreState,
        imageLoader = imageLoader,
        colors = colors,
    )
    val listActions = TimelineListActions(
        onOpenServerSettings = onOpenServerSettings,
        onRetrySync = {
            scope.launch {
                val flushed = store.flushPendingMutations()
                store.reloadFeeds()
                store.reloadTimeline(showSpinner = false)
                toast.show(if (flushed > 0) "已同步 $flushed 条操作" else "已重试连接")
            }
        },
        onClearLabel = { scope.launch { store.selectLabel(null) } },
        onRetryError = { scope.launch { store.reloadTimeline(showSpinner = false) } },
        onLoadMore = { scope.launch { store.loadMore() } },
        onOpenArticle = onOpenArticle,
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
        onExpandCollapsed = { entry -> expandedCollapsedIds = expandedCollapsedIds + entry.id },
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
            {
                val res = store.pullRefresh()
                if (res.isFailure) {
                    toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
                }
            }
        } else {
            null
        },
    ) {
        timelineListContent(
            spec = listSpec,
            actions = listActions,
            scope = scope,
            store = store,
            toast = toast,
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

@Composable
private fun ScopedTimelineScreen(
    route: AppRoute.ScopedTimeline,
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onOpenArticle: (Long) -> Unit,
    onCreateRuleForFeed: (Long) -> Unit,
    onCreateRuleForGroup: (String) -> Unit,
    onOpenRules: () -> Unit,
    onFeedDeleted: () -> Unit,
    onOpenServerSettings: () -> Unit,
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

    val colors = TimelineEntryColors(
        orange = appTone(AppTone.Orange),
        blue = appTone(AppTone.Blue),
        amber = appTone(AppTone.Amber),
        slate = appTone(AppTone.Slate),
        purple = appTone(AppTone.Purple),
    )
    val selectedFilterIdx = SCOPED_FILTERS.indexOf(activeFilter).coerceAtLeast(0)
    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = loading,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        hasMore = hasMore && errorText.isNullOrBlank() && displayedEntries.isNotEmpty(),
    )
    val emptyMessage = when {
        searchQuery.isNotBlank() -> "换个关键词试试，或切换到「全部」。"
        activeFilter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
        activeFilter == EntryFilter.STARRED -> "右滑或阅读时点星标收藏喜欢的内容。"
        else -> "当前筛选下没有文章，下拉可刷新。"
    }

    MochiLoadMoreEffect(
        listState = listState,
        state = if (state.config.isReady) loadMoreState else MochiLoadMoreState.End,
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

    val listSpec = TimelineListSpec(
        configReady = state.config.isReady,
        configLoading = state.initialConfigLoading,
        configError = state.configError,
        isOffline = state.isOffline,
        pendingSyncCount = state.pendingSyncCount,
        selectedLabel = selectedLabel,
        errorText = errorText,
        loading = loading,
        entries = displayedEntries,
        emptyMessage = emptyMessage,
        sectionKey = "scoped-entries",
        showHiddenReason = isHiddenLocked,
        serverBase = state.config.normalizedBase,
        showThumbnails = state.prefs.showThumbnails,
        expandedCollapsedIds = expandedCollapsedIds,
        loadMoreState = loadMoreState,
        imageLoader = imageLoader,
        colors = colors,
    )
    val listActions = TimelineListActions(
        onOpenServerSettings = onOpenServerSettings,
        onRetrySync = {
            scope.launch {
                val flushed = store.flushPendingMutations()
                store.reloadFeeds()
                toast.show(if (flushed > 0) "已同步 $flushed 条操作" else "已重试连接")
                loadPage(reset = true)
            }
        },
        onClearLabel = { selectedLabel = null },
        onRetryError = { scope.launch { loadPage(reset = true) } },
        onLoadMore = { scope.launch { loadPage(reset = false) } },
        onOpenArticle = onOpenArticle,
        onLabelClick = { lbl -> selectedLabel = if (selectedLabel == lbl) null else lbl },
        onHostFallback = { host -> store.reportImgHost(host) },
        onLongPress = { entry ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            actionEntry = entry
            actionSheet.show()
        },
        onExpandCollapsed = { entry -> expandedCollapsedIds = expandedCollapsedIds + entry.id },
    )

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
            if (state.config.isReady && !isLocked) {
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
            timelineListContent(
                spec = listSpec,
                actions = listActions,
                scope = scope,
                store = store,
                toast = toast,
            )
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

/** 全局与作用域时间线共用的列表主体：配置态 → 离线/标签/错误横幅 → 加载/空态/条目列表。 */
private fun LazyListScope.timelineListContent(
    spec: TimelineListSpec,
    actions: TimelineListActions,
    scope: CoroutineScope,
    store: RssStore,
    toast: MochiToastState,
) {
    if (!spec.configReady) {
        if (spec.configLoading) {
            item(key = "config-loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 96.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    MochiActivityIndicator(size = 24.dp, color = spec.colors.orange)
                }
            }
        } else {
            item(key = "unconfigured") {
                MochiEmptyState(
                    title = spec.configError ?: "尚未连接 RSS 服务",
                    message = "配置服务器地址（如 https://rss.example.com）与 APP_TOKEN 后即可开始阅读。",
                    icon = { MochiLucideIcon("rss", size = 34.dp, tint = spec.colors.orange) },
                    action = {
                        MochiButton(onClick = actions.onOpenServerSettings) {
                            Text("前往配置服务器")
                        }
                    },
                    modifier = Modifier.padding(top = 56.dp),
                )
            }
        }
        return
    }

    if (spec.isOffline || spec.pendingSyncCount > 0) {
        mochiListSection(key = "offline-banner") {
            row(key = "offline-banner-row") {
                MochiListRow(
                    title = if (spec.isOffline) "当前离线，展示本地缓存" else "有 ${spec.pendingSyncCount} 条操作待同步",
                    subtitle = if (spec.isOffline && spec.pendingSyncCount > 0) {
                        "${spec.pendingSyncCount} 条离线操作将在联网后自动回传"
                    } else {
                        "点此立即重试同步"
                    },
                    trailing = {
                        MochiListStatusChip(
                            text = if (spec.isOffline) "离线" else "待同步",
                            containerColor = softTint(spec.colors.amber),
                            contentColor = spec.colors.amber,
                        )
                    },
                    onClick = actions.onRetrySync,
                )
            }
        }
    }

    val selectedLabel = spec.selectedLabel
    if (!selectedLabel.isNullOrBlank()) {
        mochiListSection(key = "label-filter") {
            row(key = "label-filter-row") {
                MochiListRow(
                    title = "标签筛选：$selectedLabel",
                    value = "清除",
                    onClick = actions.onClearLabel,
                )
            }
        }
    }

    val errorText = spec.errorText
    if (!errorText.isNullOrBlank()) {
        timelineErrorBanner(
            error = errorText,
            onRetry = actions.onRetryError,
        )
    }

    when {
        spec.loading && spec.entries.isEmpty() -> {
            item(key = "loading") {
                TimelineLoadingItem(spec.colors.orange)
            }
        }

        spec.entries.isEmpty() -> {
            item(key = "empty") {
                TimelineEmptyState(message = spec.emptyMessage, slate = spec.colors.slate)
            }
        }

        else -> {
            timelineEntriesSection(
                sectionKey = spec.sectionKey,
                entries = spec.entries,
                serverBase = spec.serverBase,
                showThumbnails = spec.showThumbnails,
                showHiddenReason = spec.showHiddenReason,
                imageLoader = spec.imageLoader,
                orange = spec.colors.orange,
                blue = spec.colors.blue,
                amber = spec.colors.amber,
                slate = spec.colors.slate,
                purple = spec.colors.purple,
                expandedCollapsedIds = spec.expandedCollapsedIds,
                onExpandCollapsed = actions.onExpandCollapsed,
                onOpenEntry = { entry ->
                    val navIds = spec.entries
                        .filter { it.ruleState != "hidden" }
                        .map { it.id }
                    store.setArticleNavIds(navIds)
                    actions.onOpenArticle(entry.id)
                },
                onLabelClick = actions.onLabelClick,
                onHostFallback = actions.onHostFallback,
                onLongPress = actions.onLongPress,
                scope = scope,
                store = store,
                toast = toast,
                loadMoreState = spec.loadMoreState,
                onLoadMore = actions.onLoadMore,
            )
        }
    }
}
