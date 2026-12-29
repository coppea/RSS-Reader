package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.surfaceVariantTint
import cn.coppea.rssreader.core.ui.MochiPill
import coil.ImageLoader
import coil.compose.AsyncImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.glow.mochiPressIndication
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

@Composable
fun TimelineScreen(
    store: RssStore,
    imageLoader: ImageLoader,
    toast: MochiToastState,
    onOpenFeeds: () -> Unit,
    onOpenArticle: (Long) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var searchInput by rememberSaveable { mutableStateOf(state.searchQuery) }
    var confirmMarkAll by remember { mutableStateOf(false) }
    var expandedCollapsedIds by remember(state.filter, state.selectedFeedId, state.selectedGroup) {
        mutableStateOf(setOf<Long>())
    }

    LaunchedEffect(state.config.normalizedBase, state.config.apiToken) {
        if (state.config.isReady) {
            store.loadInitial(forceFeeds = true)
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

    MochiLazyCompactTitleScaffold(
        title = state.screenTitle,
        actions = {
            MochiBarGroup(navId = "timeline.actions") {
                MochiBarGroupItem(
                    onClick = onOpenFeeds,
                    navId = "timeline.feeds",
                    contentKey = "feeds",
                    modifier = Modifier.semantics { contentDescription = "订阅源" },
                ) {
                    MochiLucideIcon("rss", size = 19.dp)
                }
                if (state.config.isReady) {
                    MochiBarGroupItem(
                        onClick = { scope.launch { performRefresh() } },
                        navId = "timeline.refresh",
                        contentKey = "refresh",
                        modifier = Modifier.semantics { contentDescription = "刷新" },
                    ) {
                        MochiLucideIcon("refresh-cw", size = 19.dp)
                    }
                }
                MochiBarGroupItem(
                    onClick = onOpenSettings,
                    navId = "timeline.settings",
                    contentKey = "settings",
                    modifier = Modifier.semantics { contentDescription = "设置" },
                ) {
                    MochiLucideIcon("settings", size = 19.dp)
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
                    message = "在设置中填写服务地址（如 https://rss.example.com）与 APP_TOKEN 后即可开始阅读。",
                    icon = { MochiLucideIcon("rss", size = 34.dp, tint = orange) },
                    action = {
                        MochiButton(onClick = onOpenSettings) {
                            Text("前往设置")
                        }
                    },
                    modifier = Modifier.padding(top = 56.dp),
                )
            }
            return@MochiLazyCompactTitleScaffold
        }

        // Filter & group strip
        item(key = "filters") {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(EntryFilter.entries, key = { "filter-${it.wire}" }) { f ->
                    val label = if (f == EntryFilter.UNREAD && state.unreadTotal > 0) {
                        "${f.label} ${state.unreadTotal}"
                    } else {
                        f.label
                    }
                    MochiChip(
                        label = label,
                        selected = state.filter == f,
                        showCheck = false,
                        onClick = { scope.launch { store.selectFilter(f) } },
                    )
                }

                if (state.selectedFeedId != null) {
                    item(key = "clear-feed") {
                        MochiChip(
                            label = "清除源筛选",
                            selected = true,
                            showCheck = false,
                            onClick = { scope.launch { store.selectFeed(null) } },
                        )
                    }
                } else if (state.groups.size > 1) {
                    items(state.groups, key = { "group-$it" }) { group ->
                        MochiChip(
                            label = group,
                            selected = state.selectedGroup == group,
                            showCheck = false,
                            onClick = {
                                scope.launch {
                                    store.selectGroup(if (state.selectedGroup == group) null else group)
                                }
                            },
                        )
                    }
                }

                if (state.unreadTotal > 0 && state.filter != EntryFilter.HIDDEN) {
                    item(key = "mark-all") {
                        MochiChip(
                            label = "全部已读",
                            selected = false,
                            showCheck = false,
                            onClick = { confirmMarkAll = true },
                        )
                    }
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
                        state.filter == EntryFilter.UNREAD -> "当前没有未读文章，下拉可刷新。"
                        state.filter == EntryFilter.STARRED -> "左滑或阅读时点星标收藏喜欢的内容。"
                        state.filter == EntryFilter.HIDDEN -> "当前没有被规则隐藏的文章。"
                        else -> "点击右上角刷新或前往订阅源检查状态。"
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
                                    showHiddenReason = state.filter == EntryFilter.HIDDEN,
                                    imageLoader = imageLoader,
                                    orange = orange,
                                    blue = blue,
                                    amber = amber,
                                    purple = purple,
                                    onHostFallback = { host -> store.reportImgHost(host) },
                                    onClick = { onOpenArticle(entry.id) },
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

    MochiDialog(
        visible = confirmMarkAll,
        onDismissRequest = { confirmMarkAll = false },
        title = "全部标为已读？",
        message = when {
            state.activeFeed != null -> "将「${state.screenTitle}」的未读文章全部标为已读。"
            !state.selectedGroup.isNullOrBlank() -> "将分组「${state.selectedGroup}」下的未读文章全部标为已读。"
            else -> "将所有订阅源的未读文章全部标为已读。"
        },
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmMarkAll = false
            },
            MochiDialogAction("确认", MochiDialogActionRole.Destructive) {
                confirmMarkAll = false
                scope.launch {
                    store.markAllRead(feedId = state.selectedFeedId, group = state.selectedGroup)
                        .onSuccess { count -> toast.show("已标读 $count 篇文章") }
                        .onFailure { toast.show("操作失败", subtitle = it.message) }
                }
            },
        ),
    )
}

@Composable
private fun CollapsedEntryRow(
    entry: EntrySummaryDto,
    slate: androidx.compose.ui.graphics.Color,
    onExpand: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val reason = entry.ruleHits.firstOrNull()?.ruleName?.takeIf { it.isNotBlank() } ?: "规则命中"
    val rowShape = MochiRoundedRectangle(0.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = mochiPressIndication(rowShape),
                onClick = onExpand,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MochiPill(text = "折叠", tint = slate)
        Text(
            text = entry.title.ifBlank { "无标题" },
            style = MochiTheme.textStyles.footnote,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = reason,
            style = MochiTheme.textStyles.footnote,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 92.dp),
        )
        MochiLucideIcon("chevron-down", size = 14.dp, tint = cs.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineEntryRow(
    entry: EntrySummaryDto,
    serverBase: String,
    showThumbnail: Boolean,
    showHiddenReason: Boolean,
    imageLoader: ImageLoader,
    orange: androidx.compose.ui.graphics.Color,
    blue: androidx.compose.ui.graphics.Color,
    amber: androidx.compose.ui.graphics.Color,
    purple: androidx.compose.ui.graphics.Color,
    onHostFallback: (String) -> Unit,
    onClick: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val feedLabel = remember(entry.feedTitle, entry.feedSiteUrl) {
        RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl)
    }
    val relTime = remember(entry.publishedAt) { RssFormatters.relativeTime(entry.publishedAt) }

    val directThumb = remember(entry.thumbnailUrl, serverBase) {
        RssFormatters.resolveServerUrl(serverBase, entry.thumbnailUrl)
    }
    val proxyThumb = remember(entry.thumbnailProxyUrl, serverBase) {
        RssFormatters.resolveServerUrl(serverBase, entry.thumbnailProxyUrl)
    }
    var useProxy by remember(entry.id) { mutableStateOf(false) }
    val activeThumb = if (useProxy && proxyThumb != null) proxyThumb else directThumb

    val rowShape = MochiRoundedRectangle(0.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = mochiPressIndication(rowShape),
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!entry.read) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(MochiCapsule)
                            .background(orange),
                    )
                }
                MochiPill(
                    text = feedLabel,
                    tint = orange,
                    maxWidth = 148.dp,
                )
                if (relTime.isNotEmpty()) {
                    Text(
                        text = relTime,
                        style = MochiTheme.textStyles.footnote,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (entry.hasVideo) {
                    MochiPill(text = "视频", tint = purple)
                }
                if (entry.preferIframe) {
                    MochiPill(text = "原页", tint = blue)
                }
                if (entry.starred) {
                    MochiLucideIcon("star", size = 13.dp, tint = amber)
                }
                entry.labels.take(2).forEach { label ->
                    MochiPill(
                        text = label,
                        tint = cs.primary,
                        maxWidth = 96.dp,
                    )
                }
            }

            Text(
                text = entry.title.ifBlank { "无标题" },
                style = MochiTheme.textStyles.body.copy(
                    fontWeight = if (entry.read) FontWeight.Normal else FontWeight.SemiBold,
                ),
                color = if (entry.read) cs.onSurfaceVariant else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (entry.snippet.isNotBlank()) {
                Text(
                    text = entry.snippet,
                    style = MochiTheme.textStyles.footnote,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showHiddenReason && entry.ruleHits.isNotEmpty()) {
                val hitNames = entry.ruleHits
                    .mapNotNull { it.ruleName.takeIf(String::isNotBlank) }
                    .joinToString("、")
                if (hitNames.isNotEmpty()) {
                    Text(
                        text = "命中规则：$hitNames",
                        style = MochiTheme.textStyles.footnote,
                        color = amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (showThumbnail && activeThumb != null) {
            val thumbShape = MochiRoundedRectangle(10.dp)
            AsyncImage(
                model = activeThumb,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = {
                    if (!useProxy && proxyThumb != null && proxyThumb != directThumb) {
                        useProxy = true
                        entry.thumbnailHost?.takeIf { it.isNotBlank() }?.let(onHostFallback)
                    }
                },
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(width = 76.dp, height = 58.dp)
                    .clip(thumbShape)
                    .background(surfaceVariantTint()),
            )
        } else {
            Spacer(Modifier.size(0.dp))
        }
    }
}
