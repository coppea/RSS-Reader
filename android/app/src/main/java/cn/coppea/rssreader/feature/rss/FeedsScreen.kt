package cn.coppea.rssreader.feature.rss

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarIconButton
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
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun FeedsScreen(
    store: RssStore,
    toast: MochiToastState,
    onOpenScopedTimeline: (AppRoute.ScopedTimeline) -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    var feedSearch by rememberSaveable { mutableStateOf("") }
    var confirmMarkAll by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var editingFeed by remember { mutableStateOf<FeedDto?>(null) }
    var initializedExpand by rememberSaveable { mutableStateOf(false) }
    var expandedGroups by remember { mutableStateOf(setOf<String>()) }
    val editorSheet = rememberSaveableMochiSheetState()

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val red = appTone(AppTone.Red)
    val slate = appTone(AppTone.Slate)

    val groupedFeeds = remember(state.feeds) {
        state.feeds
            .groupBy { it.groupName.trim().ifEmpty { "未分组" } }
            .toSortedMap()
    }

    val errorFeeds = remember(state.feeds) {
        state.feeds.filter { !it.lastError.isNullOrBlank() }
    }

    val trimmedQuery = feedSearch.trim()
    val filteredGroupedFeeds = remember(groupedFeeds, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            groupedFeeds
        } else {
            val q = trimmedQuery.lowercase()
            groupedFeeds.mapNotNull { (group, feeds) ->
                if (group.lowercase().contains(q)) {
                    group to feeds
                } else {
                    val matched = feeds.filter { f ->
                        f.title.lowercase().contains(q) || f.url.lowercase().contains(q)
                    }
                    if (matched.isNotEmpty()) group to matched else null
                }
            }.toMap(sortedMapOf())
        }
    }

    LaunchedEffect(groupedFeeds.keys, state.feeds.size) {
        if (!initializedExpand && groupedFeeds.isNotEmpty()) {
            expandedGroups = if (state.feeds.size <= 12 || groupedFeeds.size <= 2) {
                groupedFeeds.keys.toSet()
            } else {
                emptySet()
            }
            initializedExpand = true
        }
    }

    val menuItems = remember {
        persistentListOf(
            MochiItem(
                label = "全部展开",
                icon = { tint -> MochiLucideIcon("chevrons-down", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "全部收起",
                icon = { tint -> MochiLucideIcon("chevrons-up", size = 18.dp, tint = tint) },
            ),
            MochiItem(
                label = "全部标为已读",
                divider = true,
                icon = { tint -> MochiLucideIcon("check-check", size = 18.dp, tint = tint) },
            ),
        )
    }

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = "订阅",
            actions = {
                if (state.config.isReady) {
                    MochiBarIconButton(
                        onClick = {
                            editingFeed = null
                            editorSheet.show()
                        },
                        navId = "feeds.add",
                        contentKey = "add",
                        modifier = Modifier.semantics { contentDescription = "添加订阅源" },
                    ) {
                        MochiLucideIcon("plus", size = 19.dp)
                    }
                    MochiBarIconDropdown(
                        expanded = menuOpen,
                        onExpandedChange = { menuOpen = it },
                        items = menuItems,
                        onItemClick = { index ->
                            menuOpen = false
                            when (index) {
                                0 -> expandedGroups = groupedFeeds.keys.toSet()
                                1 -> expandedGroups = emptySet()
                                2 -> confirmMarkAll = true
                            }
                        },
                        navId = "feeds.more",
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
                        query = feedSearch,
                        onQueryChange = { feedSearch = it },
                        placeholder = "搜索订阅源或分组",
                    )
                }
            } else {
                null
            },
            onRefresh = if (state.config.isReady) {
                {
                    store.pullRefresh()
                        .onSuccess { added ->
                            toast.show(if (added > 0) "拉取到 $added 篇新文章" else "所有订阅已是最新")
                        }
                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                }
            } else {
                null
            },
        ) {
            if (!state.config.isReady) {
                item(key = "unconfigured") {
                    MochiEmptyState(
                        title = state.configError ?: "尚未连接 RSS 服务",
                        message = "配置服务器地址与 APP_TOKEN 后即可管理订阅源。",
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

            if (trimmedQuery.isEmpty()) {
                mochiListSection(key = "smart-views", header = "智能视图") {
                    row(key = "smart-unread") {
                        MochiListRow(
                            title = "全部未读",
                            value = if (state.unreadTotal > 0) "${state.unreadTotal}" else null,
                            chevron = true,
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leading = {
                                MochiListIconTile(containerColor = orange) {
                                    MochiLucideIcon("inbox", size = 16.dp)
                                }
                            },
                            onClick = {
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(filterWire = "unread", title = "全部未读"),
                                )
                            },
                        )
                    }
                    row(key = "smart-starred") {
                        MochiListRow(
                            title = "星标收藏",
                            chevron = true,
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leading = {
                                MochiListIconTile(containerColor = amber) {
                                    MochiLucideIcon("star", size = 16.dp)
                                }
                            },
                            onClick = {
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(filterWire = "starred", title = "星标收藏"),
                                )
                            },
                        )
                    }
                    row(key = "smart-hidden") {
                        MochiListRow(
                            title = "规则隐藏",
                            chevron = true,
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leading = {
                                MochiListIconTile(containerColor = slate) {
                                    MochiLucideIcon("eye-off", size = 16.dp)
                                }
                            },
                            onClick = {
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(filterWire = "hidden", title = "规则隐藏"),
                                )
                            },
                        )
                    }
                }

                if (errorFeeds.isNotEmpty()) {
                    mochiListSection(
                        key = "error-feeds",
                        header = "需要关注（${errorFeeds.size}）",
                    ) {
                        rows(errorFeeds, key = { "err-${it.id}" }) { feed ->
                            val feedTitle = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                            val refreshAction = MochiSwipeAction(
                                label = "刷新",
                                color = blue,
                                onClick = {
                                    scope.launch {
                                        store.refreshSingleFeed(feed.id)
                                            .onSuccess { res ->
                                                val msg = when (res.status) {
                                                    "error" -> res.error ?: "刷新失败"
                                                    "not_modified" -> "暂无更新"
                                                    else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
                                                }
                                                toast.show(feedTitle, subtitle = msg)
                                            }
                                            .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                    }
                                },
                                icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
                            )
                            val editAction = MochiSwipeAction(
                                label = "编辑",
                                color = amber,
                                onClick = {
                                    editingFeed = feed
                                    editorSheet.show()
                                },
                                icon = { tint -> MochiLucideIcon("pencil", size = 18.dp, tint = tint) },
                            )
                            MochiSwipeRow(actions = listOf(editAction, refreshAction)) {
                                MochiListRow(
                                    title = feedTitle,
                                    subtitle = "错误：${feed.lastError.orEmpty()}",
                                    status = {
                                        MochiListStatusChip(
                                            text = "异常",
                                            containerColor = softTint(red),
                                            contentColor = red,
                                        )
                                    },
                                    chevron = true,
                                    onClick = {
                                        onOpenScopedTimeline(
                                            AppRoute.ScopedTimeline(feedId = feed.id, title = feedTitle),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (filteredGroupedFeeds.isEmpty()) {
                item(key = "empty-feeds") {
                    MochiEmptyState(
                        title = if (trimmedQuery.isNotEmpty()) "未找到匹配的订阅源" else "暂无订阅源",
                        message = if (trimmedQuery.isNotEmpty()) {
                            "换个名称、域名或分组关键词试试。"
                        } else {
                            "点击右上角加号添加订阅，或在「设置」的「数据与存储」中导入 OPML 文件。"
                        },
                        icon = { MochiLucideIcon("rss", size = 34.dp, tint = slate) },
                        modifier = Modifier.padding(top = 36.dp),
                    )
                }
            } else {
                filteredGroupedFeeds.forEach { (groupName, feeds) ->
                    val isExpanded = trimmedQuery.isNotEmpty() || groupName in expandedGroups
                    val groupUnread = feeds.sumOf { it.unreadCount }

                    mochiListSection(
                        key = "group-$groupName",
                        footer = if (groupName == filteredGroupedFeeds.lastKey()) {
                            "左滑订阅源可刷新或编辑备注、分组与代理开关；OPML 导入与导出位于「设置」→「数据与存储」。"
                        } else {
                            null
                        },
                    ) {
                        row(key = "hdr-$groupName") {
                            val chevronRotation by animateFloatAsState(
                                targetValue = if (isExpanded) 90f else 0f,
                                label = "folder-chevron",
                            )
                            MochiListRow(
                                title = groupName,
                                subtitle = "${feeds.size} 个订阅源",
                                value = if (groupUnread > 0) "$groupUnread" else null,
                                leadingStyle = MochiListLeadingStyle.Tile,
                                leading = {
                                    MochiListIconTile(containerColor = blue) {
                                        MochiLucideIcon("folder", size = 16.dp)
                                    }
                                },
                                trailing = {
                                    MochiLucideIcon(
                                        name = "chevron-right",
                                        size = 16.dp,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.rotate(chevronRotation),
                                    )
                                },
                                onClick = {
                                    if (trimmedQuery.isEmpty()) {
                                        expandedGroups = if (groupName in expandedGroups) {
                                            expandedGroups - groupName
                                        } else {
                                            expandedGroups + groupName
                                        }
                                    }
                                },
                            )
                        }

                        if (isExpanded) {
                            if (trimmedQuery.isEmpty()) {
                                row(key = "all-$groupName") {
                                    MochiListRow(
                                        title = "查看全部「$groupName」文章",
                                        value = if (groupUnread > 0) "$groupUnread 未读" else null,
                                        chevron = true,
                                        leadingStyle = MochiListLeadingStyle.Symbol,
                                        leading = {
                                            MochiLucideIcon("layers", size = 17.dp)
                                        },
                                        onClick = {
                                            onOpenScopedTimeline(
                                                AppRoute.ScopedTimeline(group = groupName, title = groupName),
                                            )
                                        },
                                    )
                                }
                            }

                            rows(feeds, key = { it.id }) { feed ->
                                val feedTitle = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                                val refreshAction = MochiSwipeAction(
                                    label = "刷新",
                                    color = blue,
                                    onClick = {
                                        scope.launch {
                                            store.refreshSingleFeed(feed.id)
                                                .onSuccess { res ->
                                                    val msg = when (res.status) {
                                                        "error" -> res.error ?: "刷新失败"
                                                        "not_modified" -> "暂无更新"
                                                        else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
                                                    }
                                                    toast.show(feedTitle, subtitle = msg)
                                                }
                                                .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                        }
                                    },
                                    icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
                                )
                                val editAction = MochiSwipeAction(
                                    label = "编辑",
                                    color = amber,
                                    onClick = {
                                        editingFeed = feed
                                        editorSheet.show()
                                    },
                                    icon = { tint -> MochiLucideIcon("pencil", size = 18.dp, tint = tint) },
                                )

                                val subtitleText = when {
                                    !feed.lastError.isNullOrBlank() -> "错误：${feed.lastError}"
                                    !feed.enabled -> "已暂停定时更新"
                                    feed.lastFetchedAt != null -> "更新于 ${RssFormatters.relativeTime(feed.lastFetchedAt)}"
                                    else -> feed.url
                                }

                                MochiSwipeRow(actions = listOf(editAction, refreshAction)) {
                                    MochiListRow(
                                        title = feedTitle,
                                        subtitle = subtitleText,
                                        status = when {
                                            !feed.lastError.isNullOrBlank() -> {
                                                {
                                                    MochiListStatusChip(
                                                        text = "异常",
                                                        containerColor = softTint(red),
                                                        contentColor = red,
                                                    )
                                                }
                                            }
                                            feed.unreadCount > 0 -> {
                                                {
                                                    MochiListStatusChip(
                                                        text = "${feed.unreadCount}",
                                                        containerColor = softTint(orange),
                                                        contentColor = orange,
                                                    )
                                                }
                                            }
                                            else -> null
                                        },
                                        chevron = true,
                                        onClick = {
                                            onOpenScopedTimeline(
                                                AppRoute.ScopedTimeline(feedId = feed.id, title = feedTitle),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    FeedEditorSheet(
        state = editorSheet,
        editingFeed = editingFeed,
        store = store,
        toast = toast,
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
