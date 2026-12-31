package cn.coppea.rssreader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiTabBar
import ui.feice.mochi.basic.MochiTabBarDefaults
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiTabScaffoldState
import ui.feice.mochi.navigation.mochiHideWhenCovered
import ui.feice.mochi.theme.MochiDefaults

/**
 * 首页三标签容器：用公开的 MochiTabBar + 自己的显隐控制替代 MochiTabScaffold 的底栏，
 * 这样滚动时是整条向下滑出（不再缩成小胶囊），向上滚再整条滑回。
 * 标签只支持点击切换（Pager 关闭了手势滑动），避免和列表行的左右滑快捷操作冲突。
 */
@Composable
fun MochiHomeTabHost(
    tabs: ImmutableList<MochiTabItem>,
    state: MochiTabScaffoldState,
    onReselect: (Int) -> Unit = {},
    revealTick: Int = 0,
    accessory: (@Composable (Boolean) -> Unit)? = null,
    content: @Composable (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val behavior = remember { MochiTabBarDefaults.behavior() }
    val background = MochiDefaults.groupedBackground()
    val backdrop = rememberMochiBackdrop(background)
    val pagerState = rememberPagerState(initialPage = state.selectedIndex) { tabs.size }

    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    // 与 MochiTabScaffold 相同：底栏实际高度含垂直留白与系统导航栏，量出来后固定给页面底部留白，显隐时不跳动。
    val initialBarPx = navBottomPx + with(density) { (behavior.height + 24.dp).roundToPx() }
    var barPx by remember { mutableIntStateOf(initialBarPx) }
    val bottomInset = with(density) { barPx.toDp() }

    val barHidden = remember { mutableStateOf(false) }
    val accumulated = remember { mutableFloatStateOf(0f) }
    val hideThreshold = with(density) { 12.dp.toPx() }
    val showThreshold = with(density) { 16.dp.toPx() }

    val scrollConnection = remember(density, hideThreshold, showThreshold) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val dy = consumed.y
                if (dy == 0f) return Offset.Zero
                val previous = accumulated.floatValue
                if (previous != 0f && (previous > 0f) != (dy > 0f)) accumulated.floatValue = 0f
                val next = accumulated.floatValue + dy
                // 内容向下滚（手指上推）：累计超过阈值整条隐藏；向上滚（手指下拉）：恢复显示。
                if (next < -hideThreshold) {
                    barHidden.value = true
                    accumulated.floatValue = 0f
                } else if (next > showThreshold) {
                    barHidden.value = false
                    accumulated.floatValue = 0f
                } else {
                    accumulated.floatValue = next
                }
                return Offset.Zero
            }
        }
    }

    // 点击 Tab 或程序切页：驱动 Pager
    LaunchedEffect(state.selectedIndex) {
        if (pagerState.currentPage != state.selectedIndex) {
            pagerState.animateScrollToPage(state.selectedIndex)
        }
        barHidden.value = false
        accumulated.floatValue = 0f
    }

    // 手指左右滑切页完成后同步选中态
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page != state.selectedIndex) {
                state.select(page)
            }
        }
    }

    // 从文章页/二级页返回首页时始终把底栏请回来
    LaunchedEffect(revealTick) {
        barHidden.value = false
        accumulated.floatValue = 0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.union(WindowInsets.mandatorySystemGestures).only(WindowInsetsSides.Horizontal),
            ),
    ) {
        CompositionLocalProvider(LocalMochiBottomBarInset provides bottomInset) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = tabs.size,
                userScrollEnabled = false,
                modifier = Modifier
                    .fillMaxSize()
                    .mochiBackdropSource(backdrop)
                    .nestedScroll(scrollConnection),
            ) { page ->
                content(page)
            }
        }

        AnimatedVisibility(
            visible = !barHidden.value,
            enter = slideInVertically(animationSpec = tween(180)) { it } + fadeIn(animationSpec = tween(160)),
            exit = slideOutVertically(animationSpec = tween(180)) { it } + fadeOut(animationSpec = tween(160)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            CompositionLocalProvider(LocalMochiBackdrop provides backdrop) {
                MochiTabBar(
                    selectedIndex = state.selectedIndex,
                    onSelect = { index ->
                        if (index == state.selectedIndex) {
                            onReselect(index)
                        } else {
                            state.select(index)
                            barHidden.value = false
                            accumulated.floatValue = 0f
                            scope.launch { pagerState.animateScrollToPage(index) }
                        }
                    },
                    items = tabs,
                    behavior = behavior,
                    accessory = accessory,
                    onReselect = { index -> onReselect(index) },
                    modifier = Modifier
                        .onSizeChanged { barPx = it.height }
                        .mochiHideWhenCovered()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }
    }
}
