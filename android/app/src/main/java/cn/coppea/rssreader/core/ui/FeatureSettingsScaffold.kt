package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.CompactSettingsTextStyles
import cn.coppea.rssreader.core.theme.appTone
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.theme.MochiHostTheme
import ui.feice.mochi.theme.MochiTheme

/**
 * 设置体系的统一骨架：内容区套一层紧凑文字（行标题 15、分组小标题 13 半粗、脚注 12），
 * 分组间距从 28dp 收到 18dp；顶栏标题仍是 17sp。只包内容，不动顶栏与系统主题。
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
        val column: ColumnScope = this
        MochiHostTheme(
            colors = MochiTheme.colorScheme,
            textStyles = CompactSettingsTextStyles,
            shapes = MochiTheme.shapes,
            motionScheme = MochiTheme.motionScheme,
            materials = MochiTheme.materials,
            shadows = MochiTheme.shadows,
        ) {
            column.content()
        }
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
    MochiListSection {
        MochiListRow(
            title = if (onRetry != null) "$title，$retryLabel" else title,
            subtitle = message,
            leadingStyle = MochiListLeadingStyle.Tile,
            leadingSize = 30.dp,
            leading = {
                MochiListIconTile(containerColor = orange, size = 30.dp) {
                    MochiLucideIcon("refresh-cw", size = 14.dp)
                }
            },
            chevron = onRetry != null,
            onClick = onRetry,
        )
    }
}
