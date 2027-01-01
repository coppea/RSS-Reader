package cn.coppea.rssreader.core.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.defaultTextStyles as miuixDefaultTextStyles
import ui.feice.mochi.ios.MochiIosTheme
import ui.feice.mochi.theme.defaultTextStyles

// Mochi 侧的文字（仅给尚未迁移的 Mochi 组件用）：副标题从默认 15sp/20 调到 13sp/18。
private val RssTextStyles = defaultTextStyles().let { base ->
    base.copy(
        subhead = base.subhead.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
}

// miuix 侧的文字阶梯：用 miuix 的 textStyles 表达「设置体系收紧一档」。
// B4 起设置行是 miuix `BasicComponent`：行标题取 headline1 字号（15sp，Medium 由组件自带）、
// 行副标题/行尾值取 body2（13sp）、分组小标题 subtitle（13sp/18 半粗）、脚注 footnote1（12sp/16）。
internal val MiuixAppTextStyles = miuixDefaultTextStyles().let { base ->
    base.copy(
        headline1 = base.headline1.copy(fontSize = 15.sp),
        body1 = base.body1.copy(fontSize = 15.sp, lineHeight = 20.sp),
        body2 = base.body2.copy(fontSize = 13.sp),
        footnote1 = base.footnote1.copy(fontSize = 12.sp, lineHeight = 16.sp),
        subtitle = base.subtitle.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    )
}

/**
 * B1 起的外层主题：miuix（HyperOS 观感；ColorSchemeMode.System 跟随系统深色，不启用 Monet；primary 用 miuix 默认蓝）。
 * 内层保留 MochiIosTheme 给尚未迁移的 Mochi 组件兜底，B7 删 Mochi 时一起移除。
 */
@Composable
fun RssTheme(
    content: @Composable () -> Unit,
) {
    val themeController = remember { ThemeController(ColorSchemeMode.System) }
    MiuixTheme(
        controller = themeController,
        textStyles = MiuixAppTextStyles,
    ) {
        MochiIosTheme(
            pureBlackDark = true,
            glass = true,
            blur = true,
            textStyles = RssTextStyles,
            content = content,
        )
    }
}
