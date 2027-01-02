package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B6 自建分段选择（替换旧 `MochiSegmentedControl` / `MochiSegmentedDefaults`）：
 * 胶囊轨道（`surfaceContainerHigh`）+ 选中块（`surfaceContainer`），各项等宽，点按即切换（不做拖拽选中块与果冻变形）。
 * 选项数 2–5 个、文字短时用；更多选项用 [AppChip]。
 */
@Composable
fun AppSegmentedControl(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    items: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 36.dp,
) {
    if (items.isEmpty()) return
    val cs = MiuixTheme.colorScheme
    val style = MiuixTheme.textStyles.footnote1
    val selectedStyle = remember(style) { style.copy(fontWeight = FontWeight.SemiBold) }
    val current = selectedIndex.coerceIn(0, items.lastIndex)
    Row(
        modifier = modifier
            .then(if (!enabled) Modifier.alpha(0.38f) else Modifier)
            .height(height)
            .clip(AppCapsuleShape)
            .background(cs.surfaceContainerHigh)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, label ->
            val isSelected = index == current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(AppCapsuleShape)
                    .background(if (isSelected) cs.surfaceContainer else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        enabled = enabled,
                        role = Role.Tab,
                        onClick = { if (!isSelected) onSelect(index) },
                    )
                    .semantics { this.selected = isSelected },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = if (isSelected) selectedStyle else style,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
    }
}
