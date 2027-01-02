package cn.coppea.rssreader.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlin.math.abs
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Stable
class AppLightboxState internal constructor() {
    var activeKey: Any? by mutableStateOf(null)
        private set

    fun open(key: Any) {
        activeKey = key
    }

    fun dismiss() {
        activeKey = null
    }
}

@Composable
fun rememberAppLightboxState(): AppLightboxState = remember { AppLightboxState() }

/**
 * Fullscreen gesture image viewer built with Compose foundation primitives & miuix controls:
 * - HorizontalPager swipe navigation with adjacent Coil prefetch
 * - Double-tap zoom (1x <-> 2.5x) & pinch-to-zoom (1x..4x) with bounded pan
 * - Single-finger vertical drag-to-dismiss with dynamic backdrop dimming
 * - Single-tap to toggle minimal top overlay bar (counter + close)
 */
@Composable
fun AppImageLightbox(
    state: AppLightboxState,
    urls: List<String>,
    initialIndex: Int,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    if (state.activeKey == null || urls.isEmpty()) return

    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, urls.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { urls.size })
    val zoomedPages = remember(urls) { mutableStateMapOf<Int, Boolean>() }
    val dismissOffsetY = remember { Animatable(0f) }
    var controlsVisible by remember { mutableStateOf(true) }

    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val currentPageZoomed = zoomedPages[pagerState.currentPage] == true

    // Prefetch adjacent images for instant swipe transitions
    LaunchedEffect(pagerState.currentPage, urls) {
        val neighbors = listOf(pagerState.currentPage - 1, pagerState.currentPage + 1)
        for (idx in neighbors) {
            val url = urls.getOrNull(idx) ?: continue
            if (url.isNotBlank()) {
                imageLoader.enqueue(ImageRequest.Builder(context).data(url).build())
            }
        }
    }

    BackHandler(enabled = true) { state.dismiss() }

    val backdropAlpha = (1f - (abs(dismissOffsetY.value) / (dismissThresholdPx * 3f))).coerceIn(0.35f, 1f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = backdropAlpha)),
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !currentPageZoomed,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val url = urls.getOrNull(page).orEmpty()
            ZoomableLightboxPage(
                url = url,
                imageLoader = imageLoader,
                isCurrentPage = pagerState.currentPage == page,
                dismissOffsetY = dismissOffsetY.value,
                onZoomChanged = { zoomed -> zoomedPages[page] = zoomed },
                onTap = { controlsVisible = !controlsVisible },
                onVerticalDragDelta = { dy ->
                    scope.launch { dismissOffsetY.snapTo(dismissOffsetY.value + dy) }
                },
                onVerticalDragEnd = {
                    if (abs(dismissOffsetY.value) >= dismissThresholdPx) {
                        state.dismiss()
                    } else {
                        scope.launch { dismissOffsetY.animateTo(0f, animationSpec = AppMotion.Settle) }
                    }
                },
                onVerticalDragCancel = {
                    scope.launch { dismissOffsetY.animateTo(0f, animationSpec = AppMotion.Settle) }
                },
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(animationSpec = tween(160)),
            exit = fadeOut(animationSpec = tween(140)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (urls.size > 1) {
                    Box(
                        modifier = Modifier
                            .clip(AppCapsuleShape)
                            .background(Color.Black.copy(alpha = 0.48f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${urls.size}",
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                } else {
                    Box(modifier = Modifier)
                }

                IconButton(
                    onClick = { state.dismiss() },
                    modifier = Modifier.semantics { contentDescription = "关闭图片查看器" },
                    backgroundColor = Color.Black.copy(alpha = 0.48f),
                ) {
                    AppIcon("x", size = 20.dp, tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ZoomableLightboxPage(
    url: String,
    imageLoader: ImageLoader,
    isCurrentPage: Boolean,
    dismissOffsetY: Float,
    onZoomChanged: (Boolean) -> Unit,
    onTap: () -> Unit,
    onVerticalDragDelta: (Float) -> Unit,
    onVerticalDragEnd: () -> Unit,
    onVerticalDragCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val viewConfig = LocalViewConfiguration.current
    val scale = remember { Animatable(1f) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    fun clampOffsetX(targetX: Float, s: Float): Float {
        val maxX = ((s - 1f) * containerSize.width / 2f).coerceAtLeast(0f)
        return targetX.coerceIn(-maxX, maxX)
    }

    fun clampOffsetY(targetY: Float, s: Float): Float {
        val maxY = ((s - 1f) * containerSize.height / 2f).coerceAtLeast(0f)
        return targetY.coerceIn(-maxY, maxY)
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale.value != 1f) {
            scale.snapTo(1f)
            offsetX.snapTo(0f)
            offsetY.snapTo(0f)
            onZoomChanged(false)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            if (scale.value > 1.05f) {
                                launch { scale.animateTo(1f, AppMotion.Control) }
                                launch { offsetX.animateTo(0f, AppMotion.Control) }
                                launch { offsetY.animateTo(0f, AppMotion.Control) }
                                onZoomChanged(false)
                            } else {
                                val targetScale = 2.5f
                                val centerX = containerSize.width / 2f
                                val centerY = containerSize.height / 2f
                                val nextX = clampOffsetX((centerX - tapOffset.x) * (targetScale - 1f), targetScale)
                                val nextY = clampOffsetY((centerY - tapOffset.y) * (targetScale - 1f), targetScale)
                                onZoomChanged(true)
                                launch { scale.animateTo(targetScale, AppMotion.Control) }
                                launch { offsetX.animateTo(nextX, AppMotion.Control) }
                                launch { offsetY.animateTo(nextY, AppMotion.Control) }
                            }
                        }
                    },
                )
            }
            .pointerInput(viewConfig.touchSlop) {
                val slop = viewConfig.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var dismissing = false
                    var pinchingOrPanning = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            pinchingOrPanning = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val nextScale = (scale.value * zoomChange).coerceIn(1f, 4f)
                            val nextX = clampOffsetX(offsetX.value + panChange.x, nextScale)
                            val nextY = clampOffsetY(offsetY.value + panChange.y, nextScale)
                            scope.launch {
                                scale.snapTo(nextScale)
                                offsetX.snapTo(nextX)
                                offsetY.snapTo(nextY)
                            }
                            onZoomChanged(nextScale > 1.02f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (scale.value > 1.02f) {
                            pinchingOrPanning = true
                            val panChange = event.calculatePan()
                            if (panChange.x != 0f || panChange.y != 0f) {
                                val nextX = clampOffsetX(offsetX.value + panChange.x, scale.value)
                                val nextY = clampOffsetY(offsetY.value + panChange.y, scale.value)
                                scope.launch {
                                    offsetX.snapTo(nextX)
                                    offsetY.snapTo(nextY)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (!pinchingOrPanning) {
                            val panChange = event.calculatePan()
                            totalDx += panChange.x
                            totalDy += panChange.y
                            if (!dismissing && abs(totalDy) > slop && abs(totalDy) > abs(totalDx) * 1.2f) {
                                dismissing = true
                            }
                            if (dismissing && panChange.y != 0f) {
                                onVerticalDragDelta(panChange.y)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    }

                    if (dismissing) {
                        onVerticalDragEnd()
                    } else if (scale.value <= 1.02f) {
                        scope.launch {
                            scale.snapTo(1f)
                            offsetX.snapTo(0f)
                            offsetY.snapTo(0f)
                        }
                        onZoomChanged(false)
                        if (dismissOffsetY != 0f) onVerticalDragCancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = url,
            imageLoader = imageLoader,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = scale.value
                    scaleX = s
                    scaleY = s
                    translationX = offsetX.value
                    translationY = offsetY.value + if (s <= 1.02f) dismissOffsetY else 0f
                },
        )
    }
}
