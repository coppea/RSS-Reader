package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.hypot

fun Modifier.onLongPressOverlay(
    key: Any,
    onLongPress: () -> Unit,
    onTouchDown: (() -> Unit)? = null,
): Modifier = pointerInput(key) {
    val timeoutMs = viewConfiguration.longPressTimeoutMillis
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onTouchDown?.invoke()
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
