package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.AppCapsuleShape
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSheetState
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixSheet
import cn.coppea.rssreader.core.ui.appRoundedShape
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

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

/**
 * Immutable, pre-formatted row model for timeline cards so Compose can skip
 * recomposing unchanged cards during scroll and sibling state mutations.
 */
@Immutable
internal data class TimelineEntryRowModel(
    val id: Long,
    val title: String,
    val snippet: String,
    val feedLabel: String,
    val relTime: String,
    val read: Boolean,
    val starred: Boolean,
    val hasVideo: Boolean,
    val directThumb: String?,
    val proxyThumb: String?,
    val thumbnailHost: String?,
    val labels: ImmutableList<String>,
    val hiddenReason: String?,
)

internal fun buildTimelineEntryRowModel(
    entry: EntrySummaryDto,
    serverBase: String,
    showHiddenReason: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): TimelineEntryRowModel {
    val hiddenReason = if (showHiddenReason && entry.ruleHits.isNotEmpty()) {
        entry.ruleHits
            .mapNotNull { it.ruleName.trim().takeIf(String::isNotEmpty) }
            .takeIf { it.isNotEmpty() }
            ?.joinToString("、")
            ?.let { "命中规则：$it" }
    } else {
        null
    }
    return TimelineEntryRowModel(
        id = entry.id,
        title = entry.title.ifBlank { "无标题" },
        snippet = entry.snippet.trim(),
        feedLabel = RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl),
        relTime = RssFormatters.relativeTime(entry.publishedAt, nowMs),
        read = entry.read,
        starred = entry.starred,
        hasVideo = entry.hasVideo,
        directThumb = RssFormatters.resolveServerUrl(serverBase, entry.thumbnailUrl),
        proxyThumb = RssFormatters.resolveServerUrl(serverBase, entry.thumbnailProxyUrl),
        thumbnailHost = entry.thumbnailHost?.takeIf { it.isNotBlank() },
        labels = entry.labels.take(2).toImmutableList(),
        hiddenReason = hiddenReason,
    )
}

@Composable
internal fun CollapsedEntryRow(
    entry: EntrySummaryDto,
    slate: Color,
    onExpand: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val reason = entry.ruleHits.firstOrNull()?.ruleName?.takeIf { it.isNotBlank() } ?: "规则命中"
    Card(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            modifier = Modifier.fillMaxWidth(),
            onClick = onExpand,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .squircleBackground(
                            color = softTint(slate),
                            topStart = 6.dp,
                            topEnd = 6.dp,
                            bottomEnd = 6.dp,
                            bottomStart = 6.dp,
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "折叠",
                        style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                        color = slate,
                        maxLines = 1,
                    )
                }
                Text(
                    text = entry.title.ifBlank { "无标题" },
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = reason,
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 92.dp),
                )
                AppIcon("chevron-down", size = 14.dp, tint = cs.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
internal fun TimelineEntryRow(
    model: TimelineEntryRowModel,
    showThumbnail: Boolean,
    imageLoader: ImageLoader,
    amber: Color,
    onHostFallback: (String) -> Unit,
    onLabelClick: ((String) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    var useProxy by remember(model.id) { mutableStateOf(false) }
    val activeThumb = if (useProxy && model.proxyThumb != null) model.proxyThumb else model.directThumb

    Card(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            modifier = Modifier.fillMaxWidth(),
            onClick = onClick,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.title,
                        style = MiuixTheme.textStyles.body1.copy(
                            fontWeight = if (model.read) FontWeight.Normal else FontWeight.SemiBold,
                        ),
                        color = if (model.read) cs.onSurfaceVariantSummary else cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (model.snippet.isNotEmpty()) {
                        Text(
                            text = model.snippet,
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.onSurfaceVariantSummary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Single-line meta row (replaces FlowRow to eliminate secondary layout pass)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!model.read) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(AppCapsuleShape)
                                    .background(cs.primary),
                            )
                        }
                        Text(
                            text = model.feedLabel,
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (model.relTime.isNotEmpty()) {
                            Text(
                                text = model.relTime,
                                style = MiuixTheme.textStyles.footnote1,
                                color = cs.onSurfaceVariantSummary.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                        if (model.hasVideo) {
                            Box(
                                modifier = Modifier
                                    .squircleBackground(
                                        color = softTint(cs.primary),
                                        topStart = 6.dp,
                                        topEnd = 6.dp,
                                        bottomEnd = 6.dp,
                                        bottomStart = 6.dp,
                                    )
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                AppIcon("play", size = 11.dp, tint = cs.primary, contentDescription = "含视频")
                            }
                        }
                        if (model.starred) {
                            AppIcon("star-filled", size = 13.dp, tint = amber, contentDescription = "已星标")
                        }
                    }

                    if (model.labels.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            model.labels.forEach { label ->
                                TimelineLabelBadge(
                                    text = label,
                                    tint = cs.primary,
                                    onClick = onLabelClick?.let { cb -> { cb(label) } },
                                )
                            }
                        }
                    }

                    if (model.hiddenReason != null) {
                        Text(
                            text = model.hiddenReason,
                            style = MiuixTheme.textStyles.footnote1,
                            color = amber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (showThumbnail && activeThumb != null) {
                    val context = LocalContext.current
                    val density = LocalDensity.current
                    val thumbW = with(density) { 84.dp.roundToPx() }
                    val thumbH = with(density) { 62.dp.roundToPx() }
                    val imageRequest = remember(activeThumb, thumbW, thumbH) {
                        ImageRequest.Builder(context)
                            .data(activeThumb)
                            .size(thumbW, thumbH)
                            .crossfade(false)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(width = 84.dp, height = 62.dp)
                            .squircleBackground(
                                color = cs.surfaceContainerHigh,
                                topStart = 12.dp,
                                topEnd = 12.dp,
                                bottomEnd = 12.dp,
                                bottomStart = 12.dp,
                            )
                            .clip(appRoundedShape(12.dp)),
                    ) {
                        AsyncImage(
                            model = imageRequest,
                            imageLoader = imageLoader,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onError = {
                                if (!useProxy && model.proxyThumb != null && model.proxyThumb != model.directThumb) {
                                    useProxy = true
                                    model.thumbnailHost?.let(onHostFallback)
                                }
                            },
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineLabelBadge(
    text: String,
    tint: Color,
    onClick: (() -> Unit)?,
) {
    val bg = softTint(tint)
    val mod = Modifier
        .widthIn(max = 104.dp)
        .squircleBackground(
            color = bg,
            topStart = 6.dp,
            topEnd = 6.dp,
            bottomEnd = 6.dp,
            bottomStart = 6.dp,
        )
        .clip(appRoundedShape(6.dp))
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
            } else {
                Modifier
            },
        )
        .padding(horizontal = 7.dp, vertical = 2.dp)
    Box(modifier = mod, contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun EntryQuickActionSheet(
    state: AppSheetState,
    entry: EntrySummaryDto?,
    onMarkAboveRead: (EntrySummaryDto) -> Unit,
    onMarkBelowRead: (EntrySummaryDto) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val target = entry
    MiuixSheet(
        state = state,
        title = "批量已读",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
    ) {
        if (target != null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                Text(
                    text = target.title.ifBlank { "无标题" },
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                MiuixListSection {
                    MiuixListButton(
                        text = "此条及以上标为已读",
                        onClick = {
                            state.hide()
                            onMarkAboveRead(target)
                        },
                    )
                    MiuixListButton(
                        text = "此条及以下标为已读",
                        onClick = {
                            state.hide()
                            onMarkBelowRead(target)
                        },
                    )
                }
            }
        }
    }
}
