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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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

data class QuickSwipeSpec(
    val enabled: Boolean,
    val label: String,
    val iconName: String,
    val tint: Color,
    val onTriggered: () -> Unit,
)

@Composable
fun QuickSwipeContainer(
    rightAction: QuickSwipeSpec?,
    leftAction: QuickSwipeSpec?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val rightEnabled = rightAction?.enabled == true
    val leftEnabled = leftAction?.enabled == true
    if (!rightEnabled && !leftEnabled) {
        Box(modifier = modifier) { content() }
        return
    }

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val maxOffsetPx = remember(density) { with(density) { 104.dp.toPx() } }
    val triggerPx = remember(density) { with(density) { 68.dp.toPx() } }
    val offset = remember { Animatable(0f) }
    val latestRight by rememberUpdatedState(rightAction)
    val latestLeft by rememberUpdatedState(leftAction)

    Box(modifier = modifier.fillMaxWidth().clipToBounds()) {
        if (offset.value > 2f && rightAction != null && rightAction.enabled) {
            val progress = (offset.value / triggerPx).coerceIn(0f, 1f)
            val contentTint = if (progress >= 0.85f) Color.White else rightAction.tint
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(with(density) { offset.value.toDp() })
                        .clipToBounds()
                        .background(rightAction.tint.copy(alpha = 0.16f + 0.80f * progress)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier
                            .wrapContentWidth(align = Alignment.Start, unbounded = true)
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MochiLucideIcon(
                            name = rightAction.iconName,
                            size = 18.dp,
                            tint = contentTint,
                        )
                        Text(
                            text = rightAction.label,
                            style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                            color = contentTint,
                            maxLines = 1,
                        )
                    }
                }
            }
        } else if (offset.value < -2f && leftAction != null && leftAction.enabled) {
            val progress = (-offset.value / triggerPx).coerceIn(0f, 1f)
            val contentTint = if (progress >= 0.85f) Color.White else leftAction.tint
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(with(density) { (-offset.value).toDp() })
                        .clipToBounds()
                        .background(leftAction.tint.copy(alpha = 0.16f + 0.80f * progress)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(
                        modifier = Modifier
                            .wrapContentWidth(align = Alignment.End, unbounded = true)
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = leftAction.label,
                            style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                            color = contentTint,
                            maxLines = 1,
                        )
                        MochiLucideIcon(
                            name = leftAction.iconName,
                            size = 18.dp,
                            tint = contentTint,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offset.value }
                .pointerInput(rightEnabled, leftEnabled, triggerPx, maxOffsetPx) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val pointerId = down.id
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragDir = 0
                        var didFireHaptic = false
                        var liftedNormally = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                liftedNormally = !change.isConsumed
                                if (dragDir != 0) change.consume()
                                break
                            }
                            if (dragDir == 0 && change.isConsumed) {
                                break
                            }
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (dragDir == 0) {
                                if (abs(totalDy) > touchSlop * 1.4f && abs(totalDy) > abs(totalDx)) {
                                    // Vertical scroll: let LazyColumn handle it.
                                    break
                                }
                                if (totalDx > touchSlop && totalDx > abs(totalDy) * 1.5f) {
                                    if (rightEnabled) dragDir = 1 else break
                                } else if (totalDx < -touchSlop && abs(totalDx) > abs(totalDy) * 1.5f) {
                                    if (leftEnabled) dragDir = -1 else break
                                }
                            }

                            if (dragDir == 1) {
                                change.consume()
                                val target = totalDx.coerceIn(0f, maxOffsetPx)
                                scope.launch { offset.snapTo(target) }
                                val nowArmed = target >= triggerPx
                                if (nowArmed && !didFireHaptic) {
                                    didFireHaptic = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else if (!nowArmed && didFireHaptic) {
                                    didFireHaptic = false
                                }
                            } else if (dragDir == -1) {
                                change.consume()
                                val target = totalDx.coerceIn(-maxOffsetPx, 0f)
                                scope.launch { offset.snapTo(target) }
                                val nowArmed = target <= -triggerPx
                                if (nowArmed && !didFireHaptic) {
                                    didFireHaptic = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else if (!nowArmed && didFireHaptic) {
                                    didFireHaptic = false
                                }
                            }
                        }

                        if (dragDir != 0) {
                            val currentOffset = offset.value
                            val shouldTriggerRight = liftedNormally && dragDir == 1 && currentOffset >= triggerPx
                            val shouldTriggerLeft = liftedNormally && dragDir == -1 && currentOffset <= -triggerPx
                            scope.launch {
                                offset.animateTo(
                                    0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            if (shouldTriggerRight) {
                                latestRight?.onTriggered?.invoke()
                            } else if (shouldTriggerLeft) {
                                latestLeft?.onTriggered?.invoke()
                            }
                        } else if (offset.value != 0f) {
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
