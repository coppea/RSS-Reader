package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B6 自建「加载更多」（替换旧 `MochiLoadMoreState` / `MochiLoadMore` / `MochiLoadMoreEffect`）。
 *
 * 行为对齐旧组件：
 * - 状态机四态：`Idle`（只有这一态会自动加载）/ `Loading` / `Failed(message)` / `End`；
 * - 自动加载：滚到离末尾 `prefetchDistance` 项以内触发一次，失败不会自动重试，内容不满一屏时继续加载直到填满；
 * - 加载很快完成时不闪转圈：空白态进入 Loading 先等 300ms，转圈一旦出现至少停留 500ms；
 * - 各状态同高（按两行脚注文字留高），切换不跳；失败态 `liveRegion = Polite` 播报。
 */
@Immutable
sealed interface LoadMoreState {
    /** 没有在加载，后面可能还有内容。只有这个状态会自动加载。 */
    data object Idle : LoadMoreState

    /** 正在加载。第一页或刷新还没有完成时也用它，避免同时请求下一页。 */
    data object Loading : LoadMoreState

    /** 加载失败，等用户点重试。 */
    data class Failed(val message: String) : LoadMoreState

    /** 已经全部加载完。 */
    data object End : LoadMoreState
}

@Composable
fun AppLoadMore(
    state: LoadMoreState,
    onLoadMore: () -> Unit,
    retryText: String,
    modifier: Modifier = Modifier,
    loadText: String? = null,
    loadingText: String? = null,
    endText: String? = null,
) {
    val shown = rememberShownState(state, delayLoading = loadText == null)
    val currentState by rememberUpdatedState(state)
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val textStyle = MiuixTheme.textStyles.footnote1
    val textColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val lineHeight = textStyle.lineHeight
    val rowHeight = if (lineHeight.isSp) {
        maxOf(MinRowHeight, with(LocalDensity.current) { lineHeight.toDp() } * MessageMaxLines + TextVerticalPadding * 2)
    } else {
        MinRowHeight
    }
    val load: (LoadMoreState) -> Unit = { slot -> if (currentState == slot) currentOnLoadMore() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = rowHeight)
            .semantics { if (shown is LoadMoreState.Failed) liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (val slot = shown) {
            LoadMoreState.Idle -> if (loadText != null) {
                LoadMoreButton(loadText, onClick = { load(slot) })
            }

            LoadMoreState.Loading -> Row(
                modifier = Modifier.semantics(mergeDescendants = true) { },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    size = 18.dp,
                    colors = ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = textColor),
                )
                if (loadingText != null) {
                    Text(
                        text = loadingText,
                        modifier = Modifier.weight(1f, fill = false),
                        color = textColor,
                        style = textStyle,
                        maxLines = MessageMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is LoadMoreState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                val hasMessage = slot.message.isNotBlank()
                if (hasMessage) {
                    Text(
                        text = slot.message,
                        modifier = Modifier.weight(1f, fill = false),
                        color = textColor,
                        style = textStyle,
                        maxLines = MessageMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LoadMoreButton(
                    text = retryText,
                    onClick = { load(slot) },
                    modifier = if (hasMessage) Modifier.padding(start = ButtonGap) else Modifier,
                )
            }

            LoadMoreState.End -> if (endText != null) {
                Text(
                    text = endText,
                    color = textColor,
                    style = remember(textStyle) { textStyle.copy(textAlign = TextAlign.Center) },
                    maxLines = MessageMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 列表快滑到底时自动加载下一页，和 [AppLoadMore] 一起使用；不显示内容，放在列表外面。
 * 只在 [LoadMoreState.Idle] 时加载，每次空闲只调用一次；内容不满一屏也会继续加载直到填满或 `End`。
 */
@Composable
fun LoadMoreEffect(
    listState: LazyListState,
    state: LoadMoreState,
    onLoadMore: () -> Unit,
    prefetchDistance: Int = 3,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val idle = state == LoadMoreState.Idle
    LaunchedEffect(listState, idle, prefetchDistance) {
        if (!idle) return@LaunchedEffect
        // 新内容和空闲状态同时到达时列表还没重新排版，等下一帧再读 layoutInfo，避免误判仍在底部
        withFrameNanos { }
        var requestedCount = 0
        snapshotFlow { listState.layoutInfo.let { if (it.isNearEnd(prefetchDistance)) it.totalItemsCount else 0 } }
            .collect { count ->
                if (count != 0 && count != requestedCount) {
                    requestedCount = count
                    currentOnLoadMore()
                }
            }
    }
}

private fun LazyListLayoutInfo.isNearEnd(distance: Int): Boolean {
    val last = visibleItemsInfo.lastOrNull() ?: return false
    return last.index >= totalItemsCount - 1 - distance.coerceAtLeast(0)
}

/**
 * 画面上显示的状态：空白时进入 Loading 先等 [LoadingDelayNanos]，这段时间内有结果就不出现转圈；
 * 转圈出现后至少停留 [LoadingHoldNanos]。
 */
@Composable
private fun rememberShownState(state: LoadMoreState, delayLoading: Boolean): LoadMoreState {
    var shown by remember { mutableStateOf(state) }
    val loadingSince = remember { mutableStateOf<Long?>(null) }
    val currentDelayLoading by rememberUpdatedState(delayLoading)
    LaunchedEffect(state) {
        if (state == shown) return@LaunchedEffect
        if (state == LoadMoreState.Loading) {
            val start = withFrameNanos { it }
            loadingSince.value = if (shown !is LoadMoreState.Failed && currentDelayLoading) {
                awaitFrameAt(start + LoadingDelayNanos)
            } else {
                start
            }
        } else if (shown == LoadMoreState.Loading) {
            loadingSince.value?.let { awaitFrameAt(it + LoadingHoldNanos) }
        }
        shown = state
    }
    return shown
}

private suspend fun awaitFrameAt(timeNanos: Long): Long {
    while (true) {
        val now = withFrameNanos { it }
        if (now >= timeNanos) return now
    }
}

@Composable
private fun LoadMoreButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MiuixTheme.colorScheme
    val footnote = MiuixTheme.textStyles.footnote1
    TextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            color = Color.Transparent,
            disabledColor = Color.Transparent,
            textColor = cs.primary,
            disabledTextColor = cs.disabledOnSecondaryVariant,
        ),
        textStyle = remember(footnote) { footnote.copy(fontWeight = FontWeight.SemiBold) },
        minHeight = 44.dp,
    )
}

private const val MessageMaxLines = 2
private const val LoadingDelayNanos = 300_000_000L
private const val LoadingHoldNanos = 500_000_000L
private val MinRowHeight = 56.dp
private val TextVerticalPadding = 8.dp
private val ButtonGap = 12.dp
