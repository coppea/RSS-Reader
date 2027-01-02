package cn.coppea.rssreader.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Squircle-styled segmented control aligned with miuix / HyperOS surfaces:
 * track uses `surfaceContainerHigh` (12dp squircle), active segment uses `surfaceContainer`
 * (10dp squircle) with animated background transition.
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
            .squircleBackground(
                color = cs.surfaceContainerHigh,
                topStart = 12.dp,
                topEnd = 12.dp,
                bottomEnd = 12.dp,
                bottomStart = 12.dp,
            )
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, label ->
            val isSelected = index == current
            val segmentBg by animateColorAsState(
                targetValue = if (isSelected) cs.surfaceContainer else Color.Transparent,
                animationSpec = tween(durationMillis = 150),
                label = "segmentBg",
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) cs.onSurface else cs.onSurfaceVariantSummary,
                animationSpec = tween(durationMillis = 150),
                label = "segmentText",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .squircleBackground(
                        color = segmentBg,
                        topStart = 10.dp,
                        topEnd = 10.dp,
                        bottomEnd = 10.dp,
                        bottomStart = 10.dp,
                    )
                    .clip(appRoundedShape(10.dp))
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
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
    }
}
