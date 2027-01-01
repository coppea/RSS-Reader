package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import ui.feice.mochi.icons.MochiLucideIcon

/**
 * 设置体系的统一骨架：B5 起顶栏与滚动容器都换 miuix（[MiuixScrollScaffold]），
 * 内容区文字阶梯由根 `MiuixTheme(textStyles = MiuixAppTextStyles)` 提供，块间距 18dp。
 * `largeTitle = true` 用于设置首页（顶层 Tab，大标题随滚动折叠）；子页保持小标题 + 返回键。
 */
@Composable
fun FeatureSettingsScaffold(
    title: String,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    largeTitle: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    MiuixScrollScaffold(
        title = title,
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        contentSpacing = 18.dp,
        largeTitle = largeTitle,
        content = content,
    )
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
