package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.theme.surfaceVariantTint
import cn.coppea.rssreader.core.ui.MochiPill
import coil.ImageLoader
import coil.compose.AsyncImage
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiSheetState
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.glow.mochiPressIndication
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

internal fun EntrySummaryDto.withStateOverride(
    overrides: Map<Long, Pair<Boolean, Boolean>>,
): EntrySummaryDto {
    val ov = overrides[id] ?: return this
    return if (ov.first == read && ov.second == starred) {
        this
    } else {
        copy(read = ov.first, starred = ov.second)
    }
}

@Composable
internal fun CollapsedEntryRow(
    entry: EntrySummaryDto,
    slate: Color,
    onExpand: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val reason = entry.ruleHits.firstOrNull()?.ruleName?.takeIf { it.isNotBlank() } ?: "规则命中"
    val rowShape = MochiRoundedRectangle(0.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = mochiPressIndication(rowShape),
                onClick = onExpand,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MochiPill(text = "折叠", tint = slate)
        Text(
            text = entry.title.ifBlank { "无标题" },
            style = MochiTheme.textStyles.footnote,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = reason,
            style = MochiTheme.textStyles.footnote,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 92.dp),
        )
        MochiLucideIcon("chevron-down", size = 14.dp, tint = cs.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineEntryRow(
    entry: EntrySummaryDto,
    serverBase: String,
    showThumbnail: Boolean,
    showHiddenReason: Boolean,
    imageLoader: ImageLoader,
    orange: Color,
    blue: Color,
    amber: Color,
    purple: Color,
    onHostFallback: (String) -> Unit,
    onLabelClick: ((String) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val feedLabel = remember(entry.feedTitle, entry.feedSiteUrl) {
        RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl)
    }
    val relTime = remember(entry.publishedAt) { RssFormatters.relativeTime(entry.publishedAt) }

    val directThumb = remember(entry.thumbnailUrl, serverBase) {
        RssFormatters.resolveServerUrl(serverBase, entry.thumbnailUrl)
    }
    val proxyThumb = remember(entry.thumbnailProxyUrl, serverBase) {
        RssFormatters.resolveServerUrl(serverBase, entry.thumbnailProxyUrl)
    }
    var useProxy by remember(entry.id) { mutableStateOf(false) }
    val activeThumb = if (useProxy && proxyThumb != null) proxyThumb else directThumb

    val rowShape = MochiRoundedRectangle(0.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = mochiPressIndication(rowShape),
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!entry.read) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(MochiCapsule)
                            .background(orange),
                    )
                }
                MochiPill(
                    text = feedLabel,
                    tint = orange,
                    maxWidth = 148.dp,
                )
                if (relTime.isNotEmpty()) {
                    Text(
                        text = relTime,
                        style = MochiTheme.textStyles.footnote,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (entry.hasVideo) {
                    MochiPill(text = "视频", tint = purple)
                }
                if (entry.preferIframe) {
                    MochiPill(text = "原页", tint = blue)
                }
                if (entry.starred) {
                    MochiLucideIcon("star", size = 13.dp, tint = amber)
                }
                entry.labels.take(2).forEach { label ->
                    if (onLabelClick != null) {
                        MochiSurface(
                            shape = MochiCapsule,
                            color = softTint(cs.primary),
                            contentColor = cs.primary,
                            onClick = { onLabelClick(label) },
                        ) {
                            Text(
                                text = label,
                                style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .widthIn(max = 96.dp)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    } else {
                        MochiPill(
                            text = label,
                            tint = cs.primary,
                            maxWidth = 96.dp,
                        )
                    }
                }
            }

            Text(
                text = entry.title.ifBlank { "无标题" },
                style = MochiTheme.textStyles.body.copy(
                    fontWeight = if (entry.read) FontWeight.Normal else FontWeight.SemiBold,
                ),
                color = if (entry.read) cs.onSurfaceVariant else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (entry.snippet.isNotBlank()) {
                Text(
                    text = entry.snippet,
                    style = MochiTheme.textStyles.footnote,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showHiddenReason && entry.ruleHits.isNotEmpty()) {
                val hitNames = entry.ruleHits
                    .mapNotNull { it.ruleName.takeIf(String::isNotBlank) }
                    .joinToString("、")
                if (hitNames.isNotEmpty()) {
                    Text(
                        text = "命中规则：$hitNames",
                        style = MochiTheme.textStyles.footnote,
                        color = amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (showThumbnail && activeThumb != null) {
            val thumbShape = MochiRoundedRectangle(10.dp)
            AsyncImage(
                model = activeThumb,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = {
                    if (!useProxy && proxyThumb != null && proxyThumb != directThumb) {
                        useProxy = true
                        entry.thumbnailHost?.takeIf { it.isNotBlank() }?.let(onHostFallback)
                    }
                },
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(width = 76.dp, height = 58.dp)
                    .clip(thumbShape)
                    .background(surfaceVariantTint()),
            )
        } else {
            Spacer(Modifier.size(0.dp))
        }
    }
}

internal data class RightSwipeVisual(
    val label: String,
    val iconName: String,
    val tint: Color,
)

internal fun resolveRightSwipeVisual(
    action: SwipeGestureAction,
    entry: EntrySummaryDto,
    blue: Color,
    slate: Color,
    amber: Color,
    purple: Color,
): RightSwipeVisual = when (action) {
    SwipeGestureAction.TOGGLE_READ -> RightSwipeVisual(
        label = if (entry.read) "未读" else "已读",
        iconName = if (entry.read) "mail" else "check",
        tint = if (entry.read) slate else blue,
    )
    SwipeGestureAction.TOGGLE_STAR -> RightSwipeVisual(
        label = if (entry.starred) "取消星标" else "星标",
        iconName = "star",
        tint = amber,
    )
    SwipeGestureAction.OPEN_BROWSER -> RightSwipeVisual(
        label = "打开原页",
        iconName = "external-link",
        tint = purple,
    )
    SwipeGestureAction.NONE -> RightSwipeVisual(
        label = "",
        iconName = "check",
        tint = slate,
    )
}

@Composable
internal fun EntryQuickActionSheet(
    state: MochiSheetState,
    entry: EntrySummaryDto?,
    hasUnreadAbove: Boolean,
    hasUnreadBelow: Boolean,
    onToggleRead: (EntrySummaryDto) -> Unit,
    onToggleStar: (EntrySummaryDto) -> Unit,
    onMarkAboveRead: (EntrySummaryDto) -> Unit,
    onMarkBelowRead: (EntrySummaryDto) -> Unit,
    onOpenInBrowser: (EntrySummaryDto) -> Unit,
    onCopyLink: (EntrySummaryDto) -> Unit,
) {
    MochiSheet(state = state) {
        val target = entry
        MochiSheetHeader(
            title = target?.title?.ifBlank { "文章操作" } ?: "文章操作",
            actions = {
                MochiBarIconButton(
                    onClick = { state.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            if (target != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(bottom = 18.dp),
                ) {
                    MochiListSection(header = "快捷操作") {
                        MochiListButton(
                            text = if (target.read) "标为未读" else "标为已读",
                            onClick = {
                                state.hide()
                                onToggleRead(target)
                            },
                        )
                        MochiListButton(
                            text = if (target.starred) "取消星标" else "加入星标",
                            onClick = {
                                state.hide()
                                onToggleStar(target)
                            },
                        )
                    }

                    if (hasUnreadAbove || hasUnreadBelow) {
                        MochiListSection(header = "批量已读") {
                            if (hasUnreadAbove) {
                                MochiListButton(
                                    text = "将以上标为已读",
                                    onClick = {
                                        state.hide()
                                        onMarkAboveRead(target)
                                    },
                                )
                            }
                            if (hasUnreadBelow) {
                                MochiListButton(
                                    text = "将以下标为已读",
                                    onClick = {
                                        state.hide()
                                        onMarkBelowRead(target)
                                    },
                                )
                            }
                        }
                    }

                    if (target.url.isNotBlank()) {
                        MochiListSection(header = "原文链接") {
                            MochiListButton(
                                text = "在内置浏览器打开原页",
                                onClick = {
                                    state.hide()
                                    onOpenInBrowser(target)
                                },
                            )
                            MochiListButton(
                                text = "复制原文链接",
                                onClick = {
                                    state.hide()
                                    onCopyLink(target)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
