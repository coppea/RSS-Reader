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

// 副标题（MochiListRow 的 subtitle）从默认 15sp/20 调到 13sp/18，与分组页脚同一级，拉开和 17sp 标题的层级。
private val RssTextStyles = defaultTextStyles().let { base ->
    base.copy(
        subhead = base.subhead.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
}

// 设置体系专用的紧凑文字（Mochi 口径）：分组小标题（navTitle）13sp 半粗、行标题/值（body）15sp/20、脚注 12sp/16。
// B4 迁移设置行之前仍由 FeatureSettingsScaffold 包给 Mochi 组件用，B4 完成后删除。
internal val CompactSettingsTextStyles = RssTextStyles.let { base ->
    base.copy(
        navTitle = base.navTitle.copy(fontSize = 13.sp, lineHeight = 18.sp),
        body = base.body.copy(fontSize = 15.sp, lineHeight = 20.sp),
        footnote = base.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp),
    )
}

// miuix 侧的文字阶梯：把「设置体系收紧一档」的同一意图用 miuix 的 textStyles 表达。
// 行标题/值 body1 15sp/20、脚注 footnote1 12sp/16、分组小标题 subtitle 13sp/18 半粗；
// B2/B4 迁到 miuix 的组件自动继承，Mochi 组件不受影响（仍读上面的 CompactSettingsTextStyles）。
internal val MiuixAppTextStyles = miuixDefaultTextStyles().let { base ->
    base.copy(
        body1 = base.body1.copy(fontSize = 15.sp, lineHeight = 20.sp),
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
