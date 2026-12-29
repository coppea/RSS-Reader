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
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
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
    onOpenHidden: () -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var searchInput by rememberSaveable { mutableStateOf(state.searchQuery) }
    var confirmMarkAll by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var expandedCollapsedIds by remember(state.filter) { mutableStateOf(setOf<Long>()) }

    LaunchedEffect(state.config.normalizedBase, state.config.apiToken) {
        if (state.config.isReady) {
            store.loadInitial(forceFeeds = true)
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

    val menuItems = remember {
        persistentListOf(
            MochiItem(
                label = "全部标为已读",
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "查看规则隐藏",
                icon = { tint -> MochiLucideIcon("eye-off", size = 18.dp, tint = tint) },
            ),
        )
    }

    val selectedFilterIdx = PRIMARY_FILTERS.indexOf(state.filter).coerceAtLeast(0)

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = "阅读",
            actions = {
                if (state.config.isReady) {
                    MochiBarIconDropdown(
                        expanded = menuOpen,
                        onExpandedChange = { menuOpen = it },
                        items = menuItems,
                        onItemClick = { index ->
                            menuOpen = false
                            when (index) {
                                0 -> confirmMarkAll = true
                                1 -> onOpenHidden()
                            }
                        },
                        navId = "timeline.more",
                        contentKey = "more",
                        modifier = Modifier.semantics { contentDescription = "更多操作" },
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

            item(key = "filter-segment") {
                MochiSegmentedControl(
                    selectedIndex = selectedFilterIdx,
                    onSelect = { idx ->
                        val target = PRIMARY_FILTERS.getOrElse(idx) { EntryFilter.UNREAD }
                        scope.launch { store.selectFilter(target) }
                    },
                    items = PRIMARY_FILTER_LABELS,
                    behavior = MochiSegmentedDefaults.behavior(height = 34.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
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
                        footer = "左滑快捷已读或收藏，下拉同步最新文章。",
                    ) {
                        rows(state.entries, key = { it.id }) { entry ->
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

                        if (state.hasMore) {
                            row(key = "load-more") {
                                LaunchedEffect(state.entries.size, state.hasMore, state.loadingMore) {
                                    if (!state.loadingMore) {
                                        store.loadMore()
                                    }
                                }
                                if (state.loadingMore) {
                                    MochiListRow(title = "加载更多…", loading = true)
                                } else {
                                    MochiListButton(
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
