package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.LocalIndication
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.surfaceVariantTint
import cn.coppea.rssreader.core.ui.AppCapsuleShape
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppPill
import cn.coppea.rssreader.core.ui.AppSheetState
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixSheet
import cn.coppea.rssreader.core.ui.appRoundedShape
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import top.yukonga.miuix.kmp.basic.Text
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

@Composable
internal fun CollapsedEntryRow(
    entry: EntrySummaryDto,
    slate: Color,
    onExpand: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val reason = entry.ruleHits.firstOrNull()?.ruleName?.takeIf { it.isNotBlank() } ?: "规则命中"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onExpand,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppPill(text = "折叠", tint = slate)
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
    val cs = MiuixTheme.colorScheme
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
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
            Text(
                text = entry.title.ifBlank { "无标题" },
                style = MiuixTheme.textStyles.body1.copy(
                    fontWeight = if (entry.read) FontWeight.Normal else FontWeight.Bold,
                ),
                color = if (entry.read) cs.onSurfaceVariantSummary else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (entry.snippet.isNotBlank()) {
                Text(
                    text = entry.snippet,
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!entry.read) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(AppCapsuleShape)
                            .background(orange),
                    )
                }
                Text(
                    text = feedLabel,
                    style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 148.dp),
                )
                if (relTime.isNotEmpty()) {
                    Text(
                        text = relTime,
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary.copy(alpha = 0.72f),
                        maxLines = 1,
                    )
                }
                if (entry.hasVideo) {
                    AppPill(text = "视频", tint = purple)
                }
                if (entry.starred) {
                    AppIcon("star", size = 13.dp, tint = amber)
                }
                entry.labels.take(2).forEach { label ->
                    AppPill(
                        text = label,
                        tint = cs.primary,
                        maxWidth = 96.dp,
                        onClick = onLabelClick?.let { cb -> { cb(label) } },
                    )
                }
            }

            if (showHiddenReason && entry.ruleHits.isNotEmpty()) {
                val hitNames = entry.ruleHits
                    .mapNotNull { it.ruleName.takeIf(String::isNotBlank) }
                    .joinToString("、")
                if (hitNames.isNotEmpty()) {
                    Text(
                        text = "命中规则：$hitNames",
                        style = MiuixTheme.textStyles.footnote1,
                        color = amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (showThumbnail && activeThumb != null) {
            val thumbShape = appRoundedShape(10.dp)
            val context = LocalContext.current
            val density = LocalDensity.current
            val thumbW = with(density) { 76.dp.roundToPx() }
            val thumbH = with(density) { 58.dp.roundToPx() }
            val imageRequest = remember(activeThumb, thumbW, thumbH) {
                ImageRequest.Builder(context)
                    .data(activeThumb)
                    .size(thumbW, thumbH)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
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
                    .padding(top = 2.dp)
                    .size(width = 76.dp, height = 58.dp)
                    .clip(thumbShape)
                    .background(surfaceVariantTint()),
            )
        } else {
            Spacer(Modifier.size(0.dp))
        }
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
