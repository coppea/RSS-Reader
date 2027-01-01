package cn.coppea.rssreader

import cn.coppea.rssreader.core.ui.SwipeGroup
import cn.coppea.rssreader.core.ui.SwipeMetrics
import cn.coppea.rssreader.core.ui.SwipeRelease
import cn.coppea.rssreader.core.ui.clampSwipeOffset
import cn.coppea.rssreader.core.ui.disarmThreshold
import cn.coppea.rssreader.core.ui.effectiveOpenPx
import cn.coppea.rssreader.core.ui.resolveSwipeRelease
import cn.coppea.rssreader.core.ui.swipeActionRect
import cn.coppea.rssreader.core.ui.swipeArmThreshold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自研滑动操作行（AppSwipeRow）的纯逻辑单测：阈值 / 滞回 / 夹取 / 胶囊几何 / 松手判定 / 单开协调。
 * 数值按 density = 1 直接以 dp 当 px 传入。
 */
class TimelineSwipeLogicTest {
    private val metrics = SwipeMetrics(
        edgeInset = 8f,
        gap = 8f,
        edgeBackZone = 24f,
        armMargin = 32f,
        overDragBand = 32f,
        noActionBand = 24f,
        crossBand = 16f,
        endGuard = 48f,
        flingVelocity = 250f,
        disarmMargin = 12f,
    )

    @Test
    fun swipeArmThresholdTakesMaxOfRowFractionAndSlotPlusMargin() {
        // 394dp 行宽：394×0.25 = 98.5 < 68+32 = 100 → 走槽宽+余量
        assertEquals(100f, swipeArmThreshold(rowWidth = 394f, openPx = 68f, fullSwipeFraction = 0.25f, armMarginPx = 32f), 0.001f)
        // 800dp 行宽：800×0.25 = 200 > 100 → 走比例
        assertEquals(200f, swipeArmThreshold(rowWidth = 800f, openPx = 68f, fullSwipeFraction = 0.25f, armMarginPx = 32f), 0.001f)
        // 窄行（60dp 槽）：60+32 = 92 > 300×0.25 = 75 → 走槽宽+余量
        assertEquals(92f, swipeArmThreshold(rowWidth = 300f, openPx = 60f, fullSwipeFraction = 0.25f, armMarginPx = 32f), 0.001f)
    }

    @Test
    fun disarmHysteresisRequiresFallingBackByTwelve() {
        val arm = 100f
        val disarm = disarmThreshold(arm, disarmMarginPx = 12f)
        assertEquals(88f, disarm, 0.001f)
        // 武装后回退 11dp 仍在武装区（100 - 11 = 89 > 88）
        assertTrue(89f > disarm)
        // 回退 13dp 才解除（100 - 13 = 87 < 88）
        assertTrue(87f < disarm)
        // 阈值小于滞回量时下限为 0
        assertEquals(0f, disarmThreshold(armThreshold = 8f, disarmMarginPx = 12f), 0.001f)
    }

    @Test
    fun effectiveOpenPxIsCappedByRowWidthMinusGuard() {
        assertEquals(228f, effectiveOpenPx(slotTotalPx = 228f, rowWidth = 400f, endGuardPx = 48f), 0.001f)
        assertEquals(152f, effectiveOpenPx(slotTotalPx = 228f, rowWidth = 200f, endGuardPx = 48f), 0.001f)
        assertEquals(0f, effectiveOpenPx(slotTotalPx = 228f, rowWidth = 40f, endGuardPx = 48f), 0.001f)
    }

    @Test
    fun clampStopsAtZeroWhenCrossingFromOpenedSideWithOppositeActions() {
        val fromLeading = clampSwipeOffset(
            raw = -10f, rowWidth = 400f, openPx = 68f, leadPx = 68f,
            startSide = 1, gestureSide = 1, fullSwipe = true, fullSwipeFraction = 0.25f, metrics = metrics,
        )
        assertEquals(0f, fromLeading, 0.001f)
        val fromTrailing = clampSwipeOffset(
            raw = 10f, rowWidth = 400f, openPx = 68f, leadPx = 68f,
            startSide = -1, gestureSide = -1, fullSwipe = true, fullSwipeFraction = 0.25f, metrics = metrics,
        )
        assertEquals(0f, fromTrailing, 0.001f)
    }

    @Test
    fun clampRubberBandsWhenSideHasNoActionsAndStaysMonotonic() {
        fun drag(raw: Float) = clampSwipeOffset(
            raw = raw, rowWidth = 400f, openPx = 68f, leadPx = 0f,
            startSide = 0, gestureSide = 1, fullSwipe = true, fullSwipeFraction = 0.25f, metrics = metrics,
        )
        val r1 = drag(50f)
        val r2 = drag(200f)
        val r3 = drag(5000f)
        assertTrue(r1 > 0f)
        assertTrue(r1 < r2)
        assertTrue(r2 < r3)
        // 单调趋近橡皮筋上限 24px
        assertTrue(r3 < metrics.noActionBand)
    }

    @Test
    fun clampAddsOverDragRubberBandWhenFullSwipeDisabled() {
        fun drag(raw: Float) = clampSwipeOffset(
            raw = raw, rowWidth = 400f, openPx = 68f, leadPx = 68f,
            startSide = 0, gestureSide = -1, fullSwipe = false, fullSwipeFraction = 0.25f, metrics = metrics,
        )
        val r1 = drag(-80f)
        val r2 = drag(-200f)
        assertTrue(r1 < -68f)
        assertTrue(r2 < r1)
        assertTrue(r2 > -68f - metrics.overDragBand)
    }

    @Test
    fun swipeActionRectStartsZeroAndGrowsFromDotToPill() {
        val zero = swipeActionRect(400f, 80f, 0f, 1, 0, 0f, 8f, 8f, true, 100f)
        assertEquals(0f, zero.width, 0.001f)
        assertEquals(0f, zero.height, 0.001f)

        // 刚露出一点：正圆点、贴右 8dp、垂直居中
        val dot = swipeActionRect(400f, 80f, 20f, 1, 0, 0f, 8f, 8f, true, 100f)
        assertEquals(dot.width, dot.height, 0.001f)
        assertEquals(392f, dot.right, 0.001f)
        assertEquals(40f - dot.height / 2f, dot.top, 0.001f)

        // 露出满一槽：满高胶囊、上下 8dp、左缘 rowWidth - slot + inset
        val full = swipeActionRect(400f, 80f, 100f, 1, 0, 0f, 8f, 8f, true, 100f)
        assertEquals(84f, full.width, 0.001f)
        assertEquals(64f, full.height, 0.001f)
        assertEquals(8f, full.top, 0.001f)
        assertEquals(72f, full.bottom, 0.001f)
        assertEquals(400f - 100f + 8f, full.left, 0.001f)
    }

    @Test
    fun swipeActionRectMirrorsForLeadingSide() {
        val trailing = swipeActionRect(400f, 80f, 100f, 1, 0, 0f, 8f, 8f, true, 100f)
        val leading = swipeActionRect(400f, 80f, 100f, 1, 0, 0f, 8f, 8f, false, 100f)
        assertEquals(8f, leading.left, 0.001f)
        assertEquals(400f - trailing.right, leading.left, 0.001f)
        assertEquals(trailing.width, leading.width, 0.001f)
        assertEquals(trailing.height, leading.height, 0.001f)
    }

    @Test
    fun swipeActionRectSplitsWidthBetweenMultipleActions() {
        // 订阅页 3 个动作：露出 300（3×100）时等分，外侧与按钮之间都留 8px；index 0 最靠右
        val rects = (0 until 3).map { swipeActionRect(400f, 80f, 300f, 3, it, 0f, 8f, 8f, true, 100f) }
        rects.forEach { assertEquals(rects[0].width, it.width, 0.001f) }
        assertEquals(268f / 3f, rects[0].width, 0.001f)
        assertTrue(rects[0].left > rects[1].left && rects[1].left > rects[2].left)
        assertEquals(8f, rects[0].left - rects[1].right, 0.001f)
        assertEquals(8f, rects[1].left - rects[2].right, 0.001f)
        assertEquals(392f, rects[0].right, 0.001f)
        assertEquals(400f - 300f + 8f, rects[2].left, 0.001f)
    }

    @Test
    fun swipeActionRectExpandsFirstActionWhenArmed() {
        val first = swipeActionRect(400f, 80f, 300f, 3, 0, 1f, 8f, 8f, true, 100f)
        val second = swipeActionRect(400f, 80f, 300f, 3, 1, 1f, 8f, 8f, true, 100f)
        assertEquals(284f, first.width, 0.001f) // 露出宽度减去两侧 8px 内缩
        assertEquals(0f, second.width, 0.001f)
        assertEquals(0f, second.height, 0.001f)
        // 越界的 index 不崩，返回零矩形
        val outOfRange = swipeActionRect(400f, 80f, 300f, 3, 5, 0f, 8f, 8f, true, 100f)
        assertEquals(0f, outOfRange.width, 0.001f)
    }

    @Test
    fun resolveSwipeReleaseCoversTriggerOpenClose() {
        val open = 100f
        val fling = 250f
        // 已武装 + 停在右侧动作方向 → 触发
        assertEquals(SwipeRelease.Trigger, resolveSwipeRelease(-60f, 0f, armed = true, open, open, gestureSide = -1, flingPx = fling))
        // 反甩（朝收回方向 >= fling）→ 收回，即使已武装也不触发
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(-60f, 300f, armed = true, open, open, gestureSide = -1, flingPx = fling))
        // 朝外短甩（>= fling）→ 打开
        assertEquals(SwipeRelease.Open, resolveSwipeRelease(-20f, -300f, armed = false, open, open, gestureSide = -1, flingPx = fling))
        // 慢速且投影不足半开 → 收回
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(-30f, 0f, armed = false, open, open, gestureSide = -1, flingPx = fling))
        // 慢速且超过半开 → 打开
        assertEquals(SwipeRelease.Open, resolveSwipeRelease(-60f, 0f, armed = false, open, open, gestureSide = -1, flingPx = fling))
        // leading 侧镜像
        assertEquals(SwipeRelease.Open, resolveSwipeRelease(60f, 0f, armed = false, open, open, gestureSide = 1, flingPx = fling))
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(30f, 0f, armed = false, open, open, gestureSide = 1, flingPx = fling))
        // 已跨回 0 → 一律收回
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(5f, -400f, armed = false, open, open, gestureSide = -1, flingPx = fling))
        // 该侧没有动作（openPx = 0）→ 收回，不触发
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(-60f, 0f, armed = true, trailingOpenPx = 0f, leadingOpenPx = open, gestureSide = -1, flingPx = fling))
        // 刚好停在 0 → 收回
        assertEquals(SwipeRelease.Close, resolveSwipeRelease(0f, 0f, armed = false, open, open, gestureSide = -1, flingPx = fling))
    }

    @Test
    fun swipeGroupClosesPreviousRowAndForgetsClosedRow() {
        val group = SwipeGroup()
        var aClosed = 0
        var bClosed = 0
        val closeA: () -> Unit = { aClosed++ }
        val closeB: () -> Unit = { bClosed++ }
        group.opened(closeA)
        group.opened(closeB) // 开 B 时回调 A 的 close
        assertEquals(1, aClosed)
        assertEquals(0, bClosed)
        group.closed(closeB)
        group.opened {} // closed(B) 后开 C 不再回调 B
        assertEquals(0, bClosed)
        // 重复登记同一行不会自己关自己
        var cClosed = 0
        val closeC: () -> Unit = { cClosed++ }
        group.opened(closeC)
        group.opened(closeC)
        assertEquals(0, cClosed)
    }
}
