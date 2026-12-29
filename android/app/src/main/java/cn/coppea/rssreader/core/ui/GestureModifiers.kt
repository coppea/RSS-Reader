package cn.coppea.rssreader.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.theme.MochiTheme
import kotlin.math.abs
import kotlin.math.hypot

fun Modifier.onLongPressOverlay(
    key: Any,
    onLongPress: () -> Unit,
): Modifier = pointerInput(key) {
    val timeoutMs = viewConfiguration.longPressTimeoutMillis
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val startPos = down.position
        val pointerId = down.id

        val releasedOrMoved = withTimeoutOrNull(timeoutMs) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val activeChanges = event.changes.filter { it.pressed }
                if (activeChanges.size > 1) return@withTimeoutOrNull true
                val tracked = event.changes.firstOrNull { it.id == pointerId } ?: return@withTimeoutOrNull true
                if (tracked.changedToUpIgnoreConsumed()) return@withTimeoutOrNull true
                val dx = tracked.position.x - startPos.x
                val dy = tracked.position.y - startPos.y
                if (hypot(dx, dy) > touchSlop) return@withTimeoutOrNull true
            }
        }
        if (releasedOrMoved == null) {
            onLongPress()
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) break
            }
        }
    }
}

@Composable
fun QuickRightSwipeContainer(
    enabled: Boolean,
    label: String,
    iconName: String,
    tint: Color,
    onTriggered: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier) { content() }
        return
    }

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val maxOffsetPx = remember(density) { with(density) { 84.dp.toPx() } }
    val triggerPx = remember(density) { with(density) { 68.dp.toPx() } }
    val offset = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        if (offset.value > 4f) {
            val progress = (offset.value / triggerPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(tint.copy(alpha = 0.14f + 0.78f * progress)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.padding(start = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MochiLucideIcon(
                        name = iconName,
                        size = 18.dp,
                        tint = if (progress >= 0.85f) Color.White else tint,
                    )
                    Text(
                        text = label,
                        style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                        color = if (progress >= 0.85f) Color.White else tint,
                        maxLines = 1,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offset.value }
                .pointerInput(enabled, triggerPx, maxOffsetPx) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pointerId = down.id
                        var totalDx = 0f
                        var totalDy = 0f
                        var draggingRight = false
                        var didFireHaptic = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                break
                            }
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (!draggingRight) {
                                if (totalDx < -touchSlop || abs(totalDy) > touchSlop * 1.4f && abs(totalDy) > abs(totalDx)) {
                                    // Left swipe or vertical scroll: let MochiSwipeRow / LazyColumn handle it.
                                    break
                                }
                                if (totalDx > touchSlop && totalDx > abs(totalDy) * 1.5f) {
                                    draggingRight = true
                                }
                            }

                            if (draggingRight) {
                                change.consume()
                                val target = totalDx.coerceIn(0f, maxOffsetPx)
                                scope.launch { offset.snapTo(target) }
                                val nowArmed = target >= triggerPx
                                if (nowArmed && !didFireHaptic) {
                                    didFireHaptic = true
                                    armed = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else if (!nowArmed && didFireHaptic) {
                                    didFireHaptic = false
                                    armed = false
                                }
                            }
                        }

                        if (draggingRight) {
                            val shouldTrigger = offset.value >= triggerPx
                            armed = false
                            scope.launch {
                                offset.animateTo(
                                    0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            if (shouldTrigger) {
                                onTriggered()
                            }
                        } else if (offset.value != 0f) {
                            armed = false
                            scope.launch { offset.animateTo(0f) }
                        }
                    }
                },
        ) {
            content()
        }
    }
}

class ScrollReadTracker(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 600L,
    private val onMarkReadBatch: (List<Long>) -> Unit,
) {
    private val seenVisibleIds = HashSet<Long>()
    private val queuedIds = LinkedHashSet<Long>()
    private val dispatchedIds = HashSet<Long>()
    private var flushJob: Job? = null

    fun onRowPositioned(
        entryId: Long,
        unread: Boolean,
        topY: Float,
        bottomY: Float,
        topThresholdPx: Float,
    ) {
        if (!unread) {
            seenVisibleIds.remove(entryId)
            return
        }
        if (entryId in dispatchedIds) return

        if (topY >= topThresholdPx && bottomY > topThresholdPx) {
            seenVisibleIds.add(entryId)
        } else if (entryId in seenVisibleIds && bottomY < topThresholdPx) {
            seenVisibleIds.remove(entryId)
            if (queuedIds.add(entryId)) {
                scheduleFlush()
            }
        }
    }

    private fun scheduleFlush() {
        flushJob?.cancel()
        flushJob = scope.launch {
            delay(debounceMs)
            val batch = queuedIds.toList()
            queuedIds.clear()
            if (batch.isNotEmpty()) {
                dispatchedIds.addAll(batch)
                onMarkReadBatch(batch)
            }
        }
    }

    fun reset() {
        flushJob?.cancel()
        flushJob = null
        seenVisibleIds.clear()
        queuedIds.clear()
        dispatchedIds.clear()
    }
}

@Composable
fun rememberScrollReadTracker(
    resetKey: Any?,
    onMarkReadBatch: (List<Long>) -> Unit,
): ScrollReadTracker {
    val scope = rememberCoroutineScope()
    val currentCallback = remember { mutableStateOf(onMarkReadBatch) }
    currentCallback.value = onMarkReadBatch
    val tracker = remember(scope) {
        ScrollReadTracker(scope = scope) { ids -> currentCallback.value(ids) }
    }
    LaunchedEffect(resetKey) {
        tracker.reset()
    }
    return tracker
}
