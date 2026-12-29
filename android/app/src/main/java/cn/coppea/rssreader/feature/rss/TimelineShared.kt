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

internal fun formatFeedRefreshResult(res: RefreshFeedResultDto): String = when (res.status) {
    "error" -> res.error ?: "刷新失败"
    "not_modified" -> "暂无更新"
    else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
}

internal fun buildTimelineSwipeActions(
    entry: EntrySummaryDto,
    blue: Color,
    slate: Color,
    amber: Color,
    scope: CoroutineScope,
    store: RssStore,
    toast: MochiToastState,
): List<MochiSwipeAction> {
    val starAction = MochiSwipeAction(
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
    val readAction = MochiSwipeAction(
        label = if (entry.read) "未读" else "已读",
        color = if (entry.read) slate else blue,
        onClick = {
            val targetRead = !entry.read
            scope.launch {
                store.setEntryState(entry.id, read = targetRead)
                    .onSuccess { toast.show(if (targetRead) "已标为已读" else "已标为未读") }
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
    return listOf(starAction, readAction)
}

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
