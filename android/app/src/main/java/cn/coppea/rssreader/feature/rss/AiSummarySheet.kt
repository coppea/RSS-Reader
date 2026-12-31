package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiSheetState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.markdown.MochiMarkdown
import ui.feice.mochi.markdown.MochiMarkdownDefaults
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

/** 流式摘要的采样间隔：SSE 增量很密，按固定间隔喂给 MochiMarkdown，避免每个 delta 都解析并重排。 */
private const val SUMMARY_RENDER_INTERVAL_MS = 120L

@Composable
fun AiSummarySheet(
    state: MochiSheetState,
    text: String,
    model: String,
    loading: Boolean,
    error: String?,
    onStop: () -> Unit,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val accent = appTone(AppTone.Purple)

    val latestText by rememberUpdatedState(text)
    var displayText by remember { mutableStateOf(text) }
    // 终态或缓存水合时立刻同步；流式期间由下面的循环按固定间隔采样
    LaunchedEffect(text, loading) {
        if (!loading) {
            displayText = text
        }
    }
    LaunchedEffect(loading) {
        if (loading) {
            while (isActive) {
                displayText = latestText
                delay(SUMMARY_RENDER_INTERVAL_MS)
            }
        }
    }
    val markdownStyle = MochiMarkdownDefaults.style(blockSpacing = 8.dp)

    MochiSheet(state = state) {
        MochiSheetHeader(
            title = "AI 摘要",
            navigationIcon = {
                MochiBarIconButton(
                    onClick = { state.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x", size = 18.dp)
                }
            },
            actions = {
                if (loading) {
                    MochiBarIconButton(
                        onClick = onStop,
                        modifier = Modifier.semantics { contentDescription = "停止生成" },
                    ) {
                        MochiLucideIcon("square", size = 15.dp, tint = cs.error)
                    }
                } else if (text.isNotBlank()) {
                    MochiBarIconButton(
                        onClick = onCopy,
                        modifier = Modifier.semantics { contentDescription = "复制摘要" },
                    ) {
                        MochiLucideIcon("copy", size = 16.dp)
                    }
                    MochiBarIconButton(
                        onClick = onRetry,
                        modifier = Modifier.semantics { contentDescription = "重新生成摘要" },
                    ) {
                        MochiLucideIcon("refresh-cw", size = 16.dp)
                    }
                }
            },
        )
        MochiSheetContent {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
            ) {
                if (model.isNotBlank()) {
                    Text(
                        text = model,
                        style = MochiTheme.textStyles.footnote,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(MochiCapsule)
                            .background(softTint(accent))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                if (!error.isNullOrBlank()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MochiRoundedRectangle(14.dp))
                            .background(softTint(cs.error))
                            .padding(12.dp),
                    ) {
                        Text(
                            text = error.orEmpty(),
                            style = MochiTheme.textStyles.footnote,
                            color = cs.error,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MochiButton(onClick = onRetry) {
                                Text("重试")
                            }
                            MochiButton(onClick = onOpenSettings) {
                                Text("AI 设置")
                            }
                        }
                    }
                }

                when {
                    text.isNotBlank() -> {
                        SelectionContainer {
                            MochiMarkdown(
                                text = displayText,
                                style = markdownStyle,
                                onLinkClick = { url ->
                                    if (url.startsWith("http://") || url.startsWith("https://")) {
                                        onOpenLink(url)
                                        true
                                    } else {
                                        false
                                    }
                                },
                            )
                        }
                        if (loading) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MochiActivityIndicator(size = 12.dp, color = accent)
                                Text(
                                    text = "正在生成…",
                                    style = MochiTheme.textStyles.footnote,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    loading -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            MochiActivityIndicator(size = 16.dp, color = accent)
                            Text(
                                text = "正在生成摘要…",
                                style = MochiTheme.textStyles.footnote,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    error.isNullOrBlank() -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(MochiCapsule)
                                    .background(softTint(accent)),
                                contentAlignment = Alignment.Center,
                            ) {
                                MochiLucideIcon("sparkles", size = 20.dp, tint = accent)
                            }
                            Text(
                                text = "这篇还没有生成摘要",
                                style = MochiTheme.textStyles.footnote,
                                color = cs.onSurfaceVariant,
                            )
                            MochiButton(onClick = onRetry) {
                                Text("生成摘要")
                            }
                        }
                    }
                }
            }
        }
    }
}
