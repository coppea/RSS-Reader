package cn.coppea.rssreader.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import kotlin.math.abs
import kotlinx.collections.immutable.persistentListOf

/**
 * 表单页「有未保存修改时离开需确认」的公共守卫：
 * - 有脏数据时拦截系统返回（含返回手势），弹确认框；
 * - 配合页顶 [ui.feice.mochi.navigation.MochiBackButton] 的 onClick（dirty 时改为弹框、history 传 null）
 *   与 [blockSwipeBack]（dirty 时屏蔽 MochiNavHost 的整页右滑返回）一起使用。
 *
 * @param dirty 当前是否有未保存的修改。
 * @param confirmVisible 确认框是否显示。
 * @param onConfirmVisibleChange 需要显示/收起确认框时调用。
 * @param onDiscard 用户确认放弃修改时调用（通常是返回上一页）。
 */
@Composable
fun UnsavedChangesLeaveGuard(
    dirty: Boolean,
    confirmVisible: Boolean,
    onConfirmVisibleChange: (Boolean) -> Unit,
    onDiscard: () -> Unit,
) {
    BackHandler(enabled = dirty && !confirmVisible) { onConfirmVisibleChange(true) }
    MiuixDialog(
        visible = confirmVisible,
        onDismissRequest = { onConfirmVisibleChange(false) },
        title = "放弃未保存的修改？",
        message = "当前页面有尚未保存的修改，离开后这些修改将丢失。",
        actions = persistentListOf(
            MiuixDialogAction(
                label = "继续编辑",
                role = MiuixDialogActionRole.Cancel,
                onClick = { onConfirmVisibleChange(false) },
            ),
            MiuixDialogAction(
                label = "放弃修改",
                role = MiuixDialogActionRole.Destructive,
                onClick = {
                    onConfirmVisibleChange(false)
                    onDiscard()
                },
            ),
        ),
    )
}

/**
 * 屏蔽 MochiNavHost 挂载在页面外层的整页右滑返回（fullSwipeBack 只在横向拖动未被消费时接管）。
 * 只消费「以横向为主」的拖动事件；竖向滚动、文本选择、开关/按钮点击等内部手势照常工作
 * （它们会先消费事件或让这里判定为竖向并退出）。
 * 用在有未保存修改的表单页根布局上，替代整页右滑返回；系统返回键由 [UnsavedChangesLeaveGuard] 拦截。
 */
fun Modifier.blockSwipeBack(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val slop = viewConfiguration.touchSlop
        var dx = 0f
        var dy = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            // 内部控件（滚动列表、输入框选字等）已经接管这次拖动
            if (change.isConsumed) break
            dx += change.position.x - change.previousPosition.x
            dy += change.position.y - change.previousPosition.y
            val adx = abs(dx)
            val ady = abs(dy)
            if (ady > slop && ady >= adx) break
            if (adx > slop && adx > ady * 1.2f) {
                change.consume()
                while (true) {
                    val next = awaitPointerEvent(PointerEventPass.Main)
                    val tracked = next.changes.firstOrNull { it.id == down.id } ?: break
                    tracked.consume()
                    if (!tracked.pressed) break
                }
                break
            }
        }
    }
}
