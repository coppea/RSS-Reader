package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * B3 起的确认弹窗：沿用原 `MochiDialog(visible, onDismissRequest, title, message, actions)` 的调用形态，
 * 实现换成 miuix `WindowDialog`（窗口级渲染，不需要 `Scaffold` 的 popup host）。
 * 动作按钮横排：Cancel 中性、Destructive 红底、Default 主色。
 */
enum class MiuixDialogActionRole { Default, Cancel, Destructive }

class MiuixDialogAction(
    val label: String,
    val role: MiuixDialogActionRole = MiuixDialogActionRole.Default,
    val onClick: () -> Unit,
)

@Composable
fun MiuixDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    message: String? = null,
    actions: List<MiuixDialogAction> = emptyList(),
) {
    WindowDialog(
        show = visible,
        title = title,
        summary = message,
        onDismissRequest = onDismissRequest,
    ) {
        val cs = MiuixTheme.colorScheme
        Row(verticalAlignment = Alignment.CenterVertically) {
            actions.forEachIndexed { index, action ->
                if (index > 0) Spacer(Modifier.width(20.dp))
                TextButton(
                    text = action.label,
                    onClick = action.onClick,
                    modifier = Modifier.weight(1f),
                    colors = when (action.role) {
                        MiuixDialogActionRole.Cancel -> ButtonDefaults.textButtonColors()
                        MiuixDialogActionRole.Default -> ButtonDefaults.textButtonColorsPrimary()
                        MiuixDialogActionRole.Destructive -> ButtonDefaults.textButtonColorsPrimary(
                            color = cs.error,
                            textColor = cs.onError,
                        )
                    },
                )
            }
        }
    }
}
