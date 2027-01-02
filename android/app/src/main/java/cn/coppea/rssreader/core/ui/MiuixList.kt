package cn.coppea.rssreader.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B4 列表与设置行体系：把原 `MochiList*` 七件套（Section / Row / Button / IconTile / StatusChip /
 * TrailingValue / Disclosure）换成 miuix 原语（`Card` + `BasicComponent` / `ArrowPreference` /
 * `SmallTitle`），调用点只换导入与函数名，参数形态保持一致。
 *
 * 几何口径对齐 miuix 示例：分组标题 `SmallTitle` 默认左右 28dp、卡片左右 12dp、
 * 行内边距 `BasicComponentDefaults.InsideMargin` 16dp（12 + 16 = 28，标题与行文字左对齐）。
 */

/** 列表度量的项目常量（目前只有原先取自 `MochiListDefaults` 的那一项）。 */
object MiuixListDefaults {
    /** 懒加载列表里分组与分组之间的间距（`MochiLazyCompactTitleScaffold` 的 `contentSpacing` 用）。 */
    val SectionSpacing: Dp = 28.dp
}

/**
 * `MiuixListSection` 的卡片水平外边距。
 * 页面级默认 12dp（对齐 miuix 官方口径：Card 左右 12dp + 行内 16dp = 标题/脚注 28dp）；
 * `MiuixSheet` 内部已自带边距，会通过此 Local 覆写为 0dp，避免双重缩进。
 */
internal val LocalMiuixSectionHorizontalPadding: ProvidableCompositionLocal<Dp> = compositionLocalOf { 12.dp }

/** 列表分组：标题 `SmallTitle` + 卡片 `Card` + 脚注文字。 */
@Composable
fun MiuixListSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val horizontal = LocalMiuixSectionHorizontalPadding.current
    val textHorizontal = horizontal + 16.dp
    Column(modifier = modifier.fillMaxWidth()) {
        if (header != null) {
            SmallTitle(
                text = header,
                insideMargin = PaddingValues(horizontal = textHorizontal, vertical = 8.dp),
            )
        }
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontal),
        ) {
            content()
        }
        if (footer != null) {
            Text(
                text = footer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = textHorizontal)
                    .padding(top = 6.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

/**
 * 列表行：映射到 miuix `BasicComponent`（`chevron = true` 时用 `ArrowPreference`，自带右侧箭头）。
 * - `value`：行尾次要文字；`loading`：行尾小转圈；`destructive`：标题用 error 色；
 * - `leading`：行首任意内容（单色图标或 [MiuixListIconTile]）；
 * - `trailing`：行尾任意内容（Switch、状态标签等）。
 */
@Composable
fun MiuixListRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    subtitle: String? = null,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    chevron: Boolean = false,
    loading: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val cs = MiuixTheme.colorScheme
    val titleColors = BasicComponentDefaults.titleColor(
        color = if (destructive) cs.error else cs.onBackground,
    )
    val summaryColors = if (destructive) {
        BasicComponentDefaults.summaryColor(color = cs.error)
    } else {
        BasicComponentDefaults.summaryColor()
    }
    val endActions: @Composable RowScope.() -> Unit = {
        if (value != null) {
            Text(
                text = value,
                style = MiuixTheme.textStyles.body2,
                color = cs.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
        if (loading) {
            CircularProgressIndicator(size = 18.dp)
        }
        trailing?.invoke()
    }
    if (chevron) {
        ArrowPreference(
            title = title,
            modifier = modifier,
            titleColor = titleColors,
            summary = subtitle,
            summaryColor = summaryColors,
            startAction = leading,
            endActions = endActions,
            onClick = onClick,
            enabled = enabled,
        )
    } else {
        BasicComponent(
            title = title,
            modifier = modifier,
            titleColor = titleColors,
            summary = subtitle,
            summaryColor = summaryColors,
            startAction = leading,
            endActions = endActions,
            onClick = onClick,
            enabled = enabled,
        )
    }
}

/**
 * 卡片内的整行文字按钮：`BasicComponent` 承托；`centered` 为真时文字居中（危险操作用的居中样式），
 * `destructive` 用 error 色，否则 primary 色。
 */
@Composable
fun MiuixListButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    centered: Boolean = false,
) {
    val cs = MiuixTheme.colorScheme
    val color = if (destructive) cs.error else cs.primary
    if (centered) {
        BasicComponent(
            modifier = modifier.fillMaxWidth(),
            onClick = onClick,
        ) {
            Text(
                text = text,
                modifier = Modifier.fillMaxWidth(),
                color = color,
                style = MiuixTheme.textStyles.body1,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        BasicComponent(
            title = text,
            modifier = modifier.fillMaxWidth(),
            titleColor = BasicComponentDefaults.titleColor(color = color),
            onClick = onClick,
        )
    }
}

/** 行首带底色的方形图标块（对应原 `MochiListIconTile`）：圆角比例沿用 0.2237，内容居中。 */
@Composable
fun MiuixListIconTile(
    containerColor: Color,
    modifier: Modifier = Modifier,
    contentColor: Color = Color.White,
    size: Dp = 28.dp,
    cornerRadius: Dp = size * 0.2237f,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .squircleBackground(
                color = containerColor,
                topStart = cornerRadius,
                topEnd = cornerRadius,
                bottomEnd = cornerRadius,
                bottomStart = cornerRadius,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // B6 起行内图标 / 文字读 miuix 的 LocalContentColor，这里给它们传色。
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/** 行内状态胶囊标签（原 `MochiListStatusChip`）：文字脚注半粗，底色/字色由调用点给。 */
@Composable
fun MiuixListStatusChip(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MiuixTheme.colorScheme.primary,
    contentColor: Color = MiuixTheme.colorScheme.onPrimary,
) {
    Row(
        modifier = modifier
            .squircleBackground(
                color = containerColor,
                topStart = 8.dp,
                topEnd = 8.dp,
                bottomEnd = 8.dp,
                bottomStart = 8.dp,
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 1,
        )
    }
}

/**
 * 带副标题的行尾数值（原 `MochiListTrailingValue`）：
 * 双行行里相对整行垂直居中（走 `trailing` 槽位，而不是 `value`）。
 */
@Composable
fun MiuixListTrailingValue(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
    )
}

/** 折叠行右侧旋转箭头（对齐 `MiuixListDisclosure` 与 `ArrowPreference` 的细箭头字形）。 */
@Composable
fun MiuixDisclosureArrow(
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "disclosure",
    )
    Image(
        modifier = modifier
            .size(width = 12.dp, height = 16.dp)
            .rotate(rotation),
        painter = rememberSymbolPainter(MiuixIcons.Symbol.Next, weight = SymbolWeights.Light),
        contentDescription = null,
        colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantSummary),
    )
}

/** 点击展开更多行的列表行（原 `MochiListDisclosure`）：箭头随展开态旋转 90°，展开内容跟在行下方。 */
@Composable
fun MiuixListDisclosure(
    title: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        MiuixListRow(
            title = title,
            subtitle = subtitle,
            value = value,
            leading = leading,
            onClick = { onExpandedChange(!expanded) },
            trailing = { MiuixDisclosureArrow(expanded = expanded) },
        )
        if (expanded) content()
    }
}
