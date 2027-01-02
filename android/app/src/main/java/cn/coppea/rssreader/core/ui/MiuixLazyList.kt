package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B5 的懒加载列表分组 DSL（替代旧 `mochiListSection` + `rows`）：
 * 让 `LazyColumn` 里的多行共享一张 `Card` 样式的分组卡片，同时每行仍是独立懒加载条目。
 *
 * 与旧实现的对应关系：
 * - 外层 `MiuixLazyScaffold` 用 `Arrangement.spacedBy(contentSpacing)` 排条目，并通过
 *   [LocalMiuixListItemSpacing] 把这段间距告诉分组；
 * - 分组内除最后一行外，每一行都把自己的「上报高度」砍掉一段项间距（[coverItemSpacing]），
 *   但卡片底色仍按完整高度画出来，正好盖住与下一行之间的缝——多行就连成一张卡片；
 * - 第一行画上圆角、最后一行画下圆角、中间行是直角矩形；分组标题在首行上方、脚注在末行下方。
 */

/** 懒加载分组所在 `LazyColumn` 的项间距（由 `MiuixLazyScaffold` 提供；不在骨架里时按 0 处理）。 */
val LocalMiuixListItemSpacing: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/** [miuixListSection] 里加行的作用域。 */
interface MiuixListSectionScope {
    /** 添加一行。 */
    fun row(key: Any? = null, contentType: Any? = null, content: @Composable () -> Unit)

    /** 按数量添加多行。 */
    fun rows(
        count: Int,
        key: ((index: Int) -> Any)? = null,
        contentType: ((index: Int) -> Any?)? = null,
        content: @Composable (index: Int) -> Unit,
    )
}

/** 为一组数据各添加一行。 */
inline fun <T> MiuixListSectionScope.rows(
    items: List<T>,
    noinline key: ((item: T) -> Any)? = null,
    crossinline contentType: (item: T) -> Any? = { null },
    crossinline content: @Composable (item: T) -> Unit,
): Unit = rows(
    count = items.size,
    key = if (key != null) { index: Int -> key(items[index]) } else null,
    contentType = { index: Int -> contentType(items[index]) },
) { index -> content(items[index]) }

/** 懒加载列表里的分组卡片（外观同 [MiuixListSection]：标题 + 卡片 + 脚注）。 */
fun LazyListScope.miuixListSection(
    key: Any,
    header: String? = null,
    footer: String? = null,
    content: MiuixListSectionScope.() -> Unit,
) {
    val rows = MiuixSectionRows().apply(content)
    val total = rows.total
    if (total == 0) {
        if (header != null || footer != null) {
            item(key = "miuix-section:$key") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (header != null) MiuixSectionHeader(header)
                    if (footer != null) MiuixSectionFooter(footer)
                }
            }
        }
        return
    }
    rows.intervals.forEach { interval ->
        items(
            count = interval.count,
            key = { i ->
                "miuix-section:$key:" + (interval.key?.invoke(i)?.toString() ?: "#${interval.start + i}")
            },
            contentType = { i -> interval.contentType(i) },
        ) { i ->
            val index = interval.start + i
            MiuixSectionSegment(
                first = index == 0,
                last = index == total - 1,
                header = header.takeIf { index == 0 },
                footer = footer.takeIf { index == total - 1 },
            ) {
                interval.content(i)
            }
        }
    }
}

private class MiuixSectionInterval(
    val start: Int,
    val count: Int,
    val key: ((Int) -> Any)?,
    val contentType: (Int) -> Any?,
    val content: @Composable (Int) -> Unit,
)

private class MiuixSectionRows : MiuixListSectionScope {
    val intervals = ArrayList<MiuixSectionInterval>()
    var total = 0

    override fun row(key: Any?, contentType: Any?, content: @Composable () -> Unit) {
        rows(1, if (key != null) { _ -> key } else null, { contentType }) { content() }
    }

    override fun rows(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: ((index: Int) -> Any?)?,
        content: @Composable (index: Int) -> Unit,
    ) {
        if (count <= 0) return
        intervals += MiuixSectionInterval(
            start = total,
            count = count,
            key = key,
            contentType = { i -> contentType?.invoke(i) },
            content = content,
        )
        total += count
    }
}

@Composable
private fun MiuixSectionSegment(
    first: Boolean,
    last: Boolean,
    header: String?,
    footer: String?,
    content: @Composable () -> Unit,
) {
    val spacing = LocalMiuixListItemSpacing.current
    val cs = MiuixTheme.colorScheme
    val radius = CardDefaults.CornerRadius
    val topRadius = if (first) radius else 0.dp
    val bottomRadius = if (last) radius else 0.dp
    Column(modifier = Modifier.fillMaxWidth()) {
        if (header != null) MiuixSectionHeader(header)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (last) Modifier else Modifier.coverItemSpacing(spacing))
                .squircleBackground(
                    color = cs.surfaceContainer,
                    topStart = topRadius,
                    topEnd = topRadius,
                    bottomEnd = bottomRadius,
                    bottomStart = bottomRadius,
                ),
        ) {
            content()
        }
        if (footer != null) MiuixSectionFooter(footer)
    }
}

/** 把条目的上报高度砍掉一段项间距（卡片底色仍按完整高度画，盖住缝）；行高比缝还矮时向下贴齐下一段。 */
private fun Modifier.coverItemSpacing(spacing: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val spacingPx = spacing.roundToPx().coerceAtLeast(0)
    val cut = spacingPx.coerceAtMost(placeable.height)
    val shiftDown = (spacingPx - placeable.height).coerceAtLeast(0)
    layout(placeable.width, placeable.height - cut) {
        placeable.place(0, shiftDown)
    }
}

@Composable
private fun MiuixSectionHeader(text: String) {
    SmallTitle(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun MiuixSectionFooter(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}
