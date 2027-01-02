package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appIsDark
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSegmentedControl
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.LoadMoreEffect
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixLazyScaffold
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixSearchField
import cn.coppea.rssreader.core.ui.miuixListSection
import cn.coppea.rssreader.core.ui.rememberAppSheetState
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.menu.WindowIconDropdownMenu

private val SCOPED_FILTERS = listOf(EntryFilter.UNREAD, EntryFilter.ALL, EntryFilter.STARRED)
private val SCOPED_FILTER_LABELS = persistentListOf("未读", "全部", "星标")

private data class ScopedTimelineSlice(
    val isReady: Boolean = false,
    val normalizedBase: String = "",
    val showThumbnails: Boolean = true,
    val defaultFilter: EntryFilter = EntryFilter.UNREAD,
    val currentFeed: FeedDto? = null,
    val entryStateOverrides: Map<Long, Pair<Boolean, Boolean>> = emptyMap(),
)

private fun buildScopedTimelineSlice(st: RssUiState, feedId: Long?): ScopedTimelineSlice = ScopedTimelineSlice(
    isReady = st.config.isReady,
    normalizedBase = st.config.normalizedBase,
    showThumbnails = st.prefs.showThumbnails,
    defaultFilter = st.prefs.defaultFilter,
    currentFeed = feedId?.let { id -> st.feeds.firstOrNull { it.id == id } },
    entryStateOverrides = st.entryStateOverrides,
)

@Composable
fun ScopedTimelineScreen(
    route: AppRoute.ScopedTimeline,
    store: RssStore,
    imageLoader: ImageLoader,
    toast: AppToastState,
    onOpenArticle: (Long) -> Unit,
    onCreateRuleForFeed: (Long) -> Unit = {},
    onCreateRuleForGroup: (String) -> Unit = {},
    onOpenRules: () -> Unit = {},
    onFeedDeleted: () -> Unit = {},
    webViewPool: ArticleWebViewPool? = null,
) {
    val initialSlice = remember(store, route.feedId) {
        buildScopedTimelineSlice(store.state.value, route.feedId)
    }
    val sliceFlow = remember(store, route.feedId) {
        store.state
            .map { buildScopedTimelineSlice(it, route.feedId) }
            .distinctUntilChanged()
    }
    val slice by sliceFlow.collectAsState(initial = initialSlice)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isDark = appIsDark()
    val listState = rememberLazyListState()

    val isHiddenLocked = route.filterWire == EntryFilter.HIDDEN.wire
    val isStarredLocked = route.filterWire == EntryFilter.STARRED.wire
    val isLocked = isHiddenLocked || isStarredLocked
    var activeFilter by rememberSaveable(route.feedId, route.group, route.filterWire) {
        val initial = when {
            isLocked -> EntryFilter.fromWire(route.filterWire)
            !route.filterWire.isNullOrBlank() -> EntryFilter.fromWire(route.filterWire)
            else -> slice.defaultFilter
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
    var expandedCollapsedIds by remember(activeFilter) { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val editorSheet = rememberAppSheetState()
    val actionSheet = rememberAppSheetState()

    val currentFeed = slice.currentFeed
    val screenTitle = currentFeed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) } ?: route.title
    val groupName = if (currentFeed == null && !isLocked) route.group?.takeIf { it.isNotBlank() } else null

    suspend fun loadPage(reset: Boolean) {
        if (reset) {
            errorText = null
            loadMoreError = null
            if (searchQuery.isBlank()) {
                val local = store.queryLocalTimelinePage(
                    filter = activeFilter,
                    feedId = route.feedId,
                    group = if (route.feedId == null) route.group else null,
                    label = selectedLabel,
                    limit = 30,
                    offset = 0,
                )
                val synced = store.isLocallySynced()
                if (synced || local.items.isNotEmpty()) {
                    entries = local.items
                    nextCursor = local.nextCursor?.let { "local:$it" }
                    hasMore = local.hasMore
                    loading = false
                    // 静默 SWR 校验服务端更深历史与最新游标；已有本地数据时不显示骨架屏或覆盖错误横幅
                    store.fetchTimelinePage(
                        filter = activeFilter,
                        feedId = route.feedId,
                        group = if (route.feedId == null) route.group else null,
                        label = selectedLabel,
                        query = "",
                        cursor = null,
                        limit = 30,
                    ).onSuccess { res ->
                        entries = res.items
                        nextCursor = res.nextCursor
                        hasMore = res.hasMore
                        errorText = null
                        loadMoreError = null
                    }
                    return
                }
            }
            loading = true
        } else {
            val curCursor = nextCursor
            if (!hasMore || loadingMore || curCursor.isNullOrBlank()) return
            loadingMore = true
            loadMoreError = null
            if (curCursor.startsWith("local:")) {
                val offset = curCursor.removePrefix("local:").toIntOrNull() ?: entries.size
                val localMore = store.queryLocalTimelinePage(
                    filter = activeFilter,
                    feedId = route.feedId,
                    group = if (route.feedId == null) route.group else null,
                    label = selectedLabel,
                    query = searchQuery,
                    limit = 30,
                    offset = offset,
                )
                val seen = entries.asSequence().map { it.id }.toHashSet()
                entries = entries + localMore.items.filter { seen.add(it.id) }
                nextCursor = localMore.nextCursor?.let { "local:$it" }
                hasMore = localMore.hasMore
                loadingMore = false
                return
            }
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

    LaunchedEffect(route.feedId, route.group, activeFilter, selectedLabel, searchQuery, slice.isReady) {
        if (slice.isReady) {
            loadPage(reset = true)
        }
    }

    LaunchedEffect(searchInput) {
        delay(350L)
        searchQuery = searchInput.trim()
    }

    val displayedEntries = remember(entries, slice.entryStateOverrides) {
        val overridden = entries.map { it.withStateOverride(slice.entryStateOverrides) }
        // 星标列表里取消星标后立即移除该条，不必等重新拉取。
        if (isStarredLocked) overridden.filter { it.starred } else overridden
    }

    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)

    val selectedFilterIdx = SCOPED_FILTERS.indexOf(activeFilter).coerceAtLeast(0)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = loading,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        hasMore = hasMore && errorText.isNullOrBlank() && displayedEntries.isNotEmpty(),
    )

    LoadMoreEffect(
        listState = listState,
        state = loadMoreState,
        onLoadMore = { scope.launch { loadPage(reset = false) } },
    )

    ViewportArticlePrefetchEffect(
        listState = listState,
        entries = displayedEntries,
        isReady = slice.isReady,
        store = store,
    )

    MiuixLazyScaffold(
        title = screenTitle,
        listState = listState,
        contentSpacing = 10.dp,
        navigationIcon = { MiuixBackButton() },
        actions = {
            val menuTint = DropdownDefaults.dropdownColors().contentColor
            fun item(text: String, icon: String, onClick: () -> Unit) = DropdownItem(
                text = text,
                icon = { _ -> AppIcon(icon, size = 18.dp, tint = menuTint) },
                onClick = onClick,
            )
            when {
                currentFeed != null -> {
                    val feedMenuItems = remember(currentFeed.id, screenTitle, menuTint) {
                        listOf(
                            item("编辑订阅源", "pencil") { editorSheet.show() },
                            item("刷新此订阅源", "refresh-cw") {
                                scope.launch {
                                    store.refreshSingleFeed(currentFeed.id, reloadGlobalTimeline = false)
                                        .onSuccess { res ->
                                            toast.show(screenTitle, subtitle = formatFeedRefreshResult(res))
                                            loadPage(reset = true)
                                        }
                                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                }
                            },
                            item("全部标为已读", "check-check") {
                                markAllReadWithUndo(
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                    feedId = currentFeed.id,
                                    onSuccess = { scope.launch { loadPage(reset = true) } },
                                    onUndone = { scope.launch { loadPage(reset = true) } },
                                )
                            },
                            item("为此源新建规则", "filter") { onCreateRuleForFeed(currentFeed.id) },
                            item("管理内容规则", "sliders-horizontal") { onOpenRules() },
                            item("删除订阅源", "trash-2") { confirmDeleteFeed = true },
                        )
                    }
                    WindowIconDropdownMenu(
                        entry = DropdownEntry(items = feedMenuItems),
                        modifier = Modifier.semantics { contentDescription = "订阅源操作" },
                    ) {
                        AppIcon("ellipsis", size = 19.dp)
                    }
                }

                groupName != null -> {
                    val groupMenuItems = remember(groupName, menuTint) {
                        listOf(
                            item("全部标为已读", "check-check") {
                                markAllReadWithUndo(
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                    group = groupName,
                                    onSuccess = { scope.launch { loadPage(reset = true) } },
                                    onUndone = { scope.launch { loadPage(reset = true) } },
                                )
                            },
                            item("为此分组新建规则", "filter") { onCreateRuleForGroup(groupName) },
                            item("管理内容规则", "sliders-horizontal") { onOpenRules() },
                        )
                    }
                    WindowIconDropdownMenu(
                        entry = DropdownEntry(items = groupMenuItems),
                        modifier = Modifier.semantics { contentDescription = "分组操作" },
                    ) {
                        AppIcon("ellipsis", size = 19.dp)
                    }
                }

                !isLocked && displayedEntries.any { !it.read } -> {
                    MiuixBarIconButton(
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
                        modifier = Modifier.semantics { contentDescription = "全部标为已读" },
                    ) {
                        AppIcon("check-check", size = 19.dp)
                    }
                }
            }
        },
        searchBar = {
            MiuixSearchField(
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
                AppSegmentedControl(
                    selectedIndex = selectedFilterIdx,
                    onSelect = { idx ->
                        activeFilter = SCOPED_FILTERS.getOrElse(idx) { EntryFilter.UNREAD }
                    },
                    items = SCOPED_FILTER_LABELS,
                    height = 34.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!selectedLabel.isNullOrBlank()) {
            miuixListSection(key = "label-filter") {
                row(key = "label-filter-row") {
                    MiuixListRow(
                        title = "标签筛选：$selectedLabel",
                        value = "清除",
                        onClick = { selectedLabel = null },
                    )
                }
            }
        }

        val errorBanner = errorText
        if (!errorBanner.isNullOrBlank()) {
            timelineErrorBanner(
                error = errorBanner,
                onRetry = { scope.launch { loadPage(reset = true) } },
            )
        }

        when {
            loading && displayedEntries.isEmpty() -> {
                item(key = "loading", contentType = "skeleton") {
                    TimelineLoadingSkeleton(showThumbnails = slice.showThumbnails)
                }
            }

            displayedEntries.isEmpty() && errorText.isNullOrBlank() -> {
                item(key = "empty") {
                    val emptyMsg = when {
                        searchQuery.isNotBlank() -> "换个关键词试试，或切换到「全部」。"
                        activeFilter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
                        activeFilter == EntryFilter.STARRED -> "右滑或阅读时点星标收藏喜欢的内容。"
                        else -> "当前筛选下没有文章，下拉可刷新。"
                    }
                    TimelineEmptyState(message = emptyMsg, slate = slate)
                }
            }

            displayedEntries.isEmpty() -> Unit

            else -> {
                timelineEntriesSection(
                    sectionKey = "scoped-entries",
                    entries = displayedEntries,
                    serverBase = slice.normalizedBase,
                    showThumbnails = slice.showThumbnails,
                    showHiddenReason = isHiddenLocked,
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
                    onLabelClick = { lbl ->
                        selectedLabel = if (selectedLabel == lbl) null else lbl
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
                    onLoadMore = { scope.launch { loadPage(reset = false) } },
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
