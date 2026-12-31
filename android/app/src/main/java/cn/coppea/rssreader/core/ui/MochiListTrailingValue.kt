package cn.coppea.rssreader.core.ui

import androidx.compose.runtime.Composable
import ui.feice.mochi.basic.Text
import ui.feice.mochi.theme.MochiTheme

/**
 * 双行列表行（带 subtitle）的行尾数值。
 *
 * MochiListRow 自带的 `value` 在有副标题时会缩进标题行、与标题共用基线，看起来偏上；
 * 这里走 `trailing` 槽位，才能相对整行垂直居中。字色和字号与单行行的 `value` 保持一致。
 */
@Composable
fun MochiListTrailingValue(text: String) {
    Text(
        text = text,
        style = MochiTheme.textStyles.body,
        color = MochiTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}
