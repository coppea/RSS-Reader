package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.core.ui.CustomTabsHelper
import cn.coppea.rssreader.core.ui.ScrollReadTracker
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiToastState

internal fun formatFeedRefreshResult(res: RefreshFeedResultDto): String = when (res.status) {
    "error" -> res.error ?: "刷新失败"
    "not_modified" -> "暂无更新"
    else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
}

internal fun Modifier.optionalScrollReadTracking(
    enabled: Boolean,
    entryId: Long,
    unread: Boolean,
    tracker: ScrollReadTracker,
    topThresholdPx: Float,
): Modifier = if (!enabled) {
    this
} else {
    onGloballyPositioned { coords ->
        val topY = coords.positionInRoot().y
        val bottomY = topY + coords.size.height
        tracker.onRowPositioned(
            entryId = entryId,
            unread = unread,
            topY = topY,
            bottomY = bottomY,
            topThresholdPx = topThresholdPx,
        )
    }
}

internal fun triggerTimelineSwipeAction(
    action: SwipeGestureAction,
    entry: EntrySummaryDto,
    scope: CoroutineScope,
    store: RssStore,
    context: Context,
    isDark: Boolean,
    clipboardHelper: ClipboardHelper,
    toast: MochiToastState,
) {
    when (action) {
        SwipeGestureAction.TOGGLE_READ -> {
            val targetRead = !entry.read
            scope.launch {
                store.setEntryState(entry.id, read = targetRead)
                    .onSuccess { toast.show(if (targetRead) "已标为已读" else "已标为未读") }
                    .onFailure { toast.show("更新失败", subtitle = it.message) }
            }
        }
        SwipeGestureAction.TOGGLE_STAR -> {
            val targetStar = !entry.starred
            scope.launch {
                store.setEntryState(entry.id, starred = targetStar)
                    .onSuccess { toast.show(if (targetStar) "已加入星标" else "已取消星标") }
                    .onFailure { toast.show("更新失败", subtitle = it.message) }
            }
        }
        SwipeGestureAction.OPEN_BROWSER -> {
            if (entry.url.isNotBlank()) {
                val ok = CustomTabsHelper.openUrl(context, entry.url, isDark, useCustomTabs = true)
                if (!ok) {
                    clipboardHelper.copy("rss_url", entry.url)
                    toast.show("未能打开浏览器，已复制链接")
                }
            }
        }
        SwipeGestureAction.NONE -> Unit
    }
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
