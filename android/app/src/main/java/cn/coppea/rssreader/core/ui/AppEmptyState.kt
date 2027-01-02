package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B6 自建空态（替换旧 `MochiEmptyState`）：图标 + 标题 + 说明 + 可选操作按钮，居中竖排。
 * 几何沿用旧组件（图标区 56dp、左右 32dp、上下 24dp、元素间距 6dp）；颜色/字号改读 miuix 令牌：
 * 标题 `title3`（20sp，加粗居中，onSurface）；说明 `body1` 居中（onSurfaceVariantSummary）。
 */
@Composable
fun AppEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val cs = MiuixTheme.colorScheme
    val titleBase = MiuixTheme.textStyles.title3
    val bodyBase = MiuixTheme.textStyles.body1
    val titleStyle = remember(titleBase) {
        titleBase.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
    val messageStyle = remember(bodyBase) { bodyBase.copy(textAlign = TextAlign.Center) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            CompositionLocalProvider(LocalContentColor provides cs.onSurfaceVariantSummary) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .squircleBackground(
                            color = cs.surfaceContainerHigh,
                            topStart = 18.dp,
                            topEnd = 18.dp,
                            bottomEnd = 18.dp,
                            bottomStart = 18.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Text(
            text = title,
            style = titleStyle,
            color = cs.onSurface,
        )
        if (message != null) {
            Text(
                text = message,
                style = messageStyle,
                color = cs.onSurfaceVariantSummary,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(10.dp))
            action()
        }
    }
}
