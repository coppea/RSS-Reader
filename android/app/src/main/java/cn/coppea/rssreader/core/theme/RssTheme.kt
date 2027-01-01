package cn.coppea.rssreader.core.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import ui.feice.mochi.ios.MochiIosTheme
import ui.feice.mochi.theme.defaultTextStyles

// 副标题（MochiListRow 的 subtitle）从默认 15sp/20 调到 13sp/18，与分组页脚同一级，拉开和 17sp 标题的层级。
private val RssTextStyles = defaultTextStyles().let { base ->
    base.copy(
        subhead = base.subhead.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
}

// 设置体系专用的紧凑文字：分组小标题（navTitle）13sp 半粗、行标题/值（body）15sp/20、脚注 12sp/16。
// 在 FeatureSettingsScaffold 里只包住列表内容，顶栏标题与抽屉不受影响。
internal val CompactSettingsTextStyles = RssTextStyles.let { base ->
    base.copy(
        navTitle = base.navTitle.copy(fontSize = 13.sp, lineHeight = 18.sp),
        body = base.body.copy(fontSize = 15.sp, lineHeight = 20.sp),
        footnote = base.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp),
    )
}

/**
 * Pure iOS 26.5 appearance with liquid glass and frosted scroll edge blur,
 * matching coppea/MyTool visually with OLED pure black dark canvas.
 */
@Composable
fun RssTheme(
    content: @Composable () -> Unit,
) {
    MochiIosTheme(
        pureBlackDark = true,
        glass = true,
        blur = true,
        textStyles = RssTextStyles,
        content = content,
    )
}
