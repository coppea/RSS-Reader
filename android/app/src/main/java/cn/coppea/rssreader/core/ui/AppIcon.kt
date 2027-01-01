package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import top.yukonga.miuix.kmp.icon.symbol.ExpandLess
import top.yukonga.miuix.kmp.icon.symbol.ExpandMore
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
    val symbol = remember(name) { AppIconSymbols.resolve(name) } ?: return
    Icon(
        painter = rememberSymbolPainter(symbol, weight = SymbolWeights.Regular),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        tint = tint,
    )
}

/** 语义名 → miuix 符号表。HyperOS 符号没有 RSS 字形，`rss` 暂用 `Messages`（订阅内容流）。 */
internal object AppIconSymbols {
    private val symbols: Map<String, VariableSymbol> by lazy {
        mapOf(
            "x" to MiuixIcons.Symbol.Close,
            "rss" to MiuixIcons.Symbol.Messages,
            "refresh-cw" to MiuixIcons.Symbol.Refresh,
            "ellipsis" to MiuixIcons.Symbol.More,
            "star" to MiuixIcons.Symbol.Star,
            "star-filled" to MiuixIcons.Symbol.StarFill,
            "trash-2" to MiuixIcons.Symbol.Delete,
            "search" to MiuixIcons.Symbol.Search,
            "plus" to MiuixIcons.Symbol.Add,
            "layers" to MiuixIcons.Symbol.Layers,
            "chevron-right" to MiuixIcons.Symbol.ChevronForward,
            "chevron-left" to MiuixIcons.Symbol.ChevronBackward,
            "chevron-down" to MiuixIcons.Symbol.ExpandMore,
            "chevron-up" to MiuixIcons.Symbol.ExpandLess,
            "square" to MiuixIcons.Symbol.Stop,
            "sliders-horizontal" to MiuixIcons.Symbol.Tune,
            "share-2" to MiuixIcons.Symbol.Share,
            "play" to MiuixIcons.Symbol.Play,
            "pencil" to MiuixIcons.Symbol.Edit,
            "info" to MiuixIcons.Symbol.Info,
            "inbox" to MiuixIcons.Symbol.NoContent,
            "globe" to MiuixIcons.Symbol.OpenWithOtherApp,
            "folder" to MiuixIcons.Symbol.Folder,
            "filter" to MiuixIcons.Symbol.Filter,
            "eye-off" to MiuixIcons.Symbol.Hide,
            "eye" to MiuixIcons.Symbol.Show,
            "check-check" to MiuixIcons.Symbol.MarkAllAsRead,
            "mail" to MiuixIcons.Symbol.MarkAsUnread,
            "check" to MiuixIcons.Symbol.MarkAsRead,
            "server" to MiuixIcons.Symbol.CloudService,
            "sparkles" to MiuixIcons.Symbol.Ai,
            "database" to MiuixIcons.Symbol.Data,
            "circle-alert" to MiuixIcons.Symbol.Error,
        )
    }

    fun resolve(name: String): VariableSymbol? = symbols[name]

    operator fun contains(name: String): Boolean = symbols.containsKey(name)
}
