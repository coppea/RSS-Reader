package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.AppCapsuleSurface
import cn.coppea.rssreader.core.ui.AppEmptyState
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSwipeAction
import cn.coppea.rssreader.core.ui.AppSwipeRow
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixButton
import cn.coppea.rssreader.core.ui.MiuixDisclosureArrow
import cn.coppea.rssreader.core.ui.MiuixLazyScaffold
import cn.coppea.rssreader.core.ui.MiuixListIconTile
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListStatusChip
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.appRoundedShape
import cn.coppea.rssreader.core.ui.miuixListSection
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import cn.coppea.rssreader.core.ui.rememberAppSheetState
import cn.coppea.rssreader.core.ui.rows
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.menu.WindowIconDropdownMenu
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
private data class FeedsScreenSlice(
    val isReady: Boolean,
    val serverBase: String,
    val initialConfigLoading: Boolean,
    val configError: String?,
    val feeds: List<FeedDto>,
    val enabledRulesCount: Int?,
)

private val FeedSwipeActionWidth = 64.dp
private val FeedSwipeActionShape = appRoundedShape(14.dp)

@Composable
fun FeedsScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: AppToastState,
    onOpenScopedTimeline: (AppRoute.ScopedTimeline) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenServerSettings: () -> Unit,
    onCreateRuleForFeed: (Long) -> Unit = {},
    onCreateRuleForGroup: (String) -> Unit = {},
    onOpenRules: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val initialSlice = remember(store) {
        val s = store.state.value
        FeedsScreenSlice(
            isReady = s.config.isReady,
            serverBase = s.config.normalizedBase,
            initialConfigLoading = s.initialConfigLoading,
            configError = s.configError,
            feeds = s.feeds,
            enabledRulesCount = s.enabledRulesCount,
        )
    }
    val slice by remember(store) {
        store.state
            .map { s ->
                FeedsScreenSlice(
                    isReady = s.config.isReady,
                    serverBase = s.config.normalizedBase,
                    initialConfigLoading = s.initialConfigLoading,
                    configError = s.configError,
                    feeds = s.feeds,
                    enabledRulesCount = s.enabledRulesCount,
                )
            }
            .distinctUntilChanged()
    }.collectAsState(initial = initialSlice)

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var editingFeed by remember { mutableStateOf<FeedDto?>(null) }
    var actionFeed by remember { mutableStateOf<FeedDto?>(null) }
    var actionGroup by remember { mutableStateOf<FeedGroupSectionModel?>(null) }
    var pendingDeleteFeed by remember { mutableStateOf<FeedDto?>(null) }
    var seedingSample by remember { mutableStateOf(false) }
    // 默认全展开；只记录被用户手动收起的分组（跨重建保持）。
    var collapsedGroups by rememberSaveable(
        stateSaver = listSaver(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<String>()) }
    var errorSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var renameTargetGroup by remember { mutableStateOf<String?>(null) }
    var dissolveTargetGroup by remember { mutableStateOf<String?>(null) }

    val editorSheet = rememberAppSheetState()
    val feedActionSheet = rememberAppSheetState()
    val groupActionSheet = rememberAppSheetState()
    val renameSheet = rememberAppSheetState()

    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val red = appTone(AppTone.Red)
    val slate = appTone(AppTone.Slate)

    val displayModel = remember(slice.feeds, slice.serverBase) {
        buildFeedsDisplayModel(slice.feeds, slice.serverBase)
    }
    val existingGroupNames = remember(displayModel.groups) {
        displayModel.groups.map { it.name }
    }

    fun openFeedActions(feed: FeedDto) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        actionFeed = feed
        feedActionSheet.show()
    }

    fun openGroupActions(group: FeedGroupSectionModel) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        actionGroup = group
        groupActionSheet.show()
    }

    fun openRenameGroup(groupName: String) {
        renameTargetGroup = groupName
        renameSheet.show()
    }

    fun openEditFeed(feed: FeedDto) {
        editingFeed = feed
        editorSheet.show()
    }

    MiuixLazyScaffold(
        title = "订阅",
        listState = listState,
        contentSpacing = 12.dp,
        actions = {
            if (slice.isReady) {
                MiuixBarIconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.semantics { contentDescription = "搜索文章" },
                ) {
                    AppIcon("search", size = 19.dp)
                }
                MiuixBarIconButton(
                    onClick = {
                        editingFeed = null
                        editorSheet.show()
                    },
                    modifier = Modifier.semantics { contentDescription = "添加订阅源" },
                ) {
                    AppIcon("plus", size = 19.dp)
                }
            }
        },
        onRefresh = if (slice.isReady) {
            {
                store.pullRefresh()
                    .onFailure { toast.show("刷新失败", subtitle = it.message) }
            }
        } else {
            null
        },
    ) {
        if (!slice.isReady) {
            if (slice.initialConfigLoading) {
                item(key = "config-loading", contentType = "skeleton") {
                    FeedsLoadingSkeleton()
                }
            } else {
                item(key = "unconfigured", contentType = "empty") {
                    AppEmptyState(
                        title = slice.configError ?: "尚未连接 RSS 服务",
                        message = "配置服务器地址与 APP_TOKEN 后即可管理订阅源。",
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

        item(key = "quick-actions", contentType = "quick-actions") {
            FeedsQuickActionRow(
                enabledRulesCount = slice.enabledRulesCount,
                amber = amber,
                onOpenStarred = {
                    onOpenScopedTimeline(
                        AppRoute.ScopedTimeline(
                            filterWire = EntryFilter.STARRED.wire,
                            title = "星标文章",
                        ),
                    )
                },
                onOpenRules = onOpenRules,
            )
        }

        if (displayModel.errorFeeds.isNotEmpty()) {
            // 顶部仅一行汇总，默认收起；展开后列出异常源。
            miuixListSection(key = "error-feeds") {
                row(key = "error-feeds-summary", contentType = "error-summary") {
                    MiuixListRow(
                        title = "需要关注（${displayModel.errorFeeds.size}）",
                        subtitle = if (errorSectionExpanded) "点此收起" else "有订阅源更新异常，点此展开",
                        leading = {
                            MiuixListIconTile(
                                containerColor = softTint(red),
                                contentColor = red,
                                size = 32.dp,
                                cornerRadius = 9.dp,
                            ) {
                                AppIcon("circle-alert", size = 17.dp, tint = red)
                            }
                        },
                        trailing = {
                            MiuixDisclosureArrow(expanded = errorSectionExpanded)
                        },
                        onClick = { errorSectionExpanded = !errorSectionExpanded },
                    )
                }
                if (errorSectionExpanded) {
                    rows(
                        items = displayModel.errorFeeds,
                        key = { "err-${it.feed.id}" },
                        contentType = { "error-feed-row" },
                    ) { rowModel ->
                        FeedListItemRow(
                            rowModel = rowModel,
                            subtitleOverride = rowModel.feed.lastError.orEmpty(),
                            showUnread = false,
                            imageLoader = imageLoader,
                            store = store,
                            scope = scope,
                            toast = toast,
                            blue = blue,
                            amber = amber,
                            red = red,
                            onOpenFeed = {
                                onOpenScopedTimeline(
                                    AppRoute.ScopedTimeline(
                                        feedId = rowModel.feed.id,
                                        title = rowModel.displayTitle,
                                    ),
                                )
                            },
                            onEdit = { openEditFeed(rowModel.feed) },
                            onDelete = { pendingDeleteFeed = rowModel.feed },
                            onLongPress = { openFeedActions(rowModel.feed) },
                        )
                    }
                }
            }
        }

        if (displayModel.groups.isEmpty()) {
            item(key = "empty-feeds", contentType = "empty") {
                AppEmptyState(
                    title = "暂无订阅源",
                    message = "点击右上角加号添加订阅，或在「设置」的「OPML 订阅迁移」里导入 OPML 文件。",
                    icon = { AppIcon("rss", size = 34.dp, tint = slate) },
                    action = {
                        MiuixButton(
                            onClick = {
                                if (seedingSample) return@MiuixButton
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
                    },
                    modifier = Modifier.padding(top = 36.dp),
                )
            }
        } else {
            displayModel.groups.forEachIndexed { index, group ->
                val isExpanded = group.name !in collapsedGroups
                val isLastGroup = index == displayModel.groups.lastIndex

                item(
                    key = "group-hdr-${group.name}",
                    contentType = "group-header",
                ) {
                    FeedGroupHeaderRow(
                        group = group,
                        expanded = isExpanded,
                        topSpacing = if (index == 0) 4.dp else 6.dp,
                        onToggleExpand = {
                            collapsedGroups = if (group.name in collapsedGroups) {
                                collapsedGroups - group.name
                            } else {
                                collapsedGroups + group.name
                            }
                        },
                        onLongPress = { openGroupActions(group) },
                        onOpenGroup = {
                            onOpenScopedTimeline(
                                AppRoute.ScopedTimeline(group = group.name, title = group.name),
                            )
                        },
                        onRenameGroup = { openRenameGroup(group.name) },
                        onMarkGroupRead = {
                            markAllReadWithUndo(
                                scope = scope,
                                store = store,
                                toast = toast,
                                group = group.name,
                            )
                        },
                        onCreateRuleForGroup = { onCreateRuleForGroup(group.name) },
                        onOpenRules = onOpenRules,
                        onDissolveGroup = { dissolveTargetGroup = group.name },
                    )
                }

                if (isExpanded) {
                    miuixListSection(
                        key = "group-${group.name}",
                        footer = if (isLastGroup) {
                            "左滑订阅源可刷新、编辑、删除；长按订阅源或点分组菜单查看更多操作。"
                        } else {
                            null
                        },
                    ) {
                        rows(
                            items = group.feeds,
                            key = { it.feed.id },
                            contentType = { "feed-row" },
                        ) { rowModel ->
                            FeedListItemRow(
                                rowModel = rowModel,
                                imageLoader = imageLoader,
                                store = store,
                                scope = scope,
                                toast = toast,
                                blue = blue,
                                amber = amber,
                                red = red,
                                onOpenFeed = {
                                    onOpenScopedTimeline(
                                        AppRoute.ScopedTimeline(
                                            feedId = rowModel.feed.id,
                                            title = rowModel.displayTitle,
                                        ),
                                    )
                                },
                                onEdit = { openEditFeed(rowModel.feed) },
                                onDelete = { pendingDeleteFeed = rowModel.feed },
                                onLongPress = { openFeedActions(rowModel.feed) },
                            )
                        }
                    }
                }
            }
        }
    }

    FeedActionSheet(
        state = feedActionSheet,
        feed = actionFeed,
        store = store,
        scope = scope,
        toast = toast,
        onEdit = ::openEditFeed,
        onCreateRuleForFeed = onCreateRuleForFeed,
        onOpenRules = onOpenRules,
        onDelete = { pendingDeleteFeed = it },
    )

    GroupActionSheet(
        state = groupActionSheet,
        group = actionGroup,
        store = store,
        scope = scope,
        toast = toast,
        onOpenScopedTimeline = onOpenScopedTimeline,
        onRenameGroup = ::openRenameGroup,
        onDissolveGroup = { dissolveTargetGroup = it },
        onCreateRuleForGroup = onCreateRuleForGroup,
        onOpenRules = onOpenRules,
    )

    FeedEditorSheet(
        state = editorSheet,
        editingFeed = editingFeed,
        store = store,
        toast = toast,
        onCreateRuleForFeed = onCreateRuleForFeed,
    )

    RenameGroupSheet(
        state = renameSheet,
        targetGroup = renameTargetGroup,
        existingGroups = existingGroupNames,
        store = store,
        scope = scope,
        toast = toast,
    )

    DissolveGroupDialog(
        groupName = dissolveTargetGroup,
        onDismiss = { dissolveTargetGroup = null },
        onConfirm = { target ->
            scope.launch {
                store.dissolveGroup(target)
                    .onSuccess { count ->
                        toast.show(
                            "已解散分组",
                            subtitle = "已将 $count 个订阅源移到「${DEFAULT_FEED_GROUP}」",
                        )
                    }
                    .onFailure { err -> toast.show("解散失败", subtitle = err.message) }
            }
        },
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

@Composable
private fun FeedsQuickActionRow(
    enabledRulesCount: Int?,
    amber: Color,
    onOpenStarred: () -> Unit,
    onOpenRules: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        QuickActionCard(
            title = "星标文章",
            subtitle = "收藏内容",
            icon = "star-filled",
            tint = amber,
            onClick = onOpenStarred,
            modifier = Modifier.weight(1f),
        )
        QuickActionCard(
            title = "内容规则",
            subtitle = enabledRulesCount?.let { "$it 条已启用" } ?: "过滤与标注",
            icon = "filter",
            tint = cs.primary,
            onClick = onOpenRules,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    Card(modifier = modifier) {
        BasicComponent(
            modifier = Modifier.fillMaxWidth(),
            onClick = onClick,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixListIconTile(
                    containerColor = softTint(tint),
                    contentColor = tint,
                    size = 32.dp,
                    cornerRadius = 9.dp,
                ) {
                    AppIcon(icon, size = 17.dp, tint = tint)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = title,
                        style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedGroupHeaderRow(
    group: FeedGroupSectionModel,
    expanded: Boolean,
    topSpacing: androidx.compose.ui.unit.Dp,
    onToggleExpand: () -> Unit,
    onLongPress: () -> Unit,
    onOpenGroup: () -> Unit,
    onRenameGroup: () -> Unit,
    onMarkGroupRead: () -> Unit,
    onCreateRuleForGroup: () -> Unit,
    onOpenRules: () -> Unit,
    onDissolveGroup: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val menuTint = DropdownDefaults.dropdownColors().contentColor
    val menuItems = remember(group.name, group.unreadCount, group.isDefault, menuTint) {
        fun item(text: String, icon: String, onClick: () -> Unit) = DropdownItem(
            text = text,
            icon = { _ -> AppIcon(icon, size = 18.dp, tint = menuTint) },
            onClick = onClick,
        )
        buildList {
            add(item("查看全部文章", "layers", onOpenGroup))
            if (!group.isDefault) {
                add(item("重命名分组", "pencil", onRenameGroup))
            }
            if (group.unreadCount > 0) {
                add(item("分组全部标为已读", "check-check", onMarkGroupRead))
            }
            add(item("为此分组新建内容规则", "filter", onCreateRuleForGroup))
            add(item("管理全部内容规则", "sliders-horizontal", onOpenRules))
            if (!group.isDefault) {
                add(item("解散分组", "trash-2", onDissolveGroup))
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topSpacing, start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppCapsuleSurface(
            onClick = onToggleExpand,
            shape = appRoundedShape(10.dp),
            color = Color.Transparent,
            contentColor = cs.onBackground,
            contentAlignment = Alignment.CenterStart,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
            modifier = Modifier
                .weight(1f)
                .onLongPressOverlay("group-${group.name}", onLongPress)
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixDisclosureArrow(expanded = expanded)
                Text(
                    text = group.name,
                    style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = "${group.feedCount} 源",
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                )
                if (group.unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .squircleBackground(
                                color = softTint(cs.primary),
                                topStart = 8.dp,
                                topEnd = 8.dp,
                                bottomEnd = 8.dp,
                                bottomStart = 8.dp,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${group.unreadCount} 未读",
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.primary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        AppCapsuleSurface(
            onClick = onOpenGroup,
            shape = appRoundedShape(8.dp),
            color = Color.Transparent,
            contentColor = cs.primary,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = "全部",
                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                color = cs.primary,
                maxLines = 1,
            )
        }
        WindowIconDropdownMenu(
            entry = DropdownEntry(items = menuItems),
            modifier = Modifier.semantics { contentDescription = "分组操作" },
        ) {
            AppIcon("ellipsis", size = 18.dp, tint = cs.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun FeedListItemRow(
    rowModel: FeedRowModel,
    imageLoader: ImageLoader,
    store: RssStore,
    scope: CoroutineScope,
    toast: AppToastState,
    blue: Color,
    amber: Color,
    red: Color,
    onOpenFeed: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onLongPress: () -> Unit,
    subtitleOverride: String? = null,
    showUnread: Boolean = true,
) {
    val currentOnEdit by rememberUpdatedState(onEdit)
    val currentOnDelete by rememberUpdatedState(onDelete)
    val swipeActions = remember(rowModel.feed.id, rowModel.displayTitle, blue, amber, red) {
        val refreshAction = AppSwipeAction(
            label = "刷新",
            color = blue,
            onTrigger = {
                scope.launch {
                    store.refreshSingleFeed(rowModel.feed.id)
                        .onSuccess { res ->
                            toast.show(rowModel.displayTitle, subtitle = formatFeedRefreshResult(res))
                        }
                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                }
            },
            icon = { tint -> AppIcon("refresh-cw", size = 18.dp, tint = tint) },
        )
        val editAction = AppSwipeAction(
            label = "编辑",
            color = amber,
            onTrigger = { currentOnEdit() },
            icon = { tint -> AppIcon("pencil", size = 18.dp, tint = tint) },
        )
        val deleteAction = AppSwipeAction(
            label = "删除",
            color = red,
            onTrigger = { currentOnDelete() },
            icon = { tint -> AppIcon("trash-2", size = 18.dp, tint = tint) },
        )
        // 最危险的动作放最远：左滑先露出刷新，删除放最里侧。
        listOf(refreshAction, editAction, deleteAction)
    }

    val showUnreadCount = showUnread && rowModel.unreadCount > 0
    val trailingContent: (@Composable () -> Unit)? = if (rowModel.hasError || showUnreadCount) {
        {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rowModel.hasError) {
                    MiuixListStatusChip(
                        text = "异常",
                        containerColor = softTint(red),
                        contentColor = red,
                    )
                }
                if (showUnreadCount) {
                    MiuixListTrailingValue("${rowModel.unreadCount} 未读")
                }
            }
        }
    } else {
        null
    }

    AppSwipeRow(
        actions = swipeActions,
        fullSwipe = false,
        actionWidth = FeedSwipeActionWidth,
        actionShape = FeedSwipeActionShape,
    ) {
        Box(
            modifier = Modifier.onLongPressOverlay(rowModel.feed.id, onLongPress),
        ) {
            MiuixListRow(
                title = rowModel.displayTitle,
                subtitle = subtitleOverride ?: rowModel.subtitle,
                leading = {
                    FeedAvatarBadge(
                        iconUrl = rowModel.iconUrl,
                        badgeText = rowModel.badgeText,
                        toneIndex = rowModel.toneIndex,
                        imageLoader = imageLoader,
                    )
                },
                trailing = trailingContent,
                chevron = true,
                onClick = onOpenFeed,
            )
        }
    }
}

@Composable
private fun FeedAvatarBadge(
    iconUrl: String?,
    badgeText: String,
    toneIndex: Int,
    imageLoader: ImageLoader,
) {
    val cs = MiuixTheme.colorScheme
    val toneColor = appTone(
        when (toneIndex) {
            0 -> AppTone.Blue
            1 -> AppTone.Teal
            2 -> AppTone.Indigo
            3 -> AppTone.Orange
            4 -> AppTone.Green
            else -> AppTone.Purple
        },
    )
    var iconLoaded by remember(iconUrl) { mutableStateOf(false) }
    var iconFailed by remember(iconUrl) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(32.dp)
            .squircleBackground(
                color = if (iconLoaded) cs.surfaceContainerHigh else softTint(toneColor),
                topStart = 9.dp,
                topEnd = 9.dp,
                bottomEnd = 9.dp,
                bottomStart = 9.dp,
            )
            .clip(appRoundedShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (!iconLoaded || iconFailed || iconUrl == null) {
            Text(
                text = badgeText,
                style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.SemiBold),
                color = toneColor,
                maxLines = 1,
            )
        }
        if (iconUrl != null && !iconFailed) {
            val context = LocalContext.current
            val sizePx = with(LocalDensity.current) { 32.dp.roundToPx() }
            val request = remember(iconUrl, sizePx) {
                ImageRequest.Builder(context)
                    .data(iconUrl)
                    .size(sizePx, sizePx)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { iconLoaded = true },
                onError = { iconFailed = true },
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
private fun FeedsLoadingSkeleton() {
    val placeholder = MiuixTheme.colorScheme.surfaceContainerHigh
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(2) {
                Card(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .squircleBackground(
                                    color = placeholder,
                                    topStart = 9.dp,
                                    topEnd = 9.dp,
                                    bottomEnd = 9.dp,
                                    bottomStart = 9.dp,
                                ),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SkeletonLine(color = placeholder, widthFraction = 0.72f, heightDp = 13)
                            SkeletonLine(color = placeholder, widthFraction = 0.50f, heightDp = 10)
                        }
                    }
                }
            }
        }
        SkeletonLine(
            color = placeholder,
            widthFraction = 0.28f,
            heightDp = 14,
            modifier = Modifier.padding(start = 10.dp, top = 4.dp),
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column {
                repeat(4) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .squircleBackground(
                                    color = placeholder,
                                    topStart = 9.dp,
                                    topEnd = 9.dp,
                                    bottomEnd = 9.dp,
                                    bottomStart = 9.dp,
                                ),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SkeletonLine(color = placeholder, widthFraction = 0.58f, heightDp = 14)
                            SkeletonLine(color = placeholder, widthFraction = 0.36f, heightDp = 11)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkeletonLine(
    color: Color,
    widthFraction: Float,
    heightDp: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth(widthFraction)
            .height(heightDp.dp)
            .squircleBackground(
                color = color,
                topStart = 5.dp,
                topEnd = 5.dp,
                bottomEnd = 5.dp,
                bottomStart = 5.dp,
            ),
    )
}
