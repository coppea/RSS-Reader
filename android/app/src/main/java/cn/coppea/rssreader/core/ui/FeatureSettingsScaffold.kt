package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.navigation.MochiCompactTitleScaffold

/**
 * 设置体系的统一骨架：顶栏仍是 Mochi 的紧凑标题脚手架（B5 换 miuix 顶栏），
 * 内容区的文字阶梯由根 `MiuixTheme(textStyles = MiuixAppTextStyles)` 提供，
 * B4 起设置行已全部是 miuix 组件，不再包 Mochi 的紧凑文字主题。
 */
@Composable
fun FeatureSettingsScaffold(
    title: String,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    MochiCompactTitleScaffold(
        title = title,
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        contentSpacing = 18.dp,
    ) {
        content()
    }
}

/** 统一的设置页错误提示：标准列表行（图标 + 原因），传了 onRetry 时整行可点重试。 */
@Composable
fun SettingsErrorRow(
    title: String,
    message: String,
    retryLabel: String = "点此重试",
    onRetry: (() -> Unit)? = null,
) {
    val orange = appTone(AppTone.Orange)
    MiuixListSection {
        MiuixListRow(
            title = if (onRetry != null) "$title，$retryLabel" else title,
            subtitle = message,
            leading = {
                MiuixListIconTile(containerColor = orange, size = 30.dp) {
                    MochiLucideIcon("refresh-cw", size = 14.dp)
                }
            },
            chevron = onRetry != null,
            onClick = onRetry,
        )
    }
}
