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
