package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.AppEmptyState
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppLoadMore
import cn.coppea.rssreader.core.ui.AppSwipeAction
import cn.coppea.rssreader.core.ui.AppSwipeRow
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.LoadMoreState
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.appRoundedShape
import cn.coppea.rssreader.core.ui.miuixErrorBanner
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 时间线行左右滑「松手即执行」的武装阈值：滑过行宽 1/4 即触发（实际取 max(行宽×0.25, 按钮槽宽+32dp)）。
 */
internal const val TimelineSwipeFullFraction = 0.25f

/** 时间线行操作按钮槽宽：68dp 时文字区 60dp，刚好放下「取消星标」（14sp 四字约 56dp），再窄会裁字。 */
internal val TimelineSwipeActionWidth = 68.dp

internal const val TIMELINE_SWIPE_FOOTER = "右滑星标，左滑标为已读/未读，长按批量标为已读。"

internal fun formatFeedRefreshResult(res: RefreshFeedResultDto): String = when (res.status) {
    "error" -> res.error ?: "刷新失败"
    "not_modified" -> "暂无更新"
    else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
}

internal fun buildTimelineReadAction(
    entry: EntrySummaryDto,
    blue: Color,
    slate: Color,
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
): AppSwipeAction = AppSwipeAction(
    label = if (entry.read) "未读" else "已读",
    color = if (entry.read) slate else blue,
    onTrigger = {
        val targetRead = !entry.read
        scope.launch {
            store.setEntryState(entry.id, read = targetRead)
                .onSuccess {
                    if (targetRead) {
                        toast.showUndo("已标为已读", "撤销") {
                            scope.launch {
                                store.setEntryState(entry.id, read = false)
                                    .onFailure { toast.show("撤销失败", subtitle = it.message) }
                            }
                        }
                    } else {
                        toast.show("已标为未读")
                    }
                }
                .onFailure { toast.show("更新失败", subtitle = it.message) }
        }
    },
    icon = { tint ->
        AppIcon(
            name = if (entry.read) "mail" else "check",
            size = 18.dp,
            tint = tint,
        )
    },
)

internal fun buildTimelineStarAction(
    entry: EntrySummaryDto,
    amber: Color,
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
): AppSwipeAction = AppSwipeAction(
    label = if (entry.starred) "取消星标" else "星标",
    color = amber,
    onTrigger = {
        val targetStar = !entry.starred
        scope.launch {
            store.setEntryState(entry.id, starred = targetStar)
                .onSuccess { toast.show(if (targetStar) "已加入星标" else "已取消星标") }
                .onFailure { toast.show("更新失败", subtitle = it.message) }
        }
    },
    icon = { tint ->
        AppIcon(
            name = if (entry.starred) "star" else "star-filled",
            size = 18.dp,
            tint = tint,
        )
    },
)

/**
 * 全部标为已读，并在成功后给「撤销」toast：
 * 直接发 1 次 mark-all-read 请求，由服务端返回受影响文章 id（离线时回退本地 SQLite id），
 * 彻底消除原先最多 20 次串行分页预取。
 */
internal fun markAllReadWithUndo(
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
    feedId: Long? = null,
    group: String? = null,
    onSuccess: (() -> Unit)? = null,
    onUndone: (() -> Unit)? = null,
) {
    scope.launch {
        store.markAllReadWithIds(feedId = feedId, group = group)
            .onSuccess { outcome ->
                val count = outcome.updated
                val ids = outcome.undoIds
                when {
                    count <= 0 -> toast.show("没有未读文章")
                    ids.isEmpty() -> toast.show("已标读 $count 篇文章")
                    else -> toast.showUndo("已标读 $count 篇文章", "撤销") {
                        scope.launch {
                            var failure: Throwable? = null
                            for (chunk in ids.chunked(500)) {
                                val res = store.batchSetEntryState(chunk, read = false)
                                if (res.isFailure) {
                                    failure = res.exceptionOrNull()
                                    break
                                }
                            }
                            val err = failure
                            if (err != null) {
                                toast.show("撤销失败", subtitle = err.message)
                            } else {
                                onUndone?.invoke()
                            }
                        }
                    }
                }
                onSuccess?.invoke()
            }
            .onFailure { toast.show("操作失败", subtitle = it.message) }
    }
}

/**
 * 视口静止预取：监听列表停止滚动 150ms 后，批量把可见区域及下方 8 条未隐藏文章预热进内存/SQLite。
 */
@Composable
internal fun ViewportArticlePrefetchEffect(
    listState: LazyListState,
    entries: List<EntrySummaryDto>,
    isReady: Boolean,
    store: RssStore,
) {
    val latestEntries by rememberUpdatedState(entries)
    LaunchedEffect(listState, isReady) {
        if (!isReady) return@LaunchedEffect
        snapshotFlow {
            listState.isScrollInProgress to listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        }
            .distinctUntilChanged()
            .collectLatest { (scrolling, lastVisible) ->
                if (scrolling) return@collectLatest
                delay(150L)
                val list = latestEntries
                if (list.isEmpty()) return@collectLatest
                val startIdx = listState.firstVisibleItemIndex.coerceIn(0, list.lastIndex)
                val endIdx = ((lastVisible ?: startIdx) + 8).coerceIn(startIdx, list.lastIndex)
                val ids = list.subList(startIdx, endIdx + 1)
                    .asSequence()
                    .filter { it.ruleState != "hidden" }
                    .map { it.id }
                    .distinct()
                    .take(12)
                    .toList()
                if (ids.isNotEmpty()) {
                    store.prefetchEntries(ids)
                }
            }
    }
}

internal fun LazyListScope.timelineErrorBanner(error: String, onRetry: () -> Unit) {
    miuixErrorBanner(
        key = "error-banner",
        title = "加载失败",
        message = error,
        onRetry = onRetry,
    )
}

@Composable
internal fun TimelineLoadingSkeleton(showThumbnails: Boolean = true) {
    val placeholder = MiuixTheme.colorScheme.surfaceContainerHigh
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(5) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SkeletonBar(color = placeholder, widthFraction = 0.92f, heightDp = 15)
                        SkeletonBar(color = placeholder, widthFraction = 0.68f, heightDp = 15)
                        SkeletonBar(color = placeholder, widthFraction = 0.42f, heightDp = 12)
                    }
                    if (showThumbnails) {
                        Box(
                            modifier = Modifier
                                .size(width = 84.dp, height = 62.dp)
                                .squircleBackground(
                                    color = placeholder,
                                    topStart = 12.dp,
                                    topEnd = 12.dp,
                                    bottomEnd = 12.dp,
                                    bottomStart = 12.dp,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SkeletonBar(color: Color, widthFraction: Float, heightDp: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(heightDp.dp)
            .squircleBackground(
                color = color,
                topStart = 6.dp,
                topEnd = 6.dp,
                bottomEnd = 6.dp,
                bottomStart = 6.dp,
            ),
    )
}

@Composable
internal fun TimelineEmptyState(message: String, slate: Color) {
    AppEmptyState(
        title = "暂无文章",
        message = message,
        icon = { AppIcon("inbox", size = 34.dp, tint = slate) },
        modifier = Modifier.padding(top = 36.dp),
    )
}

internal fun prerenderArticleOnTouchDown(
    entry: EntrySummaryDto,
    store: RssStore,
    webViewPool: ArticleWebViewPool,
    isDark: Boolean,
    scope: CoroutineScope,
) {
    val st = store.state.value
    val serverBase = st.config.normalizedBase
    val fontSizeSp = st.prefs.articleFontSizeSp
    val lineHeight = st.prefs.articleLineHeight
    store.warmEntryForTouchDown(entry.id) { detail ->
        scope.launch(Dispatchers.Default) {
            val sourceMode = resolveArticleBodySource(detail)
            val bodyHtml = resolveArticleBody(detail)
            // Native Compose articles render Frame 0 straight from memory cache with zero WebView overhead.
            if (ArticleNativeParser.canRenderNatively(bodyHtml)) return@launch
            val baseUrl = detail.url.ifBlank { serverBase.ifBlank { "https://localhost/" } }
            val renderKey = "$sourceMode:${detail.id}:${bodyHtml.hashCode()}:${serverBase.hashCode()}"
            val showExtractWarn = sourceMode == "feed" &&
                detail.extractionStatus == "failed" &&
                !detail.extractionError.isNullOrBlank()
            val styleVarsJson = ArticleHtmlBuilder.buildStyleVarsJson(
                isDark = isDark,
                fontSizeSp = fontSizeSp,
                lineHeight = lineHeight,
            )
            val applyJs = ArticleHtmlBuilder.buildApplyArticleJs(
                entry = detail,
                bodyHtml = bodyHtml,
                serverBase = serverBase,
                baseUrl = baseUrl,
                showExtractWarn = showExtractWarn,
                styleVarsJson = styleVarsJson,
                extractBlocks = !detail.skipAi && detail.autoTranslate,
            )
            webViewPool.prerender(
                entryId = detail.id,
                renderKey = renderKey,
                applyJs = applyJs,
                isDark = isDark,
                styleVarsJson = styleVarsJson,
            )
        }
    }
}

/**
 * 1A: Per-article independent miuix Squircle cards with remembered row models
 * and swipe actions for smooth scrolling and clean visual hierarchy.
 */
internal fun LazyListScope.timelineEntriesSection(
    sectionKey: String,
    entries: List<EntrySummaryDto>,
    serverBase: String,
    showThumbnails: Boolean,
    showHiddenReason: Boolean,
    imageLoader: ImageLoader,
    blue: Color,
    amber: Color,
    slate: Color,
    expandedCollapsedIds: Set<Long>,
    onExpandCollapsed: (EntrySummaryDto) -> Unit,
    onOpenEntry: (EntrySummaryDto) -> Unit,
    onLabelClick: (String) -> Unit,
    onHostFallback: (String) -> Unit,
    onLongPress: (EntrySummaryDto) -> Unit,
    onTouchDownEntry: ((EntrySummaryDto) -> Unit)? = null,
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
    loadMoreState: LoadMoreState,
    onLoadMore: () -> Unit,
    footer: String = TIMELINE_SWIPE_FOOTER,
) {
    val swipeShape = appRoundedShape(14.dp)

    items(
        items = entries,
        key = { entry -> "$sectionKey:${entry.id}" },
        contentType = { entry ->
            if (entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds) {
                "collapsed-entry"
            } else {
                "article-card"
            }
        },
    ) { entry ->
        val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
        val model = remember(entry, serverBase, showHiddenReason) {
            buildTimelineEntryRowModel(
                entry = entry,
                serverBase = serverBase,
                showHiddenReason = showHiddenReason,
            )
        }
        val trailingActions = remember(entry.id, entry.read, blue, slate) {
            listOf(
                buildTimelineReadAction(
                    entry = entry,
                    blue = blue,
                    slate = slate,
                    scope = scope,
                    store = store,
                    toast = toast,
                ),
            )
        }
        val leadingActions = remember(entry.id, entry.starred, amber) {
            listOf(
                buildTimelineStarAction(
                    entry = entry,
                    amber = amber,
                    scope = scope,
                    store = store,
                    toast = toast,
                ),
            )
        }

        AppSwipeRow(
            actions = trailingActions,
            leadingActions = leadingActions,
            fullSwipeFraction = TimelineSwipeFullFraction,
            actionWidth = TimelineSwipeActionWidth,
            actionShape = swipeShape,
        ) {
            Box(
                modifier = Modifier.onLongPressOverlay(
                    key = entry.id,
                    onLongPress = { onLongPress(entry) },
                    onTouchDown = onTouchDownEntry?.let { cb -> { cb(entry) } },
                ),
            ) {
                if (isCollapsed) {
                    CollapsedEntryRow(
                        entry = entry,
                        slate = slate,
                        onExpand = { onExpandCollapsed(entry) },
                    )
                } else {
                    TimelineEntryRow(
                        model = model,
                        showThumbnail = showThumbnails,
                        imageLoader = imageLoader,
                        amber = amber,
                        onHostFallback = onHostFallback,
                        onLabelClick = onLabelClick,
                        onClick = { onOpenEntry(entry) },
                    )
                }
            }
        }
    }

    item(key = "$sectionKey:load-more", contentType = "load-more") {
        AppLoadMore(
            state = loadMoreState,
            onLoadMore = onLoadMore,
            retryText = "重试",
            loadText = "加载更多",
            loadingText = "加载更多…",
            endText = "已全部加载",
        )
    }

    if (footer.isNotBlank()) {
        item(key = "$sectionKey:footer", contentType = "footer") {
            Text(
                text = footer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/**
 * 把 [entries] 中以 [targetId] 为界的一段（above=true 含该条及以上；above=false 含该条及以下）
 * 里未读的文章批量标为已读，并给出可撤销 toast。
 */
internal fun markRangeReadWithUndo(
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
    entries: List<EntrySummaryDto>,
    targetId: Long,
    above: Boolean,
) {
    val idx = entries.indexOfFirst { it.id == targetId }
    if (idx < 0) return
    val range = if (above) entries.subList(0, idx + 1) else entries.subList(idx, entries.size)
    val ids = range.filter { !it.read }.map { it.id }
    if (ids.isEmpty()) {
        toast.show(if (above) "上方暂无未读文章" else "下方暂无未读文章")
        return
    }
    scope.launch {
        store.batchSetEntryState(ids, read = true)
            .onSuccess {
                toast.showUndo(
                    title = "已将${if (above) "上方" else "下方"} ${ids.size} 篇标为已读",
                    actionLabel = "撤销",
                    onUndo = {
                        scope.launch {
                            store.batchSetEntryState(ids, read = false)
                                .onSuccess { toast.show("已恢复为未读") }
                                .onFailure { toast.show("撤销失败", subtitle = it.message) }
                        }
                    },
                )
            }
            .onFailure { toast.show("操作失败", subtitle = it.message) }
    }
}

@Composable
internal fun ConfirmDeleteFeedDialog(
    visible: Boolean,
    feedDisplayName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MiuixDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "删除「$feedDisplayName」？",
        message = "该订阅源及其关联文章都会从服务端删除，无法恢复。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel, onClick = onDismiss),
            MiuixDialogAction("删除", MiuixDialogActionRole.Destructive, onClick = onConfirm),
        ),
    )
}
