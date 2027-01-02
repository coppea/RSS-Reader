package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Ai
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close
import top.yukonga.miuix.kmp.icon.symbol.CloudService
import top.yukonga.miuix.kmp.icon.symbol.Data
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Error
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.MarkAllAsRead
import top.yukonga.miuix.kmp.icon.symbol.MarkAsRead
import top.yukonga.miuix.kmp.icon.symbol.MarkAsUnread
import top.yukonga.miuix.kmp.icon.symbol.Messages
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.NoContent
import top.yukonga.miuix.kmp.icon.symbol.OpenWithOtherApp
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.icon.symbol.Star
import top.yukonga.miuix.kmp.icon.symbol.StarFill
import top.yukonga.miuix.kmp.icon.symbol.Stop
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.LocalContentColor

/**
 * B6 图标：原 `MochiLucideIcon(name, size, tint)` 换成 miuix 符号图标（`MiuixIcons.Symbol`）。
 *
 * 调用点仍用应用自己的语义名（沿用原 Lucide 名，如 `"refresh-cw"`、`"trash-2"`），
 * 统一在 [AppIconSymbols] 里映射到 HyperOS 符号；没收录的名字不绘制（原 mochi 也是找不到就不显示）。
 * `size` 默认仍是旧 `MochiLucideDefaults.Size = 22.dp`；`tint` 默认取 miuix 的 `LocalContentColor`。
 */
@Composable
fun AppIcon(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
) {
    val spec = remember(name) { AppIconSymbols.resolveSpec(name) } ?: return
    val iconModifier = if (spec.rotationDegrees != 0f) {
        modifier.size(size).graphicsLayer { rotationZ = spec.rotationDegrees }
    } else {
        modifier.size(size)
    }
    Icon(
        painter = rememberSymbolPainter(spec.symbol, weight = SymbolWeights.Regular),
        contentDescription = contentDescription,
        modifier = iconModifier,
        tint = tint,
    )
}

internal data class AppIconSpec(
    val symbol: VariableSymbol,
    val rotationDegrees: Float = 0f,
)

/**
 * 语义名 → miuix 符号表。
 * - HyperOS 符号没有 RSS 字形，`rss` 暂用 `Messages`（订阅内容流）；
 * - `ExpandLess`/`ExpandMore` 在 HyperOS 符号里是全屏缩放对角框，故 `chevron-up`/`chevron-down`
 *   改用 `ChevronForward` 旋转 -90° / +90° 得到真正的 `⌃` / `⌄` 箭头。
 */
internal object AppIconSymbols {
    private fun icon(symbol: VariableSymbol, rotationDegrees: Float = 0f) =
        AppIconSpec(symbol = symbol, rotationDegrees = rotationDegrees)

    private val specs: Map<String, AppIconSpec> by lazy {
        mapOf(
            "x" to icon(MiuixIcons.Symbol.Close),
            "rss" to icon(MiuixIcons.Symbol.Messages),
            "refresh-cw" to icon(MiuixIcons.Symbol.Refresh),
            "ellipsis" to icon(MiuixIcons.Symbol.More),
            "star" to icon(MiuixIcons.Symbol.Star),
            "star-filled" to icon(MiuixIcons.Symbol.StarFill),
            "trash-2" to icon(MiuixIcons.Symbol.Delete),
            "search" to icon(MiuixIcons.Symbol.Search),
            "plus" to icon(MiuixIcons.Symbol.Add),
            "layers" to icon(MiuixIcons.Symbol.Layers),
            "chevron-right" to icon(MiuixIcons.Symbol.ChevronForward),
            "chevron-left" to icon(MiuixIcons.Symbol.ChevronBackward),
            "chevron-down" to icon(MiuixIcons.Symbol.ChevronForward, rotationDegrees = 90f),
            "chevron-up" to icon(MiuixIcons.Symbol.ChevronForward, rotationDegrees = -90f),
            "square" to icon(MiuixIcons.Symbol.Stop),
            "sliders-horizontal" to icon(MiuixIcons.Symbol.Tune),
            "share-2" to icon(MiuixIcons.Symbol.Share),
            "play" to icon(MiuixIcons.Symbol.Play),
            "pencil" to icon(MiuixIcons.Symbol.Edit),
            "info" to icon(MiuixIcons.Symbol.Info),
            "inbox" to icon(MiuixIcons.Symbol.NoContent),
            "globe" to icon(MiuixIcons.Symbol.OpenWithOtherApp),
            "folder" to icon(MiuixIcons.Symbol.Folder),
            "filter" to icon(MiuixIcons.Symbol.Filter),
            "eye-off" to icon(MiuixIcons.Symbol.Hide),
            "eye" to icon(MiuixIcons.Symbol.Show),
            "check-check" to icon(MiuixIcons.Symbol.MarkAllAsRead),
            "mail" to icon(MiuixIcons.Symbol.MarkAsUnread),
            "check" to icon(MiuixIcons.Symbol.MarkAsRead),
            "server" to icon(MiuixIcons.Symbol.CloudService),
            "sparkles" to icon(MiuixIcons.Symbol.Ai),
            "database" to icon(MiuixIcons.Symbol.Data),
            "circle-alert" to icon(MiuixIcons.Symbol.Error),
        )
    }

    fun resolveSpec(name: String): AppIconSpec? = specs[name]

    fun resolve(name: String): VariableSymbol? = specs[name]?.symbol

    operator fun contains(name: String): Boolean = specs.containsKey(name)
}
