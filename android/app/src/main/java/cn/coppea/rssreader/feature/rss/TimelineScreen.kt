package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.MochiCompactSurface
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import coil.ImageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiLoadMoreEffect
import ui.feice.mochi.list.MochiLoadMoreState
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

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
    val cs = MochiTheme.colorScheme
    // 分组胶囊：只在标题区内单独成行，不再与搜索框/未读分段挤在一起
    val groupChips = remember(state.feeds) { groupFilterChips(state.feeds) }

    var searchInput by rememberSaveable { mutableStateOf("") }
    // 搜索态：标题栏右侧放大镜进入，标题行下出现搜索框（MochiSearchBar 自带取消），筛选行隐藏，只留结果
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var savedScrollIndex by remember { mutableStateOf(0) }
    var savedScrollOffset by remember { mutableStateOf(0) }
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

    LaunchedEffect(searchInput, searchActive, state.config.isReady) {
        if (!searchActive || !state.config.isReady) return@LaunchedEffect
        delay(350L)
        store.applySearchQuery(searchInput)
        if (searchInput.isNotBlank()) {
            // 新查询结果从顶部看起；退出搜索时再滚回进入前的阅读位置
            listState.scrollToItem(0)
        }
    }

    val openSearch: () -> Unit = {
        savedScrollIndex = listState.firstVisibleItemIndex
        savedScrollOffset = listState.firstVisibleItemScrollOffset
        searchActive = true
    }
    val closeSearch: () -> Unit = {
        searchActive = false
        searchInput = ""
        scope.launch {
            store.applySearchQuery("")
            runCatching { listState.scrollToItem(savedScrollIndex, savedScrollOffset) }
        }
    }

    val performRefresh: suspend () -> Unit = {
        val res = store.pullRefresh()
        if (res.isFailure) {
            toast.show("刷新失败", subtitle = res.exceptionOrNull()?.message)
        }
    }

    // 长按分组胶囊：整组标已读（全部胶囊 = 全部标已读），成功后 markAllRead 自己会重拉时间线与订阅源；
    // 撤销走批量恢复未读，本地列表与各分组未读数要重新拉一次才对得上
    val markGroupRead: (String?) -> Unit = { group ->
        markAllReadWithUndo(
            scope = scope,
            store = store,
            toast = toast,
            group = group,
            onUndone = {
                scope.launch {
                    store.reloadFeeds()
                    store.reloadTimeline(showSpinner = false)
                }
            },
        )
    }

    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)

    val loadMoreState = resolveLoadMoreState(
        loadingFirstPage = state.loading,
        loadingMore = state.loadingMore,
        loadMoreError = state.loadMoreError,
        hasMore = state.hasMore && state.error.isNullOrBlank() && state.entries.isNotEmpty(),
    )

    MochiLoadMoreEffect(
        listState = listState,
        state = if (state.config.isReady) loadMoreState else MochiLoadMoreState.End,
        onLoadMore = { scope.launch { store.loadMore() } },
    )

    // 未读/全部：眼睛斜杠=只看未读（隐藏已读），眼睛=显示全部；沿用原 state.filter 语义
    val unreadOnly = state.filter == EntryFilter.UNREAD

    MochiLazyCompactTitleScaffold(
        title = if (searchActive) "搜索" else "阅读",
        listState = listState,
        // 有分组胶囊时：标题区到胶囊收紧为 12dp，胶囊到首卡不再叠默认区块间距；搜索态无胶囊，回到默认节奏
        contentSpacing = if (groupChips.isEmpty() || searchActive) MochiListDefaults.SectionSpacing else 12.dp,
        navigationIcon = if (state.config.isReady && !searchActive) {
            {
                MochiCompactSurface(
                    onClick = {
                        scope.launch {
                            store.selectFilter(if (unreadOnly) EntryFilter.ALL else EntryFilter.UNREAD)
                        }
                    },
                    // 标题栏左右统一为无底 ghost 图标：只靠图标颜色表达"只看未读"的开启态
                    color = Color.Transparent,
                    contentColor = if (unreadOnly) blue else cs.onSurfaceVariant,
                    modifier = Modifier
                        .size(44.dp)
                        .semantics {
                            contentDescription = if (unreadOnly) "只看未读，点击显示全部" else "显示全部，点击只看未读"
                            stateDescription = if (unreadOnly) "只看未读" else "显示全部"
                        },
                ) {
                    MochiLucideIcon(
                        name = if (unreadOnly) "eye-off" else "eye",
                        size = 22.dp,
                        tint = if (unreadOnly) blue else cs.onSurfaceVariant,
                    )
                }
            }
        } else {
            null
        },
        actions = {
            if (state.config.isReady && !searchActive) {
                MochiCompactSurface(
                    onClick = openSearch,
                    color = Color.Transparent,
                    contentColor = cs.onSurfaceVariant,
                    modifier = Modifier
                        .size(44.dp)
                        .semantics { contentDescription = "搜索文章" },
                ) {
                    MochiLucideIcon(
                        name = "search",
                        size = 22.dp,
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
        },
        searchBar = when {
            !state.config.isReady -> null
            searchActive -> {
                {
                    MochiSearchBar(
                        query = searchInput,
                        onQueryChange = { searchInput = it },
                        placeholder = "搜索标题或正文",
                        cancelText = "取消",
                        onCancel = closeSearch,
                    )
                }
            }
            groupChips.isNotEmpty() -> {
                {
                    GroupFilterChipRow(
                        chips = groupChips,
                        selectedGroup = state.selectedGroup,
                        onSelect = { group ->
                            scope.launch {
                                store.selectGroup(group)
                                listState.scrollToItem(0)
                            }
                        },
                        onMarkGroupRead = markGroupRead,
                    )
                }
            }
            else -> null
        },
        onRefresh = if (state.config.isReady && !searchActive) {
            { performRefresh() }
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
                            trailing = {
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

            if (!searchActive && !state.selectedLabel.isNullOrBlank()) {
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

            val errorText = state.error
            if (!errorText.isNullOrBlank()) {
                timelineErrorBanner(
                    error = errorText,
                    onRetry = { scope.launch { store.reloadTimeline(showSpinner = false) } },
                )
            }

            when {
                state.loading && state.entries.isEmpty() -> {
                    item(key = "loading") {
                        TimelineLoadingItem(orange)
                    }
                }

                state.entries.isEmpty() -> {
                    item(key = "empty") {
                        val selectedGroup = state.selectedGroup
                        val emptyMsg = when {
                            searchActive -> "没找到相关文章，换个关键词试试。"
                            state.filter == EntryFilter.UNREAD -> if (selectedGroup == null) {
                                "未读已读完，点左上角眼睛图标可看已读文章。"
                            } else {
                                "「$selectedGroup」的未读已读完，点左上角眼睛图标看已读文章。"
                            }
                            else -> if (selectedGroup == null) {
                                "下拉刷新，或前往「订阅」页添加订阅源。"
                            } else {
                                "「$selectedGroup」里还没有文章，下拉刷新试试。"
                            }
                        }
                        TimelineEmptyState(message = emptyMsg, slate = slate)
                    }
                }

                else -> {
                    timelineEntriesSection(
                        sectionKey = "entries",
                        entries = state.entries,
                        serverBase = state.config.normalizedBase,
                        showThumbnails = state.prefs.showThumbnails,
                        showHiddenReason = false,
                        imageLoader = imageLoader,
                        orange = orange,
                        blue = blue,
                        amber = amber,
                        slate = slate,
                        purple = purple,
                        expandedCollapsedIds = expandedCollapsedIds,
                        onExpandCollapsed = { entry ->
                            expandedCollapsedIds = expandedCollapsedIds + entry.id
                        },
                        onOpenEntry = { entry ->
                            val navIds = state.entries
                                .filter { it.ruleState != "hidden" }
                                .map { it.id }
                            store.setArticleNavIds(navIds)
                            onOpenArticle(entry.id)
                        },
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
                        scope = scope,
                        store = store,
                        toast = toast,
                        loadMoreState = loadMoreState,
                        onLoadMore = { scope.launch { store.loadMore() } },
                        footer = if (groupChips.isEmpty() || searchActive) {
                            TIMELINE_SWIPE_FOOTER
                        } else {
                            "右滑星标，左滑标为已读/未读，长按文章批量标为已读，长按上方分组胶囊整组标为已读。"
                        },
                    )
                }
            }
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

/**
 * 阅读页标题区下的分组筛选胶囊行：「全部分组」打头，后面是各分组（未读数、横向可滑、选中自动滑入视野由 MochiChipGroup 负责）。
 * 点一颗切换筛选；长按任意一颗把该分组整体标为已读（「全部分组」= 全部标为已读），读屏用户可从操作菜单触发同一动作。
 */
@Composable
private fun GroupFilterChipRow(
    chips: List<GroupFilterChip>,
    selectedGroup: String?,
    onSelect: (String?) -> Unit,
    onMarkGroupRead: (String?) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    // 标题区本身已带 16dp 页边距：contentPadding 归零，胶囊左缘才和搜索框、下方卡片对齐
    MochiChipGroup(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
    ) {
        chips.forEach { chip ->
            val chipKey = chip.group ?: "all"
            key(chipKey) {
                val description = if (chip.group == null) {
                    "全部分组，未读 ${chip.unreadCount} 篇"
                } else {
                    "分组 ${chip.title}，未读 ${chip.unreadCount} 篇"
                }
                val markReadLabel = if (chip.group == null) {
                    "把全部文章标为已读"
                } else {
                    "把「${chip.title}」分组标为已读"
                }
                Box(
                    modifier = Modifier.onLongPressOverlay("group-chip-$chipKey") {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMarkGroupRead(chip.group)
                    },
                ) {
                    MochiChip(
                        label = "${chip.title} ${chip.unreadCount}",
                        selected = selectedGroup == chip.group,
                        onClick = { onSelect(chip.group) },
                        modifier = Modifier.semantics {
                            contentDescription = description
                            customActions = listOf(
                                CustomAccessibilityAction(markReadLabel) {
                                    onMarkGroupRead(chip.group)
                                    true
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}
