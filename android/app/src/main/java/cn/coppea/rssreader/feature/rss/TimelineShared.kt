package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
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
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.miuixListSection
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import cn.coppea.rssreader.core.ui.rows
import coil.ImageLoader
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults

/**
 * 时间线行左右滑「松手即执行」的武装阈值：滑过行宽 1/4 即触发（实际取 max(行宽×0.25, 按钮槽宽+32dp)）。
 * 自研 [AppSwipeRow] 默认 0.6 约需滑 60% 行宽，这里显式传 0.25 配合 [TimelineSwipeActionWidth]，K90 上约 100dp。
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
                        // 轻滑即标已读后，在「未读」列表里这一行会立刻消失，给一次撤销兜底误触。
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
    icon = { tint -> AppIcon("star", size = 18.dp, tint = tint) },
)

/**
 * 全部标为已读，并在成功后给「撤销」toast：
 * 先用当前未读列表预取受影响文章 id，撤销时用 batchSetEntryState 把这些文章恢复未读。
 * 服务端 batch-state 单次最多接收 500 个 id，撤销按 500 分批提交。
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
        val ids = store.fetchUnreadEntryIds(feedId = feedId, group = group)
        store.markAllRead(feedId = feedId, group = group)
            .onSuccess { count ->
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

internal fun LazyListScope.timelineErrorBanner(error: String, onRetry: () -> Unit) {
    miuixListSection(key = "error-banner") {
        row(key = "error-banner-row") {
            MiuixListRow(
                title = "加载失败",
                subtitle = error,
                trailing = {
                    MiuixListTrailingValue("重试")
                },
                onClick = onRetry,
            )
        }
    }
}

@Composable
internal fun TimelineLoadingItem(orange: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            size = 24.dp,
            colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = orange),
        )
    }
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

internal fun LazyListScope.timelineEntriesSection(
    sectionKey: String,
    entries: List<EntrySummaryDto>,
    serverBase: String,
    showThumbnails: Boolean,
    showHiddenReason: Boolean,
    imageLoader: ImageLoader,
    orange: Color,
    blue: Color,
    amber: Color,
    slate: Color,
    purple: Color,
    expandedCollapsedIds: Set<Long>,
    onExpandCollapsed: (EntrySummaryDto) -> Unit,
    onOpenEntry: (EntrySummaryDto) -> Unit,
    onLabelClick: (String) -> Unit,
    onHostFallback: (String) -> Unit,
    onLongPress: (EntrySummaryDto) -> Unit,
    scope: CoroutineScope,
    store: RssStore,
    toast: AppToastState,
    loadMoreState: LoadMoreState,
    onLoadMore: () -> Unit,
    footer: String = TIMELINE_SWIPE_FOOTER,
) {
    miuixListSection(
        key = sectionKey,
        footer = footer,
    ) {
        rows(entries, key = { it.id }) { entry ->
            val isCollapsed = entry.ruleState == "collapsed" && entry.id !in expandedCollapsedIds
            AppSwipeRow(
                actions = listOf(
                    buildTimelineReadAction(
                        entry = entry,
                        blue = blue,
                        slate = slate,
                        scope = scope,
                        store = store,
                        toast = toast,
                    ),
                ),
                leadingActions = listOf(
                    buildTimelineStarAction(
                        entry = entry,
                        amber = amber,
                        scope = scope,
                        store = store,
                        toast = toast,
                    ),
                ),
                fullSwipeFraction = TimelineSwipeFullFraction,
                actionWidth = TimelineSwipeActionWidth,
            ) {
                Box(
                    modifier = Modifier.onLongPressOverlay(entry.id) {
                        onLongPress(entry)
                    },
                ) {
                    if (isCollapsed) {
                        CollapsedEntryRow(
                            entry = entry,
                            slate = slate,
                            onExpand = { onExpandCollapsed(entry) },
                        )
                    } else {
                        TimelineEntryRow(
                            entry = entry,
                            serverBase = serverBase,
                            showThumbnail = showThumbnails,
                            showHiddenReason = showHiddenReason,
                            imageLoader = imageLoader,
                            orange = orange,
                            blue = blue,
                            amber = amber,
                            purple = purple,
                            onHostFallback = onHostFallback,
                            onLabelClick = onLabelClick,
                            onClick = { onOpenEntry(entry) },
                        )
                    }
                }
            }
        }

        row(key = "load-more") {
            AppLoadMore(
                state = loadMoreState,
                onLoadMore = onLoadMore,
                retryText = "重试",
                loadText = "加载更多",
                loadingText = "加载更多…",
                endText = "已全部加载",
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
