package cn.coppea.rssreader.feature.spike

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * B0 spike 专用：只用来验证 miuix 0.9.5-rc08 能在当前工具链下编译、过 lint、过 R8。
 * 不接入产品 UI，B1 真正挂主题时整文件删除。
 */
@Composable
fun MiuixSpikeScreen() {
    MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        var checked by remember { mutableStateOf(false) }
        Scaffold(
            topBar = { SmallTopAppBar(title = "Miuix spike") },
        ) { paddingValues ->
            Column(modifier = Modifier.padding(paddingValues).padding(16.dp)) {
                Text(text = "miuix 0.9.5-rc08", style = MiuixTheme.textStyles.body1)
                Card {
                    Text("Card + BasicComponent + Switch + Symbol")
                }
                BasicComponent(
                    title = "开关",
                    summary = "miuix Switch 冒烟项",
                )
                Switch(
                    checked = checked,
                    onCheckedChange = { checked = it },
                )
                Symbol(
                    symbol = MiuixIcons.Symbol.Search,
                    contentDescription = "Search",
                    weight = SymbolWeights.Medium,
                    tint = MiuixTheme.colorScheme.onBackground,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
