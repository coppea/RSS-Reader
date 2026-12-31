package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiSwipeAction

/**
 * 时间线行左右滑「松手即执行」的武装阈值：滑过行宽 1/4 即触发（实际取 max(行宽×0.25, 按钮槽宽+32dp)）。
 * 库默认 0.6 约需滑 60% 行宽（K90 上约 217dp），配合 [TimelineSwipeActionWidth] 可降到约 100dp。
 */
internal const val TimelineSwipeFullFraction = 0.25f

/** 时间线行操作按钮槽宽：68dp 时文字区 60dp，刚好放下「取消星标」（14sp 四字约 56dp），再窄会裁字。 */
internal val TimelineSwipeActionWidth = 68.dp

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
    toast: MochiToastState,
): MochiSwipeAction = MochiSwipeAction(
    label = if (entry.read) "未读" else "已读",
    color = if (entry.read) slate else blue,
    onClick = {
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
        MochiLucideIcon(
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
    toast: MochiToastState,
): MochiSwipeAction = MochiSwipeAction(
    label = if (entry.starred) "取消星标" else "星标",
    color = amber,
    onClick = {
        val targetStar = !entry.starred
        scope.launch {
            store.setEntryState(entry.id, starred = targetStar)
                .onSuccess { toast.show(if (targetStar) "已加入星标" else "已取消星标") }
                .onFailure { toast.show("更新失败", subtitle = it.message) }
        }
    },
    icon = { tint -> MochiLucideIcon("star", size = 18.dp, tint = tint) },
)

@Composable
internal fun ConfirmDeleteFeedDialog(
    visible: Boolean,
    feedDisplayName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MochiDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "删除「$feedDisplayName」？",
        message = "该订阅源及其关联文章都会从服务端删除，无法恢复。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel, onClick = onDismiss),
            MochiDialogAction("删除", MochiDialogActionRole.Destructive, onClick = onConfirm),
        ),
    )
}
