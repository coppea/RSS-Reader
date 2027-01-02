package cn.coppea.rssreader.feature.rss

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.appRoundedShape
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class ScrollbarItemSpan(
    val index: Int,
    val offset: Int,
    val size: Int,
)

internal data class ScrollbarThumbGeometry(
    val thumbFraction: Float,
    val offsetFraction: Float,
)

internal data class NativeImageDisplaySize(
    val widthDp: Float?,
    val maxHeightDp: Float?,
    val aspectRatio: Float?,
    val fillWidth: Boolean,
)

internal fun resolveNativeImageSizeDp(
    declaredWidthPx: Int?,
    declaredHeightPx: Int?,
    decodedWidthPx: Int?,
    decodedHeightPx: Int?,
    maxContainerWidthDp: Float,
): NativeImageDisplaySize {
    val safeMaxW = maxContainerWidthDp.coerceAtLeast(1f)
    val declW = declaredWidthPx?.takeIf { it > 0 }?.toFloat()
    val declH = declaredHeightPx?.takeIf { it > 0 }?.toFloat()
    val decW = decodedWidthPx?.takeIf { it > 0 }?.toFloat()
    val decH = decodedHeightPx?.takeIf { it > 0 }?.toFloat()
    val decodedRatio = if (decW != null && decH != null) {
        (decW / decH).coerceIn(0.05f, 20f)
    } else {
        null
    }

    return when {
        declW != null && declH != null -> {
            val ratio = (declW / declH).coerceIn(0.05f, 20f)
            val fill = declW >= safeMaxW
            NativeImageDisplaySize(
                widthDp = if (fill) safeMaxW else declW,
                maxHeightDp = null,
                aspectRatio = ratio,
                fillWidth = fill,
            )
        }
        declW != null -> {
            val fill = declW >= safeMaxW
            NativeImageDisplaySize(
                widthDp = if (fill) safeMaxW else declW,
                maxHeightDp = null,
                aspectRatio = decodedRatio,
                fillWidth = fill,
            )
        }
        declH != null -> {
            if (decodedRatio != null) {
                val naturalW = declH * decodedRatio
                val fill = naturalW >= safeMaxW
                NativeImageDisplaySize(
                    widthDp = if (fill) safeMaxW else naturalW.coerceAtLeast(1f),
                    maxHeightDp = null,
                    aspectRatio = decodedRatio,
                    fillWidth = fill,
                )
            } else {
                NativeImageDisplaySize(
                    widthDp = null,
                    maxHeightDp = declH.coerceAtMost(safeMaxW * 2f),
                    aspectRatio = null,
                    fillWidth = false,
                )
            }
        }
        decW != null && decH != null -> {
            val fill = decW >= safeMaxW
            NativeImageDisplaySize(
                widthDp = if (fill) safeMaxW else decW,
                maxHeightDp = null,
                aspectRatio = decodedRatio,
                fillWidth = fill,
            )
        }
        else -> NativeImageDisplaySize(
            widthDp = null,
            maxHeightDp = null,
            aspectRatio = null,
            fillWidth = false,
        )
    }
}

internal fun computeLazyListScrollbarGeometry(
    totalItemsCount: Int,
    visibleItems: List<ScrollbarItemSpan>,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    beforeContentPadding: Int,
    afterContentPadding: Int,
    canScrollForward: Boolean,
    canScrollBackward: Boolean,
    minThumbFraction: Float = 0.06f,
): ScrollbarThumbGeometry? {
    if ((!canScrollForward && !canScrollBackward) || totalItemsCount <= 0 || visibleItems.isEmpty()) {
        return null
    }
    val viewportHeight = (viewportEndOffset - viewportStartOffset).coerceAtLeast(1)
    val first = visibleItems.first()
    val last = visibleItems.last()
    if (first.index == 0 && last.index == totalItemsCount - 1) {
        val contentTop = first.offset - beforeContentPadding
        val contentBottom = last.offset + last.size + afterContentPadding
        val totalContentPx = (contentBottom - contentTop).coerceAtLeast(viewportHeight)
        val maxScrollPx = totalContentPx - viewportHeight
        if (maxScrollPx <= 0) return null
        val thumbFraction = (viewportHeight.toFloat() / totalContentPx.toFloat()).coerceIn(minThumbFraction, 1f)
        val scrolledPx = (viewportStartOffset - contentTop).coerceIn(0, maxScrollPx)
        val offsetFraction = when {
            !canScrollBackward -> 0f
            !canScrollForward -> 1f
            else -> scrolledPx.toFloat() / maxScrollPx.toFloat()
        }
        return ScrollbarThumbGeometry(thumbFraction = thumbFraction, offsetFraction = offsetFraction)
    }

    var visibleItemsSpan = 0f
    for (item in visibleItems) {
        if (item.size > 0) {
            val visStart = maxOf(item.offset, viewportStartOffset)
            val visEnd = minOf(item.offset + item.size, viewportEndOffset)
            visibleItemsSpan += (visEnd - visStart).coerceAtLeast(0).toFloat() / item.size.toFloat()
        }
    }
    val safeVisibleSpan = visibleItemsSpan.coerceIn(0.01f, totalItemsCount.toFloat())
    val thumbFraction = (safeVisibleSpan / totalItemsCount.toFloat()).coerceIn(minThumbFraction, 1f)
    val firstHiddenTop = (viewportStartOffset - first.offset).coerceAtLeast(0).toFloat() / first.size.coerceAtLeast(1).toFloat()
    val firstFractionalIndex = (first.index.toFloat() + firstHiddenTop).coerceIn(0f, totalItemsCount.toFloat())
    val maxScrollIndex = (totalItemsCount.toFloat() - safeVisibleSpan).coerceAtLeast(0.001f)
    val offsetFraction = when {
        !canScrollBackward -> 0f
        !canScrollForward -> 1f
        else -> (firstFractionalIndex / maxScrollIndex).coerceIn(0f, 1f)
    }
    return ScrollbarThumbGeometry(thumbFraction = thumbFraction, offsetFraction = offsetFraction)
}

/**
 * Pure Compose native article reader for standard text + image RSS entries.
 *
 * Delivers <16ms first frames, direct Coil image cache sharing with the timeline,
 * native text selection, inline AI summary card, bilingual translation, and
 * in-page find highlighting — zero WebView overhead on regular posts.
 */
@Composable
internal fun ArticleNativeReader(
    entry: EntryDetailDto,
    doc: NativeArticleDocument,
    imageLoader: ImageLoader,
    isDark: Boolean,
    fontSizeSp: Int,
    lineHeight: Float,
    topInsetDp: Int,
    bottomInsetDp: Int,
    showExtractWarn: Boolean,
    translateMode: AiTranslateMode,
    translatedTitle: String?,
    translatedBlocks: Map<String, String>,
    summaryExpanded: Boolean,
    summaryLoading: Boolean,
    summaryError: String?,
    summaryMarkdown: String,
    findMatches: List<NativeFindMatch>,
    activeFindOrdinal: Int,
    onAtBottomChange: (Boolean) -> Unit,
    onScrollDelta: (dyDp: Float, showTitle: Boolean, nearTop: Boolean) -> Unit,
    onTapBody: () -> Unit,
    onFeedClick: () -> Unit,
    onTitleClick: () -> Unit,
    onOpenExternal: (String) -> Unit,
    onImageClick: (urls: List<String>, index: Int) -> Unit,
    onImageFallback: (host: String) -> Unit,
    onRetryExtract: () -> Unit,
    onSummaryAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val density = LocalDensity.current
    val pageBg = if (isDark) Color.Black else Color.White
    val cardBg = if (isDark) cs.surfaceContainer else cs.surfaceContainerHigh
    val cardBgElevated = if (isDark) cs.surfaceContainerHigh else cs.surfaceContainer
    val summaryBg = cs.primary.copy(alpha = if (isDark) 0.14f else 0.06f)
    val summaryBorder = cs.primary.copy(alpha = if (isDark) 0.28f else 0.16f)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = 0)
    val latestOnAtBottomChange by rememberUpdatedState(onAtBottomChange)
    val latestOnScrollDelta by rememberUpdatedState(onScrollDelta)
    val latestOnTapBody by rememberUpdatedState(onTapBody)
    val bodyLineHeightSp = (fontSizeSp * lineHeight).sp
    val bodyStyle = TextStyle(
        fontSize = fontSizeSp.sp,
        lineHeight = bodyLineHeightSp,
        color = cs.onSurface,
    )

    val imageIndexMap = remember(doc.blocks) {
        val map = HashMap<Int, Int>()
        var idx = 0
        doc.blocks.forEachIndexed { blockIdx, block ->
            if (block is ArticleNativeBlock.ImageBlock) {
                map[blockIdx] = idx
                idx += 1
            }
        }
        map
    }

    val matchesByBlock = remember(findMatches) {
        findMatches.groupBy { it.blockIndex }
    }
    val activeMatch = findMatches.getOrNull(activeFindOrdinal)

    // Scroll to active find match
    LaunchedEffect(activeMatch?.blockIndex, activeFindOrdinal) {
        val targetBlock = activeMatch?.blockIndex ?: return@LaunchedEffect
        // Header occupies item 0
        listState.animateScrollToItem(targetBlock + 1)
    }

    // Track atBottom & header chrome thresholds
    LaunchedEffect(entry.id, listState, doc.blocks.size) {
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val canScroll = listState.canScrollForward || listState.canScrollBackward
            val atBottom = !canScroll || !listState.canScrollForward
            val showTitle = firstIdx > 0 || listState.firstVisibleItemScrollOffset > with(density) { 72.dp.roundToPx() }
            val nearTop = firstIdx == 0 && listState.firstVisibleItemScrollOffset < with(density) { 28.dp.roundToPx() }
            Triple(atBottom, showTitle, nearTop)
        }
            .distinctUntilChanged()
            .collect { (atBottom, showTitle, nearTop) ->
                latestOnAtBottomChange(atBottom)
                latestOnScrollDelta(0f, showTitle, nearTop)
            }
    }

    var scrollbarVisible by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            scrollbarVisible = true
        } else if (scrollbarVisible) {
            delay(900L)
            scrollbarVisible = false
        }
    }
    val scrollbarAlpha by animateFloatAsState(
        targetValue = if (scrollbarVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (scrollbarVisible) 120 else 320),
        label = "nativeReaderScrollbarAlpha",
    )
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
    val thumbColor = cs.onSurface
    val thumbBaseAlpha = if (isDark) 0.34f else 0.24f

    val nestedScroll = remember(density, listState) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val dyPx = -consumed.y
                if (dyPx != 0f) {
                    val dyDp = dyPx / density.density
                    val firstIdx = listState.firstVisibleItemIndex
                    val showTitle = firstIdx > 0 || listState.firstVisibleItemScrollOffset > with(density) { 72.dp.roundToPx() }
                    val nearTop = firstIdx == 0 && listState.firstVisibleItemScrollOffset < with(density) { 28.dp.roundToPx() }
                    latestOnScrollDelta(dyDp, showTitle, nearTop)
                }
                return Offset.Zero
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pageBg)
            .nestedScroll(nestedScroll)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { latestOnTapBody() })
            },
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = topInsetDp.dp,
                bottom = bottomInsetDp.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    if (scrollbarAlpha <= 0.005f) return@drawWithContent
                    val info = listState.layoutInfo
                    val geometry = computeLazyListScrollbarGeometry(
                        totalItemsCount = info.totalItemsCount,
                        visibleItems = info.visibleItemsInfo.map {
                            ScrollbarItemSpan(index = it.index, offset = it.offset, size = it.size)
                        },
                        viewportStartOffset = info.viewportStartOffset,
                        viewportEndOffset = info.viewportEndOffset,
                        beforeContentPadding = info.beforeContentPadding,
                        afterContentPadding = info.afterContentPadding,
                        canScrollForward = listState.canScrollForward,
                        canScrollBackward = listState.canScrollBackward,
                    ) ?: return@drawWithContent
                    val trackTop = statusBarTopPx + 8.dp.toPx()
                    val trackBottom = size.height - navBarBottomPx - 8.dp.toPx()
                    val trackHeight = (trackBottom - trackTop).coerceAtLeast(0f)
                    if (trackHeight <= 0f) return@drawWithContent
                    val thumbWidth = 3.dp.toPx()
                    val endMargin = 3.dp.toPx()
                    val minThumbHeight = 36.dp.toPx().coerceAtMost(trackHeight)
                    val thumbHeight = (trackHeight * geometry.thumbFraction).coerceIn(minThumbHeight, trackHeight)
                    val thumbTop = trackTop + (trackHeight - thumbHeight) * geometry.offsetFraction
                    drawRoundRect(
                        color = thumbColor.copy(alpha = thumbBaseAlpha * scrollbarAlpha),
                        topLeft = Offset(size.width - endMargin - thumbWidth, thumbTop),
                        size = Size(thumbWidth, thumbHeight),
                        cornerRadius = CornerRadius(thumbWidth / 2f, thumbWidth / 2f),
                    )
                },
        ) {
            // Header: Meta, Title, Rule Hits, Extract Warn, AI Summary
            item(key = "native-header", contentType = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NativeArticleMetaRow(
                        entry = entry,
                        onFeedClick = onFeedClick,
                    )

                    val hasUrl = entry.url.isNotBlank()
                    val titleText = entry.title.ifBlank { "无标题" }
                    val showOriginalTitle = translateMode != AiTranslateMode.TRANSLATED || translatedTitle.isNullOrBlank()
                    if (showOriginalTitle) {
                        Text(
                            text = titleText,
                            style = MiuixTheme.textStyles.title2.copy(
                                fontWeight = FontWeight.Bold,
                                lineHeight = 30.sp,
                            ),
                            color = cs.onSurface,
                            modifier = if (hasUrl) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onTitleClick,
                                )
                            } else {
                                Modifier
                            },
                        )
                    }
                    if (translateMode != AiTranslateMode.ORIGINAL && !translatedTitle.isNullOrBlank()) {
                        Text(
                            text = translatedTitle,
                            style = MiuixTheme.textStyles.title3.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 28.sp,
                            ),
                            color = cs.onSurfaceSecondary,
                            modifier = if (hasUrl) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onTitleClick,
                                )
                            } else {
                                Modifier
                            },
                        )
                    }

                    val ruleNames = entry.ruleHits
                        .mapNotNull { it.ruleName.trim().takeIf(String::isNotEmpty) }
                        .joinToString("、")
                    if (ruleNames.isNotEmpty()) {
                        Text(
                            text = "命中规则：$ruleNames",
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.onSurfaceVariantSummary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .squircleBackground(
                                    color = cardBg,
                                    topStart = 10.dp,
                                    topEnd = 10.dp,
                                    bottomEnd = 10.dp,
                                    bottomStart = 10.dp,
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }

                    if (showExtractWarn && !entry.extractionError.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .squircleBackground(
                                    color = softTint(cs.error),
                                    topStart = 12.dp,
                                    topEnd = 12.dp,
                                    bottomEnd = 12.dp,
                                    bottomStart = 12.dp,
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "原文抓取失败：${entry.extractionError}（当前显示订阅源内容）",
                                style = MiuixTheme.textStyles.footnote1,
                                color = cs.error,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "重试",
                                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.error,
                                modifier = Modifier
                                    .squircleBackground(
                                        color = cardBgElevated,
                                        topStart = 8.dp,
                                        topEnd = 8.dp,
                                        bottomEnd = 8.dp,
                                        bottomStart = 8.dp,
                                    )
                                    .clip(appRoundedShape(8.dp))
                                    .clickable(onClick = onRetryExtract)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }

                    NativeAiSummaryCard(
                        expanded = summaryExpanded,
                        loading = summaryLoading,
                        error = summaryError,
                        markdown = summaryMarkdown,
                        containerColor = summaryBg,
                        borderColor = summaryBorder,
                        onAction = onSummaryAction,
                    )

                    Spacer(Modifier.height(2.dp))
                }
            }

            if (doc.blocks.isEmpty()) {
                item(key = "native-empty", contentType = "empty") {
                    Text(
                        text = "当前内容为空，可在右上角菜单点击「重新抓取原文」或直接打开原文。",
                        style = bodyStyle.copy(color = cs.onSurfaceVariantSummary),
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else {
                itemsIndexed(
                    items = doc.blocks,
                    key = { index, block -> "${entry.id}:blk:$index:${block::class.simpleName}" },
                    contentType = { _, block -> block::class.simpleName ?: "block" },
                ) { index, block ->
                    val blockMatches = matchesByBlock[index].orEmpty()
                    val activeInBlock = activeMatch?.takeIf { it.blockIndex == index }
                    when (block) {
                        is ArticleNativeBlock.Heading -> {
                            val hSize = when (block.level) {
                                1 -> fontSizeSp + 6
                                2 -> fontSizeSp + 4
                                3 -> fontSizeSp + 2
                                else -> fontSizeSp + 1
                            }
                            NativeTextWithTranslation(
                                blockId = block.blockId,
                                runs = block.runs,
                                style = bodyStyle.copy(
                                    fontSize = hSize.sp,
                                    lineHeight = (hSize * 1.38f).sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                translateMode = translateMode,
                                translatedText = block.blockId?.let { translatedBlocks[it] },
                                matches = blockMatches,
                                activeMatch = activeInBlock,
                                imageLoader = imageLoader,
                                onHostFallback = onImageFallback,
                                onOpenExternal = onOpenExternal,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }

                        is ArticleNativeBlock.Paragraph -> {
                            NativeTextWithTranslation(
                                blockId = block.blockId,
                                runs = block.runs,
                                style = bodyStyle,
                                translateMode = translateMode,
                                translatedText = block.blockId?.let { translatedBlocks[it] },
                                matches = blockMatches,
                                activeMatch = activeInBlock,
                                imageLoader = imageLoader,
                                onHostFallback = onImageFallback,
                                onOpenExternal = onOpenExternal,
                            )
                        }

                        is ArticleNativeBlock.Quote -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .squircleBackground(
                                        color = cardBg,
                                        topStart = 12.dp,
                                        topEnd = 12.dp,
                                        bottomEnd = 12.dp,
                                        bottomStart = 12.dp,
                                    )
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(20.dp)
                                        .background(cs.primary.copy(alpha = 0.6f), appRoundedShape(2.dp)),
                                )
                                NativeTextWithTranslation(
                                    blockId = block.blockId,
                                    runs = block.runs,
                                    style = bodyStyle.copy(color = cs.onSurfaceSecondary),
                                    translateMode = translateMode,
                                    translatedText = block.blockId?.let { translatedBlocks[it] },
                                    matches = blockMatches,
                                    activeMatch = activeInBlock,
                                    imageLoader = imageLoader,
                                    onHostFallback = onImageFallback,
                                    onOpenExternal = onOpenExternal,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        is ArticleNativeBlock.ListItem -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = block.marker,
                                    style = bodyStyle.copy(
                                        color = cs.onSurfaceVariantSummary,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                )
                                NativeTextWithTranslation(
                                    blockId = block.blockId,
                                    runs = block.runs,
                                    style = bodyStyle,
                                    translateMode = translateMode,
                                    translatedText = block.blockId?.let { translatedBlocks[it] },
                                    matches = blockMatches,
                                    activeMatch = activeInBlock,
                                    imageLoader = imageLoader,
                                    onHostFallback = onImageFallback,
                                    onOpenExternal = onOpenExternal,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        is ArticleNativeBlock.CodeBlock -> {
                            val codeScroll = rememberScrollState()
                            val highlighted = buildHighlightedPlain(
                                text = block.code,
                                matches = blockMatches,
                                activeMatch = activeInBlock,
                                activeBg = cs.primary.copy(alpha = 0.38f),
                                matchBg = cs.primary.copy(alpha = 0.18f),
                            )
                            SelectionContainer {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .squircleBackground(
                                            color = cardBg,
                                            topStart = 12.dp,
                                            topEnd = 12.dp,
                                            bottomEnd = 12.dp,
                                            bottomStart = 12.dp,
                                        )
                                        .horizontalScroll(codeScroll)
                                        .padding(14.dp),
                                ) {
                                    Text(
                                        text = highlighted,
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = (fontSizeSp - 2).coerceAtLeast(12).sp,
                                            lineHeight = ((fontSizeSp - 2).coerceAtLeast(12) * 1.55f).sp,
                                            color = cs.onSurface,
                                        ),
                                    )
                                }
                            }
                        }

                        is ArticleNativeBlock.ImageBlock -> {
                            val imgIdx = imageIndexMap[index] ?: 0
                            NativeArticleImage(
                                block = block,
                                imageLoader = imageLoader,
                                placeholderColor = cardBg,
                                onHostFallback = onImageFallback,
                                onClick = { onImageClick(doc.imageUrls, imgIdx) },
                            )
                        }

                        ArticleNativeBlock.Divider -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .height(0.75.dp)
                                    .background(cs.outline.copy(alpha = if (isDark) 0.35f else 0.24f)),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeArticleMetaRow(
    entry: EntryDetailDto,
    onFeedClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val feedName = RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl)
    val author = entry.author?.trim()?.takeIf { it.isNotEmpty() }
    val timeText = RssFormatters.relativeTime(entry.publishedAt)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = feedName,
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
            color = cs.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClick = onFeedClick),
        )
        if (author != null) {
            Text(
                text = "/",
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary.copy(alpha = 0.5f),
            )
            Text(
                text = author,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (timeText.isNotEmpty()) {
            Text(
                text = "/",
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary.copy(alpha = 0.5f),
            )
            Text(
                text = timeText,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NativeTextWithTranslation(
    blockId: String?,
    runs: List<ArticleInlineRun>,
    style: TextStyle,
    translateMode: AiTranslateMode,
    translatedText: String?,
    matches: List<NativeFindMatch>,
    activeMatch: NativeFindMatch?,
    imageLoader: ImageLoader,
    onHostFallback: (String) -> Unit,
    onOpenExternal: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val hasTr = !blockId.isNullOrBlank() && !translatedText.isNullOrBlank()
    val showOrig = translateMode != AiTranslateMode.TRANSLATED || !hasTr
    val showTr = translateMode != AiTranslateMode.ORIGINAL && hasTr

    val annotated = remember(runs, cs.primary, cs.surfaceContainerHigh, matches, activeMatch) {
        buildAnnotatedFromRuns(
            runs = runs,
            linkColor = cs.primary,
            codeBg = cs.surfaceContainerHigh,
            matches = matches,
            activeMatch = activeMatch,
            activeBg = cs.primary.copy(alpha = 0.38f),
            matchBg = cs.primary.copy(alpha = 0.18f),
            onOpenExternal = onOpenExternal,
        )
    }

    val inlineContent = remember(runs, style.fontSize, imageLoader, onHostFallback) {
        if (runs.none { it.inlineImage != null }) {
            emptyMap()
        } else {
            val baseSp = if (style.fontSize.isSp) style.fontSize.value else 16f
            val emojiHeightSp = (baseSp * 1.25f).sp
            buildMap<String, InlineTextContent> {
                runs.forEachIndexed { idx, run ->
                    val img = run.inlineImage ?: return@forEachIndexed
                    val ratio = if (img.widthPx != null && img.heightPx != null && img.widthPx > 0 && img.heightPx > 0) {
                        (img.widthPx.toFloat() / img.heightPx.toFloat()).coerceIn(0.5f, 3.0f)
                    } else {
                        1f
                    }
                    put(
                        "img_$idx",
                        InlineTextContent(
                            placeholder = Placeholder(
                                width = (emojiHeightSp.value * ratio).sp,
                                height = emojiHeightSp,
                                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                            ),
                        ) {
                            NativeInlineEmojiImage(
                                image = img,
                                imageLoader = imageLoader,
                                onHostFallback = onHostFallback,
                            )
                        },
                    )
                }
            }
        }
    }

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (showOrig) {
                if (inlineContent.isEmpty()) {
                    Text(text = annotated, style = style)
                } else {
                    BasicText(text = annotated, style = style, inlineContent = inlineContent)
                }
            }
            if (showTr && translatedText != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (showOrig) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .width(2.5.dp)
                                .height(16.dp)
                                .background(cs.primary.copy(alpha = 0.55f), appRoundedShape(2.dp)),
                        )
                    }
                    Text(
                        text = translatedText,
                        style = style.copy(
                            color = if (showOrig) cs.onSurfaceSecondary else cs.onSurface,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun NativeInlineEmojiImage(
    image: ArticleInlineImage,
    imageLoader: ImageLoader,
    onHostFallback: (String) -> Unit,
) {
    val context = LocalContext.current
    var useProxy by remember(image.src) { mutableStateOf(false) }
    val activeUrl = if (useProxy && image.proxySrc != null) image.proxySrc else image.src
    val request = remember(activeUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .crossfade(false)
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = imageLoader,
        contentDescription = image.alt.ifBlank { null },
        contentScale = ContentScale.Fit,
        onError = {
            if (!useProxy && image.proxySrc != null && image.proxySrc != image.src) {
                useProxy = true
                image.imgHost?.let(onHostFallback)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private fun buildAnnotatedFromRuns(
    runs: List<ArticleInlineRun>,
    linkColor: Color,
    codeBg: Color,
    matches: List<NativeFindMatch>,
    activeMatch: NativeFindMatch?,
    activeBg: Color,
    matchBg: Color,
    onOpenExternal: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    runs.forEachIndexed { idx, run ->
        val span = SpanStyle(
            fontWeight = if (run.bold) FontWeight.Bold else null,
            fontStyle = if (run.italic) FontStyle.Italic else null,
            fontFamily = if (run.code) FontFamily.Monospace else null,
            background = if (run.code) codeBg else Color.Unspecified,
            textDecoration = when {
                run.strike && run.linkUrl != null -> TextDecoration.combine(
                    listOf(TextDecoration.LineThrough, TextDecoration.Underline),
                )
                run.strike -> TextDecoration.LineThrough
                run.linkUrl != null -> TextDecoration.Underline
                else -> null
            },
            color = if (run.linkUrl != null) linkColor else Color.Unspecified,
        )
        val url = run.linkUrl
        if (run.inlineImage != null) {
            if (url != null) {
                withLink(
                    LinkAnnotation.Clickable(
                        tag = "url",
                        styles = TextLinkStyles(style = span),
                        linkInteractionListener = { onOpenExternal(url) },
                    ),
                ) {
                    appendInlineContent(id = "img_$idx", alternateText = run.text)
                }
            } else {
                appendInlineContent(id = "img_$idx", alternateText = run.text)
            }
        } else if (url != null) {
            withLink(
                LinkAnnotation.Clickable(
                    tag = "url",
                    styles = TextLinkStyles(style = span),
                    linkInteractionListener = { onOpenExternal(url) },
                ),
            ) {
                append(run.text)
            }
        } else {
            withStyle(span) {
                append(run.text)
            }
        }
    }
    for (m in matches) {
        if (m.start >= 0 && m.end <= length && m.start < m.end) {
            val isAct = activeMatch != null && activeMatch.start == m.start && activeMatch.end == m.end
            addStyle(SpanStyle(background = if (isAct) activeBg else matchBg), m.start, m.end)
        }
    }
}

private fun buildHighlightedPlain(
    text: String,
    matches: List<NativeFindMatch>,
    activeMatch: NativeFindMatch?,
    activeBg: Color,
    matchBg: Color,
): AnnotatedString = buildAnnotatedString {
    append(text)
    for (m in matches) {
        if (m.start >= 0 && m.end <= text.length && m.start < m.end) {
            val isAct = activeMatch != null && activeMatch.start == m.start && activeMatch.end == m.end
            addStyle(SpanStyle(background = if (isAct) activeBg else matchBg), m.start, m.end)
        }
    }
}

@Composable
private fun NativeArticleImage(
    block: ArticleNativeBlock.ImageBlock,
    imageLoader: ImageLoader,
    placeholderColor: Color,
    onHostFallback: (String) -> Unit,
    onClick: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    var useProxy by remember(block.src) { mutableStateOf(false) }
    val activeUrl = if (useProxy && block.proxySrc != null) block.proxySrc else block.src
    var decodedSize by remember(activeUrl) { mutableStateOf<Pair<Int, Int>?>(null) }
    val request = remember(activeUrl) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .crossfade(false)
            .build()
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val resolved = resolveNativeImageSizeDp(
                declaredWidthPx = block.widthPx,
                declaredHeightPx = block.heightPx,
                decodedWidthPx = decodedSize?.first,
                decodedHeightPx = decodedSize?.second,
                maxContainerWidthDp = maxWidth.value,
            )
            val boxSizeModifier = when {
                resolved.fillWidth -> Modifier.fillMaxWidth()
                resolved.widthDp != null -> Modifier.width(resolved.widthDp.dp)
                resolved.maxHeightDp != null -> Modifier.heightIn(max = resolved.maxHeightDp.dp)
                else -> Modifier.fillMaxWidth()
            }
            val imageSizeModifier = if (resolved.aspectRatio != null) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(resolved.aspectRatio)
            } else {
                Modifier.fillMaxWidth()
            }
            val contentScale = when {
                resolved.fillWidth -> ContentScale.FillWidth
                resolved.widthDp != null -> ContentScale.Fit
                else -> ContentScale.Inside
            }
            Box(
                modifier = boxSizeModifier
                    .squircleBackground(
                        color = placeholderColor,
                        topStart = 12.dp,
                        topEnd = 12.dp,
                        bottomEnd = 12.dp,
                        bottomStart = 12.dp,
                    )
                    .clip(appRoundedShape(12.dp))
                    .clickable(onClick = onClick),
            ) {
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = block.alt.ifBlank { null },
                    contentScale = contentScale,
                    onSuccess = { state ->
                        val drawable = state.result.drawable
                        val w = (drawable as? BitmapDrawable)?.bitmap?.width ?: drawable.intrinsicWidth
                        val h = (drawable as? BitmapDrawable)?.bitmap?.height ?: drawable.intrinsicHeight
                        if (w > 0 && h > 0) {
                            decodedSize = w to h
                        }
                    },
                    onError = {
                        if (!useProxy && block.proxySrc != null && block.proxySrc != block.src) {
                            useProxy = true
                            block.imgHost?.let(onHostFallback)
                        }
                    },
                    modifier = imageSizeModifier,
                )
            }
        }
        if (!block.caption.isNullOrBlank()) {
            Text(
                text = block.caption,
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun NativeAiSummaryCard(
    expanded: Boolean,
    loading: Boolean,
    error: String?,
    markdown: String,
    containerColor: Color,
    borderColor: Color,
    onAction: (String) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val hasText = markdown.isNotBlank()
    val cardShape = appRoundedShape(CardDefaults.CornerRadius)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(containerColor, cardShape)
            .border(width = 0.75.dp, color = borderColor, shape = cardShape),
    ) {
        if (!expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAction("expand") }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon("sparkles", size = 16.dp, tint = cs.primary)
                    Text(
                        text = "AI 摘要",
                        style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            loading -> "生成中…"
                            hasText -> "点击展开"
                            !error.isNullOrBlank() -> "点击重试"
                            else -> "点击生成"
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary,
                    )
                    AppIcon("chevron-down", size = 15.dp, tint = cs.onSurfaceVariantSummary)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon("sparkles", size = 16.dp, tint = cs.primary)
                        Text(
                            text = "AI 摘要",
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                        )
                        if (loading) {
                            Text(
                                text = "生成中…",
                                style = MiuixTheme.textStyles.footnote1,
                                color = cs.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (loading) {
                            Text(
                                text = "停止",
                                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
                                color = cs.error,
                                modifier = Modifier.clickable { onAction("stop") },
                            )
                        } else if (hasText) {
                            Text(
                                text = "复制",
                                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
                                color = cs.onSurfaceVariantSummary,
                                modifier = Modifier.clickable { onAction("copy") },
                            )
                            AppIcon(
                                "refresh-cw",
                                size = 15.dp,
                                tint = cs.onSurfaceVariantSummary,
                                modifier = Modifier.clickable { onAction("retry") },
                            )
                        }
                        AppIcon(
                            "chevron-up",
                            size = 15.dp,
                            tint = cs.onSurfaceVariantSummary,
                            modifier = Modifier.clickable { onAction("collapse") },
                        )
                    }
                }
                if (!error.isNullOrBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = error,
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.error,
                            modifier = Modifier.weight(1f),
                        )
                        if (error.contains("尚未配置")) {
                            Text(
                                text = "去配置",
                                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.primary,
                                modifier = Modifier.clickable { onAction("settings") },
                            )
                        }
                        Text(
                            text = "重试",
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            modifier = Modifier.clickable { onAction("retry") },
                        )
                    }
                }
                if (hasText) {
                    SelectionContainer {
                        Text(
                            text = markdown.trim(),
                            style = MiuixTheme.textStyles.body2.copy(lineHeight = 22.sp),
                            color = cs.onSurfaceSecondary,
                        )
                    }
                } else if (loading && error.isNullOrBlank()) {
                    Text(
                        text = "正在生成摘要…",
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}
