package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.softTint
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.icons.rememberMochiLucideIcon
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiSuperellipse
import ui.feice.mochi.theme.MochiTheme

val MochiIconTileShape: Shape = MochiSuperellipse()

@Composable
fun MochiIconTile(
    iconName: String,
    tint: Color,
    modifier: Modifier = Modifier,
    fallbackIconName: String = "rss",
    size: Dp = 38.dp,
    iconSize: Dp = size * 0.5f,
    containerColor: Color? = null,
) {
    val bg = containerColor ?: softTint(tint)
    val resolvedVector = rememberMochiLucideIcon(iconName)
    val safeName = if (resolvedVector != null) iconName else fallbackIconName

    Box(
        modifier = modifier
            .size(size)
            .clip(MochiIconTileShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        MochiLucideIcon(
            name = safeName,
            size = iconSize,
            tint = tint,
        )
    }
}

@Composable
fun MochiPill(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    maxWidth: Dp = Dp.Unspecified,
) {
    val bg = containerColor ?: softTint(tint)

    Box(
        modifier = modifier
            .let { base -> if (maxWidth != Dp.Unspecified) base.widthIn(max = maxWidth) else base }
            .clip(MochiCapsule)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
