package cn.coppea.rssreader.feature.rss

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.MochiCompactSurface
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiPageMenuHost
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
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
    onCreateRuleForFeed: (Long) -> Unit = {},
    onCreateRuleForGroup: (String) -> Unit = {},
    onOpenRules: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var feedSearch by rememberSaveable { mutableStateOf("") }
    var editingFeed by remember { mutableStateOf<FeedDto?>(null) }
    var actionFeed by remember { mutableStateOf<FeedDto?>(null) }
    var actionGroup by remember { mutableStateOf<String?>(null) }
    var pendingDeleteFeed by remember { mutableStateOf<FeedDto?>(null) }
    var seedingSample by remember { mutableStateOf(false) }
    // 默认全展开；只记录被用户手动收起的分组（新建分组也会自动展开）。
    var collapsedGroups by remember { mutableStateOf(setOf<String>()) }
    val editorSheet = rememberSaveableMochiSheetState()
    val feedActionSheet = rememberSaveableMochiSheetState()
    val groupActionSheet = rememberSaveableMochiSheetState()
    val renameSheet = rememberSaveableMochiSheetState()
    var errorSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var renameTargetGroup by remember { mutableStateOf<String?>(null) }
    var renameGroupInput by remember { mutableStateOf("") }
    var renameGroupError by remember { mutableStateOf<String?>(null) }
    var renamingGroup by remember { mutableStateOf(false) }
    var dissolveTargetGroup by remember { mutableStateOf<String?>(null) }

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val red = appTone(AppTone.Red)
    val slate = appTone(AppTone.Slate)

    val regularFeeds = state.feeds
    val groupedFeeds = remember(regularFeeds) { groupFeedsForDisplay(regularFeeds) }

    val errorFeeds = remember(regularFeeds) {
        regularFeeds.filter { !it.lastError.isNullOrBlank() }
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

    fun openFeedActions(feed: FeedDto) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        actionFeed = feed
        feedActionSheet.show()
    }

    fun openGroupActions(groupName: String) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        actionGroup = groupName
        groupActionSheet.show()
    }

    fun buildFeedSwipeActions(feed: FeedDto, feedTitle: String): List<MochiSwipeAction> {
        val deleteAction = MochiSwipeAction(
            label = "删除",
            color = red,
            onClick = { pendingDeleteFeed = feed },
            icon = { tint -> MochiLucideIcon("trash-2", size = 18.dp, tint = tint) },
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
        val refreshAction = MochiSwipeAction(
            label = "刷新",
            color = blue,
            onClick = {
                scope.launch {
                    store.refreshSingleFeed(feed.id)
                        .onSuccess { res ->
                            toast.show(feedTitle, subtitle = formatFeedRefreshResult(res))
                        }
                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                }
            },
            icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
        )
        // 最危险的动作放最远：左滑先露出刷新，删除放最里侧。
        return listOf(refreshAction, editAction, deleteAction)
    }

    fun openRenameGroup(groupName: String) {
        renameTargetGroup = groupName
        renameGroupInput = groupName
        renameGroupError = null
        renamingGroup = false
        renameSheet.show()
    }

    fun submitRenameGroup() {
        val target = renameTargetGroup ?: return
        if (renamingGroup) return
        val next = renameGroupInput.trim()
        when {
            next.isEmpty() -> renameGroupError = "分组名称不能为空"
            next == target -> renameGroupError = "新名称与原分组相同"
            next == DEFAULT_FEED_GROUP -> renameGroupError = "「默认」是保留分组名，请换一个名称"
            groupFeedNames(state.feeds).any { it == next } -> renameGroupError = "已存在同名分组"
            else -> {
                renamingGroup = true
                renameGroupError = null
                scope.launch {
                    store.renameGroup(target, next)
                        .onSuccess { res ->
                            toast.show(
                                "已重命名分组",
                                subtitle = if (res.rulesFailed > 0) "${res.rulesFailed} 条分组规则未能同步更新" else null,
                            )
                            renameSheet.hide()
                        }
                        .onFailure { err ->
                            val msg = err.message ?: "重命名失败"
                            renameGroupError = msg
                            toast.show("重命名失败", subtitle = msg)
                        }
                    renamingGroup = false
                }
            }
        }
    }

    MochiPageMenuHost {
        MochiLazyCompactTitleScaffold(
            title = "订阅",
            listState = listState,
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
                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                }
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
                }
                return@MochiLazyCompactTitleScaffold
            }

            if (trimmedQuery.isEmpty()) {
                mochiListSection(key = "starred-entry") {
                    row(key = "starred-entry-row") {
                        MochiListRow(
                            title = "星标文章",
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leading = {
                                MochiListIconTile(containerColor = amber) {
                                    MochiLucideIcon("star", size = 16.dp)
                                }
                            },
                            chevron = true,
                            onClick = {
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(
                                        filterWire = EntryFilter.STARRED.wire,
                                        title = "星标文章",
                                    ),
                                )
                            },
                        )
                    }
                }

                if (errorFeeds.isNotEmpty()) {
                    // 顶部只做一行汇总，默认收起；展开后才列出异常源，避免与下方分组里的同一订阅源重复出现。
                    mochiListSection(key = "error-feeds") {
                        row(key = "error-feeds-summary") {
                            val errorChevron by animateFloatAsState(
                                targetValue = if (errorSectionExpanded) 90f else 0f,
                                label = "error-chevron",
                            )
                            MochiListRow(
                                title = "需要关注（${errorFeeds.size}）",
                                subtitle = if (errorSectionExpanded) "点此收起" else "有订阅源更新异常，点此展开",
                                leadingStyle = MochiListLeadingStyle.Tile,
                                leading = {
                                    MochiListIconTile(containerColor = red) {
                                        MochiLucideIcon("info", size = 16.dp)
                                    }
                                },
                                trailing = {
                                    MochiLucideIcon(
                                        name = "chevron-right",
                                        size = 16.dp,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.rotate(errorChevron),
                                    )
                                },
                                onClick = { errorSectionExpanded = !errorSectionExpanded },
                            )
                        }
                        if (errorSectionExpanded) {
                            rows(errorFeeds, key = { "err-${it.id}" }) { feed ->
                                val feedTitle = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                                MochiSwipeRow(
                                    actions = buildFeedSwipeActions(feed, feedTitle),
                                    fullSwipe = false,
                                ) {
                                    Box(
                                        modifier = Modifier.onLongPressOverlay("err-${feed.id}") {
                                            openFeedActions(feed)
                                        },
                                    ) {
                                        MochiListRow(
                                            title = feedTitle,
                                            subtitle = feed.lastError.orEmpty(),
                                            trailing = {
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
                }
            }

            if (filteredGroupedFeeds.isEmpty()) {
                item(key = "empty-feeds") {
                    MochiEmptyState(
                        title = if (trimmedQuery.isNotEmpty()) "未找到匹配的订阅源" else "暂无订阅源",
                        message = if (trimmedQuery.isNotEmpty()) {
                            "换个名称、域名或分组关键词试试。"
                        } else {
                            "点击右上角加号添加订阅，或在「设置」的「OPML 订阅迁移」里导入 OPML 文件。"
                        },
                        icon = { MochiLucideIcon("rss", size = 34.dp, tint = slate) },
                        action = if (trimmedQuery.isEmpty()) {
                            {
                                MochiButton(
                                    onClick = {
                                        if (seedingSample) return@MochiButton
                                        seedingSample = true
                                        scope.launch {
                                            try {
                                                store.seedDefaultFeeds()
                                                    .onSuccess { res ->
                                                        toast.show(
                                                            "示例源已导入",
                                                            subtitle = "新增 ${res.added} 个，跳过 ${res.skipped} 个",
                                                        )
                                                    }
                                                    .onFailure { toast.show("导入失败", subtitle = it.message) }
                                            } finally {
                                                seedingSample = false
                                            }
                                        }
                                    },
                                ) {
                                    Text(if (seedingSample) "正在导入示例源…" else "导入示例订阅源")
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.padding(top = 36.dp),
                    )
                }
            } else {
                filteredGroupedFeeds.forEach { (groupName, feeds) ->
                    val isExpanded = trimmedQuery.isNotEmpty() || groupName !in collapsedGroups
                    val groupUnread = feeds.sumOf { it.unreadCount }

                    mochiListSection(
                        key = "group-$groupName",
                        footer = if (groupName == filteredGroupedFeeds.keys.lastOrNull()) {
                            "左滑订阅源可刷新、编辑、删除；长按订阅源或分组、或点分组右侧菜单可查看更多操作。"
                        } else {
                            null
                        },
                    ) {
                        row(key = "hdr-$groupName") {
                            val chevronRotation by animateFloatAsState(
                                targetValue = if (isExpanded) 90f else 0f,
                                label = "folder-chevron",
                            )
                            Box(
                                modifier = Modifier.onLongPressOverlay("group-$groupName") {
                                    openGroupActions(groupName)
                                },
                            ) {
                                MochiListRow(
                                    title = groupName,
                                    subtitle = "${feeds.size} 个订阅源",
                                    modifier = Modifier.semantics {
                                        stateDescription = if (isExpanded) "已展开" else "已收起"
                                    },
                                    leadingStyle = MochiListLeadingStyle.Tile,
                                    leading = {
                                        MochiListIconTile(containerColor = blue) {
                                            MochiLucideIcon("folder", size = 16.dp)
                                        }
                                    },
                                    trailing = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (groupUnread > 0) {
                                                MochiListTrailingValue("$groupUnread 未读")
                                            }
                                            MochiCompactSurface(
                                                color = Color.Transparent,
                                                contentColor = cs.onSurfaceVariant,
                                                onClick = { openGroupActions(groupName) },
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .semantics { contentDescription = "分组操作" },
                                            ) {
                                                MochiLucideIcon("ellipsis", size = 18.dp, tint = cs.onSurfaceVariant)
                                            }
                                            MochiLucideIcon(
                                                name = "chevron-right",
                                                size = 16.dp,
                                                tint = cs.onSurfaceVariant,
                                                modifier = Modifier.rotate(chevronRotation),
                                            )
                                        }
                                    },
                                    onClick = {
                                        if (trimmedQuery.isEmpty()) {
                                            collapsedGroups = if (groupName in collapsedGroups) {
                                                collapsedGroups - groupName
                                            } else {
                                                collapsedGroups + groupName
                                            }
                                        }
                                    },
                                )
                            }
                        }

                        if (isExpanded) {
                            if (trimmedQuery.isEmpty()) {
                                row(key = "all-$groupName") {
                                    MochiListRow(
                                        title = "查看全部文章",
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
                                val subtitleText = when {
                                    !feed.lastError.isNullOrBlank() -> "错误：${feed.lastError}"
                                    !feed.enabled -> "已暂停定时更新"
                                    feed.lastFetchedAt != null -> "更新于 ${RssFormatters.relativeTime(feed.lastFetchedAt)}"
                                    else -> feed.url
                                }

                                MochiSwipeRow(
                                    actions = buildFeedSwipeActions(feed, feedTitle),
                                    fullSwipe = false,
                                ) {
                                    Box(
                                        modifier = Modifier.onLongPressOverlay(feed.id) {
                                            openFeedActions(feed)
                                        },
                                    ) {
                                        // 双行行（带 subtitle）的右侧内容统一走 trailing 才能相对整行垂直居中；
                                        // value / status 槽位会贴标题基线或副标题行。
                                        val hasError = !feed.lastError.isNullOrBlank()
                                        val trailingContent: (@Composable () -> Unit)? = if (hasError || feed.unreadCount > 0) {
                                            {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    if (hasError) {
                                                        MochiListStatusChip(
                                                            text = "异常",
                                                            containerColor = softTint(red),
                                                            contentColor = red,
                                                        )
                                                    }
                                                    if (feed.unreadCount > 0) {
                                                        MochiListTrailingValue("${feed.unreadCount} 未读")
                                                    }
                                                }
                                            }
                                        } else {
                                            null
                                        }
                                        MochiListRow(
                                            title = feedTitle,
                                            subtitle = subtitleText,
                                            trailing = trailingContent,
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
    }

    // Long-press action sheet for a feed
    MochiSheet(state = feedActionSheet) {
        val target = actionFeed
        val title = target?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) } ?: "订阅源操作"
        MochiSheetHeader(
            title = title,
            navigationIcon = {
                MochiBarIconButton(
                    onClick = { feedActionSheet.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            if (target != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(bottom = 18.dp),
                ) {
                    MochiListSection(header = "订阅操作") {
                        MochiListButton(
                            text = "编辑订阅源",
                            onClick = {
                                feedActionSheet.hide()
                                editingFeed = target
                                editorSheet.show()
                            },
                        )
                        MochiListButton(
                            text = "刷新此订阅源",
                            onClick = {
                                feedActionSheet.hide()
                                scope.launch {
                                    store.refreshSingleFeed(target.id)
                                        .onSuccess { res ->
                                            toast.show(title, subtitle = formatFeedRefreshResult(res))
                                        }
                                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                }
                            },
                        )
                        if (target.unreadCount > 0) {
                            MochiListButton(
                                text = "全部标为已读",
                                onClick = {
                                    feedActionSheet.hide()
                                    markAllReadWithUndo(
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                        feedId = target.id,
                                    )
                                },
                            )
                        }
                    }

                    MochiListSection(header = "内容规则") {
                        MochiListButton(
                            text = "为此源新建内容规则",
                            onClick = {
                                feedActionSheet.hide()
                                onCreateRuleForFeed(target.id)
                            },
                        )
                        MochiListButton(
                            text = "管理全部内容规则",
                            onClick = {
                                feedActionSheet.hide()
                                onOpenRules()
                            },
                        )
                    }

                    MochiListSection {
                        MochiListButton(
                            text = "删除此订阅源",
                            destructive = true,
                            centered = true,
                            onClick = {
                                feedActionSheet.hide()
                                pendingDeleteFeed = target
                            },
                        )
                    }
                }
            }
        }
    }

    // Long-press action sheet for a group folder
    MochiSheet(state = groupActionSheet) {
        val group = actionGroup
        MochiSheetHeader(
            title = if (!group.isNullOrBlank()) "分组「$group」" else "分组操作",
            navigationIcon = {
                MochiBarIconButton(
                    onClick = { groupActionSheet.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            if (!group.isNullOrBlank()) {
                val groupUnread = state.feeds
                    .filter { feedGroupKey(it) == group }
                    .sumOf { it.unreadCount }
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(bottom = 18.dp),
                ) {
                    MochiListSection(header = "分组操作") {
                        MochiListButton(
                            text = "查看全部文章",
                            onClick = {
                                groupActionSheet.hide()
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(group = group, title = group),
                                )
                            },
                        )
                        if (group != DEFAULT_FEED_GROUP) {
                            MochiListButton(
                                text = "重命名分组",
                                onClick = {
                                    groupActionSheet.hide()
                                    openRenameGroup(group)
                                },
                            )
                        }
                        if (groupUnread > 0) {
                            MochiListButton(
                                text = "分组全部标为已读",
                                onClick = {
                                    groupActionSheet.hide()
                                    markAllReadWithUndo(
                                        scope = scope,
                                        store = store,
                                        toast = toast,
                                        group = group,
                                    )
                                },
                            )
                        }
                        if (group != DEFAULT_FEED_GROUP) {
                            MochiListButton(
                                text = "解散分组",
                                onClick = {
                                    groupActionSheet.hide()
                                    dissolveTargetGroup = group
                                },
                            )
                        }
                    }

                    MochiListSection(header = "内容规则") {
                        MochiListButton(
                            text = "为此分组新建内容规则",
                            onClick = {
                                groupActionSheet.hide()
                                onCreateRuleForGroup(group)
                            },
                        )
                        MochiListButton(
                            text = "管理全部内容规则",
                            onClick = {
                                groupActionSheet.hide()
                                onOpenRules()
                            },
                        )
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
        onCreateRuleForFeed = onCreateRuleForFeed,
    )

    // 重命名分组面板
    MochiSheet(state = renameSheet) {
        val targetGroup = renameTargetGroup ?: ""
        MochiSheetHeader(
            title = "重命名分组",
            navigationIcon = {
                MochiBarIconButton(
                    onClick = { renameSheet.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
            actions = {
                val trimmed = renameGroupInput.trim()
                MochiBarButton(
                    text = if (renamingGroup) "保存中" else "保存",
                    onClick = { submitRenameGroup() },
                    enabled = !renamingGroup && trimmed.isNotEmpty() && trimmed != targetGroup,
                    navId = "feeds.rename.save",
                )
            },
        )
        MochiSheetContent {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                MochiListSection {
                    MochiListTextFieldRow(
                        label = "名称",
                        value = renameGroupInput,
                        onValueChange = {
                            renameGroupInput = it
                            renameGroupError = null
                        },
                        placeholder = "分组名称",
                        enabled = !renamingGroup,
                    )
                }
                if (!renameGroupError.isNullOrBlank()) {
                    MochiListSection {
                        MochiListRow(
                            title = "无法重命名",
                            subtitle = renameGroupError,
                            destructive = true,
                        )
                    }
                }
            }
        }
    }

    val dissolveGroup = dissolveTargetGroup
    MochiDialog(
        visible = dissolveGroup != null,
        onDismissRequest = { dissolveTargetGroup = null },
        title = "解散分组「${dissolveGroup.orEmpty()}」？",
        message = "该分组下的订阅源会移到「${DEFAULT_FEED_GROUP}」分组，订阅源和文章不会删除；分组专属的内容规则不会自动删除。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                dissolveTargetGroup = null
            },
            MochiDialogAction("解散", MochiDialogActionRole.Destructive) {
                val target = dissolveGroup
                if (target != null) {
                    scope.launch {
                        store.dissolveGroup(target)
                            .onSuccess { count ->
                                toast.show("已解散分组", subtitle = "已将 $count 个订阅源移到「${DEFAULT_FEED_GROUP}」")
                            }
                            .onFailure { err -> toast.show("解散失败", subtitle = err.message) }
                    }
                }
            },
        ),
    )

    ConfirmDeleteFeedDialog(
        visible = pendingDeleteFeed != null,
        feedDisplayName = pendingDeleteFeed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) }.orEmpty(),
        onDismiss = { pendingDeleteFeed = null },
        onConfirm = {
            val target = pendingDeleteFeed ?: return@ConfirmDeleteFeedDialog
            pendingDeleteFeed = null
            scope.launch {
                store.deleteFeed(target.id)
                    .onSuccess { toast.show("已删除订阅源") }
                    .onFailure { toast.show("删除失败", subtitle = it.message) }
            }
        },
    )
}
