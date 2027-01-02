package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint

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
        contentSpacing = 12.dp,
        largeTitle = largeTitle,
        content = content,
    )
}

/** 统一的错误提示行：可重试用橙色刷新图标并带箭头，仅提示用红色警示图标。 */
@Composable
fun SettingsErrorRow(
    title: String,
    message: String,
    retryLabel: String = "点此重试",
    onRetry: (() -> Unit)? = null,
) {
    val tileColor = appTone(if (onRetry != null) AppTone.Orange else AppTone.Red)
    val iconName = if (onRetry != null) "refresh-cw" else "circle-alert"
    MiuixListSection {
        MiuixListRow(
            title = if (onRetry != null) "$title，$retryLabel" else title,
            subtitle = message,
            leading = {
                MiuixListIconTile(
                    containerColor = softTint(tileColor),
                    contentColor = tileColor,
                    size = 32.dp,
                    cornerRadius = 9.dp,
                ) {
                    AppIcon(iconName, size = 16.dp, tint = tileColor)
                }
            },
            chevron = onRetry != null,
            onClick = onRetry,
        )
    }
}

/** LazyList 版统一错误横幅：对齐 `MiuixLazyScaffold` 自带的 12dp 页边距，避免双重缩进。 */
fun LazyListScope.miuixErrorBanner(
    key: Any = "error-banner",
    title: String,
    message: String,
    retryLabel: String = "点此重试",
    onRetry: (() -> Unit)? = null,
) {
    item(key = key, contentType = "error-banner") {
        CompositionLocalProvider(LocalMiuixSectionHorizontalPadding provides 0.dp) {
            SettingsErrorRow(
                title = title,
                message = message,
                retryLabel = retryLabel,
                onRetry = onRetry,
            )
        }
    }
}
