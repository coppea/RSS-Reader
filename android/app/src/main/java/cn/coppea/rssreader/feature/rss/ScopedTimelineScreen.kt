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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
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
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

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
    var confirmMarkAll by remember { mutableStateOf(false) }
    var expandedCollapsedIds by remember(activeFilter) { mutableStateOf(setOf<Long>()) }

    suspend fun loadPage(reset: Boolean) {
        if (reset) {
            loading = true
            errorText = null
        } else {
            if (!hasMore || loadingMore || nextCursor.isNullOrBlank()) return
            loadingMore = true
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
        }.onFailure { err ->
            if (reset) errorText = err.message ?: "加载失败"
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
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val selectedFilterIdx = SCOPED_FILTERS.indexOf(activeFilter).coerceAtLeast(0)

    MochiLazyCompactTitleScaffold(
        title = route.title,
        navigationIcon = { MochiBackButton(history = backTitle) },
        actions = {
            if (!isHiddenLocked && displayedEntries.any { !it.read }) {
                MochiBarIconButton(
                    onClick = { confirmMarkAll = true },
                    navId = "scoped.markall",
                    contentKey = "markall",
                    modifier = Modifier.semantics { contentDescription = "全部标为已读" },
                ) {
                    MochiLucideIcon("check-check", size = 19.dp)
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
            store.refreshScope(route.feedId)
                .onSuccess { added ->
                    toast.show(if (added > 0) "拉取到 $added 篇新文章" else "已是最新")
                }
                .onFailure { err ->
                    toast.show("刷新失败", subtitle = err.message)
                }
            loadPage(reset = true)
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
                        activeFilter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
                        activeFilter == EntryFilter.STARRED -> "左滑或阅读时点星标收藏喜欢的内容。"
                        else -> "当前筛选下没有文章，下拉可刷新。"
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
                    key = "scoped-entries",
                    footer = "左滑快捷已读或收藏，下拉刷新。",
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

                        val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
                        MochiSwipeRow(actions = listOf(starAction, readAction)) {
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

                    if (hasMore) {
                        row(key = "load-more") {
                            LaunchedEffect(entries.size, hasMore, loadingMore) {
                                if (!loadingMore) {
                                    loadPage(reset = false)
                                }
                            }
                            if (loadingMore) {
                                MochiListRow(title = "加载更多…", loading = true)
                            } else {
                                MochiListButton(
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

    MochiDialog(
        visible = confirmMarkAll,
        onDismissRequest = { confirmMarkAll = false },
        title = "全部标为已读？",
        message = when {
            route.feedId != null -> "将「${route.title}」的未读文章全部标为已读。"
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
