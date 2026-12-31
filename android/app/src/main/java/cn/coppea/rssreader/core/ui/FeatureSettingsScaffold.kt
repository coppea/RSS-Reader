package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiCompactTitleScaffold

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
    MochiListSection {
        MochiListRow(
            title = if (onRetry != null) "$title，$retryLabel" else title,
            subtitle = message,
            leadingStyle = MochiListLeadingStyle.Tile,
            leadingSize = 36.dp,
            leading = {
                MochiListIconTile(containerColor = orange, size = 36.dp) {
                    MochiLucideIcon("refresh-cw", size = 16.dp)
                }
            },
            chevron = onRetry != null,
            onClick = onRetry,
        )
    }
}
