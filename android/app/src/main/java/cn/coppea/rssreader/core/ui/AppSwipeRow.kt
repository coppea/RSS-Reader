package cn.coppea.rssreader.core.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * B6 自研滑动操作行（方案 C，替换 mochi `MochiSwipeRow` / `MochiSwipeAction`）：
 *
 * - 松手越过阈值 / 点按已露出的按钮时，在同一个回调里立刻「启动收回动画 + 触发动作」，没有旧库 120ms 的定格；
 * - 手势状态机、夹取规则、橡皮筋、单开一行、武装滞回逐条对齐旧库（纯逻辑抽成顶层函数并配单测）；
 * - 多动作（订阅页 3 个动作）平分露出宽度；武装（仅 `fullSwipe = true`）时首个动作拉满、其余收成 0；
 * - 不做 `removesRow`（删除收起行高）：本应用三处调用都是弹确认框或执行动作，不删行。
 */
@Immutable
class AppSwipeAction(
    /** 操作名称。 */
    val label: String,
    /** 按钮底色。 */
    val color: Color,
    /** 触发这个操作时执行（与收回动画同一回调内）。 */
    val onTrigger: () -> Unit,
    /** 文字和图标的颜色。 */
    val contentColor: Color = Color.White,
    /** 图标，参数是应使用的颜色。 */
    val icon: (@Composable (tint: Color) -> Unit)? = null,
)

/** 单开协调：同一时间只留一行打开（全局单例，行销毁时清理自己）。 */
internal class SwipeGroup {
    private var current: (() -> Unit)? = null

    /** 某行开始拖动或停在打开位置时登记自己，并让上一行收回。 */
    fun opened(close: () -> Unit) {
        if (current === close) return
        val previous = current
        current = close
        previous?.invoke()
    }

    /** 某行收起时注销自己（仅当自己仍是当前行才清空）。 */
    fun closed(close: () -> Unit) {
        if (current === close) current = null
    }
}

internal val AppSwipeGroup = SwipeGroup()

/** 滑行动作行的像素度量（px）；单测按 density = 1 直接用 dp 数值构造。 */
internal data class SwipeMetrics(
    /** 按钮离行边与上下边的内缩（8dp）。 */
    val edgeInset: Float,
    /** 同一侧按钮之间的间距（8dp）。 */
    val gap: Float,
    /** 关闭态下，无右滑动作时屏幕左边缘留给系统返回手势的热区（24dp）。 */
    val edgeBackZone: Float,
    /** 武装阈值在有效槽宽之外额外要求的距离（32dp）。 */
    val armMargin: Float,
    /** 不能全滑时，越过槽位后的橡皮筋上限（32dp）。 */
    val overDragBand: Float,
    /** 该侧没有动作时的橡皮筋上限（24dp）。 */
    val noActionBand: Float,
    /** 从打开的一侧往回跨 0、对侧也没有动作时的橡皮筋上限（16dp）。 */
    val crossBand: Float,
    /** 有效槽宽不超过「行宽 - 该值」（48dp）。 */
    val endGuard: Float,
    /** 甩动速度阈值（250dp，单位 px/s）。 */
    val flingVelocity: Float,
    /** 武装后回退多少才解除武装（12dp 滞回）。 */
    val disarmMargin: Float,
)

@Composable
fun AppSwipeRow(
    actions: List<AppSwipeAction>,
    modifier: Modifier = Modifier,
    leadingActions: List<AppSwipeAction> = emptyList(),
    fullSwipe: Boolean = true,
    fullSwipeFraction: Float = 0.6f,
    actionWidth: Dp = 76.dp,
    actionShape: Shape = AppCapsuleShape,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val slotPx = with(density) { actionWidth.toPx() }
    val metrics = remember(density) {
        with(density) {
            SwipeMetrics(
                edgeInset = 8.dp.toPx(),
                gap = 8.dp.toPx(),
                edgeBackZone = 24.dp.toPx(),
                armMargin = 32.dp.toPx(),
                overDragBand = 32.dp.toPx(),
                noActionBand = 24.dp.toPx(),
                crossBand = 16.dp.toPx(),
                endGuard = 48.dp.toPx(),
                flingVelocity = 250.dp.toPx(),
                disarmMargin = 12.dp.toPx(),
            )
        }
    }
    val openPx = slotPx * actions.size
    val leadPx = slotPx * leadingActions.size
    val currentActions by rememberUpdatedState(actions)
    val currentLeading by rememberUpdatedState(leadingActions)

    // 内容往左（负）/ 往右（正）挪了多少 px；拖动直接写状态，开/收/回弹用可取消的动画 Job 写同一个状态
    var widthPx by remember { mutableIntStateOf(0) }
    var heightPx by remember { mutableIntStateOf(0) }
    var offsetPx by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    val busyRef = remember { booleanArrayOf(false) }
    val armT = remember { androidx.compose.animation.core.Animatable(0f) }
    val pulseAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    var pulsingKey by remember { mutableIntStateOf(0) }
    val offsetJobRef = remember { arrayOfNulls<Job>(1) }

    val closeRef = remember { arrayOfNulls<() -> Unit>(1) }
    val closeSelf: () -> Unit = remember { { closeRef[0]?.invoke() } }

    fun animateOffset(from: Float, to: Float, initialVelocity: Float, spec: AnimationSpec<Float>) {
        offsetJobRef[0]?.cancel()
        offsetJobRef[0] = scope.launch {
            animate(initialValue = from, targetValue = to, initialVelocity = initialVelocity, animationSpec = spec) { value, _ ->
                offsetPx = value
            }
        }
    }

    fun close(velocity: Float = 0f, startOffset: Float? = null) {
        opened = false
        armed = false
        AppSwipeGroup.closed(closeSelf)
        val from = startOffset ?: offsetPx
        if (startOffset != null) offsetPx = startOffset
        animateOffset(from, 0f, velocity, AppMotion.Settle)
        if (armT.value != 0f) {
            scope.launch { armT.animateTo(0f, AppMotion.Pulse) }
        }
    }
    closeRef[0] = { close() }
    DisposableEffect(Unit) { onDispose { AppSwipeGroup.closed(closeSelf) } }

    fun pop(key: Int) {
        pulsingKey = key
        scope.launch {
            pulseAnim.snapTo(0f)
            pulseAnim.animateTo(1f, AppMotion.spring(0.12f, 0.9f))
            pulseAnim.animateTo(0f, AppMotion.spring(0.3f, 0.7f))
        }
    }

    fun fire(action: AppSwipeAction, side: Int, velocity: Float = 0f, startOffset: Float? = null, withHaptic: Boolean = true) {
        if (busyRef[0]) return
        if (withHaptic) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        val list = if (side < 0) currentActions else currentLeading
        val index = list.indexOf(action)
        if (index >= 0) pop(side * (index + 1))
        armed = false
        busyRef[0] = true
        // 方案 C：同一回调内启动收回 + 立刻触发动作（不留 120ms 定格）；收回期间挡住重复触发
        close(velocity, startOffset)
        action.onTrigger()
        val closingJob = offsetJobRef[0]
        scope.launch {
            closingJob?.join()
            busyRef[0] = false
        }
    }
    val fireRef = remember { arrayOfNulls<(AppSwipeAction, Int) -> Unit>(1) }
    fireRef[0] = { action, side -> fire(action, side) }

    Box(
        modifier = modifier
            .onSizeChanged {
                widthPx = it.width
                heightPx = it.height
            }
            .pointerInput(openPx, leadPx, fullSwipe, fullSwipeFraction, metrics) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (busyRef[0]) return@awaitEachGesture
                    val tracker = VelocityTracker()
                    tracker.addPointerInputChange(down)
                    val start = offsetPx
                    val wasOpened = opened
                    val startSide = when {
                        start < -0.5f -> -1
                        start > 0.5f -> 1
                        else -> 0
                    }
                    val slop = viewConfiguration.touchSlop
                    val edgePassThrough = !wasOpened && startSide == 0 && leadPx == 0f && down.position.x < metrics.edgeBackZone
                    var dx = 0f
                    var dy = 0f
                    var claimed = false
                    val activePointerId = down.id
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == activePointerId }
                        if (ch == null || !ch.pressed) {
                            // 打开时轻点非按钮区域 = 收回（点在操作按钮上时子级已消费 up，此处不抢）
                            if (wasOpened && ch != null && !ch.isConsumed) close()
                            return@awaitEachGesture
                        }
                        if (ch.isConsumed) return@awaitEachGesture
                        tracker.addPointerInputChange(ch)
                        dx += ch.position.x - ch.previousPosition.x
                        dy += ch.position.y - ch.previousPosition.y
                        // 纵向滚动优先：明显竖划时立即放手给外层列表
                        if (!wasOpened && abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                        // 关闭态且无右滑动作时，屏幕左边缘起始的右滑让给导航返回手势
                        if (edgePassThrough && dx > slop) return@awaitEachGesture
                        if (abs(dx) > slop && (wasOpened || abs(dx) > abs(dy) * HorizontalAngleRatio)) {
                            ch.consume()
                            claimed = true
                            break
                        }
                    }
                    if (!claimed) return@awaitEachGesture

                    offsetJobRef[0]?.cancel()
                    val over = dx - sign(dx) * slop
                    var raw = start + over
                    // 锁住本次手势所属的一侧：从打开的一侧往回甩过 0 时只归零收回，不直接甩开对侧
                    val gestureSide = when {
                        startSide != 0 -> startSide
                        raw < 0f -> -1
                        else -> 1
                    }
                    AppSwipeGroup.opened(closeSelf)
                    opened = true
                    val rowWidth = (if (widthPx > 0) widthPx else size.width).toFloat().coerceAtLeast(1f)
                    val effTrailing = effectiveOpenPx(openPx, rowWidth, metrics.endGuard)
                    val effLeading = effectiveOpenPx(leadPx, rowWidth, metrics.endGuard)
                    var lastClamped = start

                    fun apply(r: Float) {
                        val prevClamped = lastClamped
                        val clamped = clampSwipeOffset(
                            raw = r,
                            rowWidth = rowWidth,
                            openPx = effTrailing,
                            leadPx = effLeading,
                            startSide = startSide,
                            gestureSide = gestureSide,
                            fullSwipe = fullSwipe,
                            fullSwipeFraction = fullSwipeFraction,
                            metrics = metrics,
                        )
                        lastClamped = clamped
                        offsetPx = clamped
                        val sideOpenPx = when {
                            clamped < 0f -> effTrailing
                            clamped > 0f -> effLeading
                            else -> 0f
                        }
                        val armThreshold = swipeArmThreshold(rowWidth, sideOpenPx, fullSwipeFraction, metrics.armMargin)
                        val canArm = fullSwipe && sideOpenPx > 0f && armThreshold < rowWidth * MaxFullSwipeFraction
                        val outward = abs(clamped) > abs(prevClamped)
                        val nowArmed = canArm && if (!armed) {
                            abs(clamped) > armThreshold && outward
                        } else {
                            abs(clamped) > disarmThreshold(armThreshold, metrics.disarmMargin)
                        }
                        if (nowArmed != armed) {
                            armed = nowArmed
                            haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            if (nowArmed) pop(if (clamped < 0f) -1 else 1)
                            scope.launch { armT.animateTo(if (nowArmed) 1f else 0f, AppMotion.Pulse) }
                        }
                    }

                    var settledNormally = false
                    try {
                        apply(raw)
                        var completedDrag = false
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val c = ev.changes.firstOrNull { it.id == activePointerId } ?: break
                            if (c.isConsumed) break
                            tracker.addPointerInputChange(c)
                            val stepDx = c.position.x - c.previousPosition.x
                            if (stepDx != 0f) {
                                raw += stepDx
                                apply(raw)
                            }
                            c.consume()
                            if (!c.pressed) {
                                completedDrag = true
                                break
                            }
                        }
                        if (!completedDrag) return@awaitEachGesture
                        settledNormally = true
                        val velocity = tracker.calculateVelocity().x
                        val cur = lastClamped
                        when (
                            resolveSwipeRelease(
                                cur = cur,
                                velocity = velocity,
                                armed = armed,
                                trailingOpenPx = effTrailing,
                                leadingOpenPx = effLeading,
                                gestureSide = gestureSide,
                                flingPx = metrics.flingVelocity,
                            )
                        ) {
                            SwipeRelease.Trigger -> {
                                val side = if (cur < 0f) -1 else 1
                                val first = (if (side < 0) currentActions else currentLeading).firstOrNull()
                                if (first != null) {
                                    fire(first, side, velocity, startOffset = cur, withHaptic = false)
                                } else {
                                    close(velocity, startOffset = cur)
                                }
                            }

                            SwipeRelease.Open -> {
                                val sideOpenPx = if (cur < 0f) effTrailing else effLeading
                                val target = if (cur < 0f) -sideOpenPx else sideOpenPx
                                opened = true
                                AppSwipeGroup.opened(closeSelf)
                                animateOffset(cur, target, velocity, AppMotion.Control)
                            }

                            SwipeRelease.Close -> close(velocity, startOffset = cur)
                        }
                    } finally {
                        // 手指取消 / 被外层打断：按当前位移收回，不触发
                        if (!settledNormally) close(startOffset = lastClamped)
                    }
                }
            }
            .semantics {
                val list = buildList(leadingActions.size + actions.size) {
                    leadingActions.forEach { a ->
                        add(
                            CustomAccessibilityAction(a.label) {
                                fireRef[0]?.invoke(a, 1)
                                true
                            },
                        )
                    }
                    actions.forEach { a ->
                        add(
                            CustomAccessibilityAction(a.label) {
                                fireRef[0]?.invoke(a, -1)
                                true
                            },
                        )
                    }
                }
                if (list.isNotEmpty()) customActions = list
            },
    ) {
        // 操作按钮层：比内容更靠下，内容滑开后露出（按钮底色落在卡片容器底色上）。
        // 仅在对应侧有露出时组合。
        if (offsetPx < 0f && currentActions.isNotEmpty()) {
            SwipeActionsLayer(
                actions = currentActions,
                revealed = { (-offsetPx).coerceAtLeast(0f) },
                armT = { if (offsetPx < 0f) armT.value else 0f },
                pulse = { key -> if (pulsingKey == key) pulseAnim.value else 0f },
                keyBase = { -(it + 1) },
                rowWidth = { widthPx.toFloat() },
                rowHeight = { heightPx.toFloat() },
                slotPx = slotPx,
                inset = metrics.edgeInset,
                gap = metrics.gap,
                fromEnd = true,
                shape = actionShape,
                onFire = { action -> fire(action, -1) },
            )
        }
        if (offsetPx > 0f && currentLeading.isNotEmpty()) {
            SwipeActionsLayer(
                actions = currentLeading,
                revealed = { offsetPx.coerceAtLeast(0f) },
                armT = { if (offsetPx > 0f) armT.value else 0f },
                pulse = { key -> if (pulsingKey == key) pulseAnim.value else 0f },
                keyBase = { it + 1 },
                rowWidth = { widthPx.toFloat() },
                rowHeight = { heightPx.toFloat() },
                slotPx = slotPx,
                inset = metrics.edgeInset,
                gap = metrics.gap,
                fromEnd = false,
                shape = actionShape,
                onFire = { action -> fire(action, 1) },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetPx },
        ) {
            content()
            // 打开时盖一层接住轻点（只收回，不点开文章）；开始收回的那一刻就撤掉
            if (opened) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            detectTapGestures {
                                if (!busyRef[0] && offsetPx != 0f) close()
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.SwipeActionsLayer(
    actions: List<AppSwipeAction>,
    revealed: () -> Float,
    armT: () -> Float,
    pulse: (Int) -> Float,
    keyBase: (Int) -> Int,
    rowWidth: () -> Float,
    rowHeight: () -> Float,
    slotPx: Float,
    inset: Float,
    gap: Float,
    fromEnd: Boolean,
    shape: Shape,
    onFire: (AppSwipeAction) -> Unit,
) {
    Layout(
        // matchParentSize 而不是 fillMaxSize：列表项里高度约束无界（maxHeight = Infinity），
        // fillMaxSize 会让本层量出 Int.MAX_VALUE 高，画布 Size(宽 × Int.MAX_VALUE) 直接抛
        // IllegalStateException；matchParentSize 在父 Box 量完内容后拿固定尺寸，行高才是真实的。
        modifier = Modifier.matchParentSize(),
        content = {
            actions.forEachIndexed { index, action ->
                SwipePill(
                    action = action,
                    // 在绘制期用当前露出量现算：先前把布局阶段量出的矩形宽度存进普通数组再读，
                    // 真机上滑开稳定后读到的还是中途的旧值，文字/图标几乎透明（只剩蓝色空胶囊）。
                    labelAlpha = {
                        val rect = swipeActionRect(
                            rowWidth = rowWidth(),
                            rowHeight = rowHeight(),
                            revealed = revealed(),
                            count = actions.size,
                            index = index,
                            progress = armT(),
                            inset = inset,
                            gap = gap,
                            fromEnd = fromEnd,
                            slotWidth = slotPx,
                        )
                        val natural = (slotPx - gap).coerceAtLeast(1f)
                        ((rect.width - natural * 0.55f) / (natural * 0.4f)).coerceIn(0f, 1f)
                    },
                    pulse = { pulse(keyBase(index)) },
                    shape = shape,
                    onClick = { onFire(action) },
                )
            }
        },
    ) { measurables, constraints ->
        val rowW = constraints.maxWidth.toFloat()
        val rowH = constraints.maxHeight.toFloat()
        val r = revealed()
        val t = armT()
        val placeables = measurables.mapIndexed { index, measurable ->
            val rect = swipeActionRect(rowW, rowH, r, actions.size, index, t, inset, gap, fromEnd, slotPx)
            measurable.measure(
                Constraints.fixed(
                    rect.width.roundToInt().coerceAtLeast(0),
                    rect.height.roundToInt().coerceAtLeast(0),
                ),
            ) to rect
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { (placeable, rect) ->
                placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
            }
        }
    }
}

@Composable
private fun SwipePill(
    action: AppSwipeAction,
    labelAlpha: () -> Float,
    pulse: () -> Float,
    shape: Shape,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .graphicsLayer {
                val s = 1f + 0.03f * pulse().coerceIn(0f, 1f)
                scaleX = s
                scaleY = s
            }
            .background(action.color, shape)
            .clip(shape)
            .pointerInput(action) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .wrapContentSize()
                .graphicsLayer {
                    val a = labelAlpha().coerceIn(0f, 1f)
                    alpha = a
                    scaleX = 0.8f + 0.2f * a
                    scaleY = 0.8f + 0.2f * a
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            action.icon?.invoke(action.contentColor)
            Text(
                text = action.label,
                color = action.contentColor,
                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 纯逻辑（无 Compose 运行时依赖，供 TimelineSwipeLogicTest 覆盖）
// ---------------------------------------------------------------------------

/** 松手后的去向。 */
internal sealed interface SwipeRelease {
    /** 越过阈值松手：执行该侧第一个动作。 */
    data object Trigger : SwipeRelease

    /** 停在打开位置（露出动作按钮）。 */
    data object Open : SwipeRelease

    /** 收回关闭。 */
    data object Close : SwipeRelease
}

private const val HorizontalAngleRatio = 1.35f
internal const val MaxFullSwipeFraction = 0.95f

/** 有效槽宽：动作槽总宽，最多占「行宽 - endGuard」。 */
internal fun effectiveOpenPx(slotTotalPx: Float, rowWidth: Float, endGuardPx: Float): Float =
    min(slotTotalPx, (rowWidth - endGuardPx).coerceAtLeast(0f))

/** 全滑武装阈值：max(行宽 × fullSwipeFraction, 有效槽宽 + armMargin)。 */
internal fun swipeArmThreshold(rowWidth: Float, openPx: Float, fullSwipeFraction: Float, armMarginPx: Float): Float =
    max(rowWidth * fullSwipeFraction, openPx + armMarginPx)

/** 武装后回退到该值以内才解除武装（滞回，防止停在阈值边微抖连震）。 */
internal fun disarmThreshold(armThreshold: Float, disarmMarginPx: Float): Float =
    (armThreshold - disarmMarginPx).coerceAtLeast(0f)

/** 橡皮筋阻尼（与 mochi `rubberBand` 同公式）。 */
internal fun rubberBand(overshoot: Float, dimension: Float, band: Float): Float {
    if (band <= 0f || dimension <= 0f || overshoot == 0f) return 0f
    val f = (1f - 1f / (abs(overshoot) * 0.55f / dimension + 1f)) * dimension
    return sign(overshoot) * f / (1f + f / band)
}

/**
 * 夹取原始滑动位移（px；负 = 左滑露右侧动作，正 = 右滑露左侧动作）。
 * 逐条移植自 `MochiSwipeRow`：
 * - 从打开的一侧往回跨过 0：对侧有动作则夹到 0，否则橡皮筋；
 * - 锁定的手势方向跨向对侧且对侧有动作 → 0；
 * - 该侧没有动作 → 橡皮筋；
 * - 不能全滑时超出有效槽宽 → 在槽宽外加橡皮筋；
 * - 其余夹在 [-行宽, 行宽]。
 */
internal fun clampSwipeOffset(
    raw: Float,
    rowWidth: Float,
    openPx: Float,
    leadPx: Float,
    startSide: Int,
    gestureSide: Int,
    fullSwipe: Boolean,
    fullSwipeFraction: Float,
    metrics: SwipeMetrics,
): Float {
    val w = rowWidth.coerceAtLeast(1f)
    val trailingArm = swipeArmThreshold(w, openPx, fullSwipeFraction, metrics.armMargin)
    val leadingArm = swipeArmThreshold(w, leadPx, fullSwipeFraction, metrics.armMargin)
    val canFullTrailing = fullSwipe && openPx > 0f && trailingArm < w * MaxFullSwipeFraction
    val canFullLeading = fullSwipe && leadPx > 0f && leadingArm < w * MaxFullSwipeFraction
    return when {
        startSide < 0 && raw > 0f -> if (leadPx > 0f) 0f else rubberBand(raw, w, metrics.crossBand)
        startSide > 0 && raw < 0f -> if (openPx > 0f) 0f else -rubberBand(-raw, w, metrics.crossBand)
        gestureSide < 0 && raw > 0f && leadPx > 0f -> 0f
        gestureSide > 0 && raw < 0f && openPx > 0f -> 0f
        raw > 0f && leadPx == 0f -> rubberBand(raw, w, metrics.noActionBand)
        raw < 0f && openPx == 0f -> -rubberBand(-raw, w, metrics.noActionBand)
        !canFullTrailing && raw < -openPx -> -openPx + rubberBand(raw + openPx, w, metrics.overDragBand)
        !canFullLeading && raw > leadPx -> leadPx + rubberBand(raw - leadPx, w, metrics.overDragBand)
        else -> raw.coerceIn(-w, w)
    }
}

/**
 * 松手后的去向。
 *
 * @param cur 松手时的位移（px，负 = 右侧动作，正 = 左侧动作）
 * @param velocity 松手时的 x 速度（px/s）
 * @param armed 是否已武装（越过全滑阈值且未回退）
 * @param trailingOpenPx 右侧有效槽宽（正数，0 = 无动作）
 * @param leadingOpenPx 左侧有效槽宽
 * @param gestureSide 本次手势锁定的方向（-1 / 1）
 * @param flingPx 甩动速度阈值（px/s）
 * @param projectionSeconds 慢速松手时的速度投影时长
 */
internal fun resolveSwipeRelease(
    cur: Float,
    velocity: Float,
    armed: Boolean,
    trailingOpenPx: Float,
    leadingOpenPx: Float,
    gestureSide: Int,
    flingPx: Float,
    projectionSeconds: Float = 0.15f,
): SwipeRelease {
    // 已从一侧跨回 0（或反向橡皮筋）：直接收回，绝不误触发或打开对侧
    if ((gestureSide < 0 && cur >= 0f) || (gestureSide > 0 && cur <= 0f)) return SwipeRelease.Close
    if (cur == 0f) return SwipeRelease.Close
    val sideOpenPx = if (cur < 0f) trailingOpenPx else leadingOpenPx
    // 松手时正朝反方向猛甩取消：带速度收回
    val cancellingFling = (cur < 0f && velocity >= flingPx) || (cur > 0f && velocity <= -flingPx)
    if (cancellingFling) return SwipeRelease.Close
    if (armed && sideOpenPx > 0f) return SwipeRelease.Trigger
    // 甩得够快就按方向开合；慢慢松手才按位置 + 速度投影是否过半开判断
    val projected = cur + velocity * projectionSeconds
    val toward = when {
        abs(velocity) >= flingPx -> if (cur < 0f) velocity < 0f else velocity > 0f
        cur < 0f -> projected < -sideOpenPx / 2f
        else -> projected > sideOpenPx / 2f
    }
    return if (sideOpenPx > 0f && toward) SwipeRelease.Open else SwipeRelease.Close
}

/**
 * 一侧动作按钮的几何（px），移植自 mochi `swipeActionRect`：
 * 距离从这一侧的行边量起：`[edge, edge + share]` 是第 0 个（最靠边）；多动作时平分露出空间。
 * 露出很少时是正圆点（宽 = 高，随露出长大），露出满一槽后长成满高胶囊（上下各留 edge）。
 * `progress`（armT）> 0 时，首个动作的宽度拉满、其余按 (1 - progress) 收窄（全滑武装态）。
 *
 * @param fromEnd true = 右侧动作（贴行右侧排），false = 左侧动作
 */
internal fun swipeActionRect(
    rowWidth: Float,
    rowHeight: Float,
    revealed: Float,
    count: Int,
    index: Int,
    progress: Float,
    inset: Float,
    gap: Float,
    fromEnd: Boolean,
    slotWidth: Float,
): Rect {
    if (count <= 0 || index !in 0 until count || rowWidth <= 0f || rowHeight <= 0f) return Rect.Zero
    val t = progress.coerceIn(0f, 1f)
    val edge = min(inset, rowHeight / 2f)
    val r = revealed.coerceIn(0f, rowWidth)
    val space = (r - 2f * edge).coerceAtLeast(0f)
    val between = min(gap * (1f - t), space / count)
    val share = (space - between * (count - 1)).coerceAtLeast(0f) / count
    val first = share * (1f + (count - 1) * t)
    val other = share * (1f - t)
    val width = if (index == 0) first else other
    val start = edge + if (index == 0) 0f else first + between + (index - 1) * (other + between)
    val fullHeight = (rowHeight - 2f * edge).coerceAtLeast(0f) * if (index == 0) 1f else (1f - t)
    // 初露出时从小圆点长出；完整打开后贴齐三侧边距
    val open = ((r / (count * slotWidth).coerceAtLeast(1f) - 0.75f) / 0.25f).coerceIn(0f, 1f)
    val dotHeight = min(fullHeight, width)
    val height = dotHeight + (fullHeight - dotHeight) * open
    val left = if (fromEnd) rowWidth - start - width else start
    val top = (rowHeight - height) / 2f
    return Rect(left, top, left + width, top + height)
}
