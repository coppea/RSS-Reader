package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.core.ui.CustomTabsHelper
import cn.coppea.rssreader.core.ui.QuickRightSwipeContainer
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import cn.coppea.rssreader.core.ui.rememberScrollReadTracker
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiBarIconDropdown
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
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
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiSwipeAction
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
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val clipboardHelper = remember(context) { ClipboardHelper(context) }

    val isHiddenLocked = route.filterWire == EntryFilter.HIDDEN.wire
    var activeFilter by rememberSaveable(route.feedId, route.group, route.filterWire) {
        val initial = when {
            isHiddenLocked -> EntryFilter.HIDDEN
            !route.filterWire.isNullOrBlank() -> EntryFilter.fromWire(route.filterWire)
            else -> state.prefs.defaultFilter
        }
        mutableStateOf(if (!isHiddenLocked && initial == EntryFilter.HIDDEN) EntryFilter.UNREAD else initial)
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
    var confirmMarkAll by remember { mutableStateOf(false) }
    var confirmDeleteFeed by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var expandedCollapsedIds by remember(activeFilter) { mutableStateOf(setOf<Long>()) }
    var actionEntry by remember { mutableStateOf<EntrySummaryDto?>(null) }
    val editorSheet = rememberSaveableMochiSheetState()
    val actionSheet = rememberSaveableMochiSheetState()

    val currentFeed = route.feedId?.let { id -> state.feeds.firstOrNull { it.id == id } }
    val isReadLater = currentFeed?.url == READ_LATER_FEED_URL
    val screenTitle = currentFeed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) } ?: route.title
    val groupName = if (currentFeed == null && !isHiddenLocked) route.group?.takeIf { it.isNotBlank() } else null

    val topThresholdPx = remember(density) { with(density) { 104.dp.toPx() } }
    val scrollReadTracker = rememberScrollReadTracker(
        resetKey = Triple(activeFilter, selectedLabel, searchQuery),
        onMarkReadBatch = { ids ->
            if (state.prefs.markReadOnScroll && !isHiddenLocked && ids.isNotEmpty()) {
                scope.launch {
                    store.batchSetEntryState(ids, read = true)
                }
            }
        },
    )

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
        entries.map { it.withStateOverride(state.entryStateOverrides) }
    }

    val cs = MochiTheme.colorScheme
    val isDark = cs.isDark
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val selectedFilterIdx = SCOPED_FILTERS.indexOf(activeFilter).coerceAtLeast(0)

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

    val readLaterMenuItems = remember {
        persistentListOf(
            MochiItem(
                label = "全部标为已读",
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "为此列表新建规则",
                divider = true,
                icon = { tint -> MochiLucideIcon("filter", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "管理内容规则",
                icon = { tint -> MochiLucideIcon("sliders-horizontal", size = 18.dp, tint = tint) },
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

    fun triggerRightSwipe(entry: EntrySummaryDto) {
        when (state.prefs.rightSwipeAction) {
            SwipeGestureAction.TOGGLE_READ -> {
                val targetRead = !entry.read
                scope.launch {
                    store.setEntryState(entry.id, read = targetRead)
                        .onSuccess { toast.show(if (targetRead) "已标为已读" else "已标为未读") }
                        .onFailure { toast.show("更新失败", subtitle = it.message) }
                }
            }
            SwipeGestureAction.TOGGLE_STAR -> {
                val targetStar = !entry.starred
                scope.launch {
                    store.setEntryState(entry.id, starred = targetStar)
                        .onSuccess { toast.show(if (targetStar) "已加入星标" else "已取消星标") }
                        .onFailure { toast.show("更新失败", subtitle = it.message) }
                }
            }
            SwipeGestureAction.OPEN_BROWSER -> {
                if (entry.url.isNotBlank()) {
                    val ok = CustomTabsHelper.openUrl(context, entry.url, isDark, useCustomTabs = true)
                    if (!ok) {
                        clipboardHelper.copy("rss_url", entry.url)
                        toast.show("未能打开浏览器，已复制链接")
                    }
                }
            }
            SwipeGestureAction.NONE -> Unit
        }
    }

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = screenTitle,
            navigationIcon = { MochiBackButton(history = backTitle) },
            actions = {
                when {
                    currentFeed != null && isReadLater -> {
                        MochiBarIconDropdown(
                            expanded = menuOpen,
                            onExpandedChange = { menuOpen = it },
                            items = readLaterMenuItems,
                            onItemClick = { index ->
                                menuOpen = false
                                when (index) {
                                    0 -> confirmMarkAll = true
                                    1 -> onCreateRuleForFeed(currentFeed.id)
                                    2 -> onOpenRules()
                                }
                            },
                            navId = "scoped.readlater.menu",
                            contentKey = "readlater-menu",
                            modifier = Modifier.semantics { contentDescription = "稍后阅读操作" },
                        ) {
                            MochiLucideIcon("ellipsis", size = 19.dp)
                        }
                    }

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
                                        store.refreshSingleFeed(currentFeed.id)
                                            .onSuccess { res ->
                                                val msg = when (res.status) {
                                                    "error" -> res.error ?: "刷新失败"
                                                    "not_modified" -> "暂无更新"
                                                    else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
                                                }
                                                toast.show(screenTitle, subtitle = msg)
                                                loadPage(reset = true)
                                            }
                                            .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                    }
                                    2 -> confirmMarkAll = true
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
                                    0 -> confirmMarkAll = true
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

                    !isHiddenLocked && displayedEntries.any { !it.read } -> {
                        MochiBarIconButton(
                            onClick = { confirmMarkAll = true },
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
                if (isReadLater) {
                    store.flushPendingMutations()
                    store.reloadFeeds()
                    loadPage(reset = true)
                } else {
                    store.refreshScope(route.feedId)
                        .onSuccess { added ->
                            toast.show(if (added > 0) "拉取到 $added 篇新文章" else "已是最新")
                        }
                        .onFailure { err ->
                            toast.show("刷新失败", subtitle = err.message)
                        }
                    loadPage(reset = true)
                }
            },
        ) {
            if (!isHiddenLocked) {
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
                item(key = "error-banner") {
                    Text(
                        text = errorText.orEmpty(),
                        style = MochiTheme.textStyles.footnote,
                        color = cs.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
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
                            isReadLater -> "在其他 App 中点击「分享 → RSS 阅读器」即可将任意网页存到这里。"
                            activeFilter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
                            activeFilter == EntryFilter.STARRED -> "左滑或阅读时点星标收藏喜欢的内容。"
                            else -> "当前筛选下没有文章，下拉可刷新。"
                        }
                        MochiEmptyState(
                            title = "暂无文章",
                            message = emptyMsg,
                            icon = {
                                MochiLucideIcon(
                                    name = if (isReadLater) "bookmark" else "inbox",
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
                        footer = "右滑快速处理，左滑更多操作，长按弹出批量菜单。",
                    ) {
                        rows(displayedEntries, key = { it.id }) { entry ->
                            val readAction = MochiSwipeAction(
                                label = if (entry.read) "未读" else "已读",
                                color = if (entry.read) slate else blue,
                                onClick = {
                                    scope.launch {
                                        store.setEntryState(entry.id, read = !entry.read)
                                            .onFailure { toast.show("更新失败", subtitle = it.message) }
                                    }
                                },
                                icon = { tint ->
                                    MochiLucideIcon(
                                        name = if (entry.read) "mail" else "check",
                                        size = 18.dp,
                                        tint = tint,
                                    )
                                },
                            )
                            val starAction = MochiSwipeAction(
                                label = if (entry.starred) "取消" else "星标",
                                color = amber,
                                onClick = {
                                    scope.launch {
                                        store.setEntryState(entry.id, starred = !entry.starred)
                                            .onFailure { toast.show("更新失败", subtitle = it.message) }
                                    }
                                },
                                icon = { tint ->
                                    MochiLucideIcon("star", size = 18.dp, tint = tint)
                                },
                            )

                            val rightVisual = resolveRightSwipeVisual(
                                action = state.prefs.rightSwipeAction,
                                entry = entry,
                                blue = blue,
                                slate = slate,
                                amber = amber,
                                purple = purple,
                            )
                            val rightEnabled = state.prefs.rightSwipeAction != SwipeGestureAction.NONE &&
                                (state.prefs.rightSwipeAction != SwipeGestureAction.OPEN_BROWSER || entry.url.isNotBlank())

                            val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
                            MochiSwipeRow(actions = listOf(starAction, readAction)) {
                                QuickRightSwipeContainer(
                                    enabled = rightEnabled,
                                    label = rightVisual.label,
                                    iconName = rightVisual.iconName,
                                    tint = rightVisual.tint,
                                    onTriggered = { triggerRightSwipe(entry) },
                                    modifier = Modifier
                                        .onGloballyPositioned { coords ->
                                            if (state.prefs.markReadOnScroll && !isHiddenLocked && !isCollapsed) {
                                                val topY = coords.positionInRoot().y
                                                val bottomY = topY + coords.size.height
                                                scrollReadTracker.onRowPositioned(
                                                    entryId = entry.id,
                                                    unread = !entry.read,
                                                    topY = topY,
                                                    bottomY = bottomY,
                                                    topThresholdPx = topThresholdPx,
                                                )
                                            }
                                        }
                                        .onLongPressOverlay(entry.id) {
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

                        if (hasMore) {
                            row(key = "load-more") {
                                LaunchedEffect(entries.size, hasMore, loadingMore, loadMoreError) {
                                    if (!loadingMore && loadMoreError == null) {
                                        loadPage(reset = false)
                                    }
                                }
                                when {
                                    loadingMore -> MochiListRow(title = "加载更多…", loading = true)
                                    !loadMoreError.isNullOrBlank() -> MochiListRow(
                                        title = "加载更多失败，点此重试",
                                        subtitle = loadMoreError,
                                        onClick = { scope.launch { loadPage(reset = false) } },
                                    )
                                    else -> MochiListButton(
                                        text = "加载更多",
                                        centered = true,
                                        onClick = { scope.launch { loadPage(reset = false) } },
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
    val targetIdx = targetEntry?.let { t -> displayedEntries.indexOfFirst { it.id == t.id } } ?: -1

    EntryQuickActionSheet(
        state = actionSheet,
        entry = targetEntry,
        showBatchRead = targetIdx >= 0,
        onToggleRead = { e ->
            scope.launch {
                store.setEntryState(e.id, read = !e.read)
                    .onSuccess { toast.show(if (!e.read) "已标为已读" else "已标为未读") }
                    .onFailure { toast.show("更新失败", subtitle = it.message) }
            }
        },
        onToggleStar = { e ->
            scope.launch {
                store.setEntryState(e.id, starred = !e.starred)
                    .onSuccess { toast.show(if (!e.starred) "已加入星标" else "已取消星标") }
                    .onFailure { toast.show("更新失败", subtitle = it.message) }
            }
        },
        onMarkAboveRead = { e ->
            val idx = displayedEntries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = displayedEntries.subList(0, idx + 1).filter { !it.read }.map { it.id }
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
            val idx = displayedEntries.indexOfFirst { it.id == e.id }
            if (idx >= 0) {
                val ids = displayedEntries.subList(idx, displayedEntries.size).filter { !it.read }.map { it.id }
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
        onCopyLink = { e ->
            clipboardHelper.copy("rss_url", e.url)
            toast.show("已复制原文链接")
        },
    )

    if (currentFeed != null && !isReadLater) {
        FeedEditorSheet(
            state = editorSheet,
            editingFeed = currentFeed,
            store = store,
            toast = toast,
            onCreateRuleForFeed = onCreateRuleForFeed,
            onDeleted = onFeedDeleted,
        )

        MochiDialog(
            visible = confirmDeleteFeed,
            onDismissRequest = { confirmDeleteFeed = false },
            title = "删除「$screenTitle」？",
            message = "该订阅源及其关联文章都会从服务端删除，无法恢复。",
            actions = persistentListOf(
                MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                    confirmDeleteFeed = false
                },
                MochiDialogAction("删除", MochiDialogActionRole.Destructive) {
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
            ),
        )
    }

    MochiDialog(
        visible = confirmMarkAll,
        onDismissRequest = { confirmMarkAll = false },
        title = "全部标为已读？",
        message = when {
            route.feedId != null -> "将「$screenTitle」的未读文章全部标为已读。"
            !route.group.isNullOrBlank() -> "将分组「${route.group}」下的未读文章全部标为已读。"
            else -> "将所有订阅源的未读文章全部标为已读。"
        },
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmMarkAll = false
            },
            MochiDialogAction("确认", MochiDialogActionRole.Destructive) {
                confirmMarkAll = false
                scope.launch {
                    store.markAllRead(feedId = route.feedId, group = if (route.feedId == null) route.group else null)
                        .onSuccess { count ->
                            toast.show("已标读 $count 篇文章")
                            loadPage(reset = true)
                        }
                        .onFailure { toast.show("操作失败", subtitle = it.message) }
                }
            },
        ),
    )
}
