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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.LocalAppBottomBarInset
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 底部标签项：标签 + 图标（ImageVector）+ 角标（数字串；空串表示只显示小圆点；null 不显示）。 */
data class HomeTabItem(
    val label: String,
    val icon: ImageVector,
    val badge: String? = null,
)

/** 底部三标签选中状态（替代旧 `MochiTabScaffoldState`）；`rememberSaveable` 保证旋转后恢复。 */
@Stable
class HomeTabState(initialIndex: Int = 0) {
    var selectedIndex by mutableIntStateOf(initialIndex)
        private set

    fun select(index: Int) {
        selectedIndex = index
    }

    internal companion object {
        val Saver: Saver<HomeTabState, Int> = Saver(save = { it.selectedIndex }, restore = { HomeTabState(it) })
    }
}

@Composable
fun rememberHomeTabState(initialIndex: Int = 0): HomeTabState =
    rememberSaveable(saver = HomeTabState.Saver) { HomeTabState(initialIndex) }

/**
 * 首页三标签容器（B5 起底栏换 miuix `NavigationBar`）：
 * 保留旧 `MochiHomeTabHost` 的交互常量——底栏滚动向下隐藏、向上恢复（手写状态机），
 * 点击切换驱动 Pager（Pager 关闭手势滑动，避免和列表行左右滑冲突），以及重选当前 Tab 回到顶部。
 * 旧的玻璃背景/来源取样随 Mochi 一起移除，底栏用 miuix 的实色表面。
 */
@Composable
fun HomeTabHost(
    tabs: ImmutableList<HomeTabItem>,
    state: HomeTabState,
    onReselect: (Int) -> Unit = {},
    revealTick: Int = 0,
    onBottomBarHeightChange: (Dp) -> Unit = {},
    content: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    val background = MiuixTheme.colorScheme.surface
    val pagerState = rememberPagerState(initialPage = state.selectedIndex) { tabs.size }
    var preloadAdjacentTabs by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // 冷启首帧仅组合当前 Tab；首帧落稳后再预组合相邻页，保证切 Tab 零延迟
        delay(220L)
        preloadAdjacentTabs = true
    }

    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    // 底栏实际高度含系统导航栏，量出来后固定给页面底部留白，显隐时不跳动。
    val initialBarPx = navBottomPx + with(density) { NavigationBarDefaults.ItemHeight.roundToPx() }
    var barPx by remember { mutableIntStateOf(initialBarPx) }
    val bottomInset = with(density) { barPx.toDp() }
    val barExtraDp = with(density) { (barPx - navBottomPx).coerceAtLeast(0).toDp() }

    val barHidden = remember { mutableStateOf(false) }
    val accumulated = remember { mutableFloatStateOf(0f) }
    val hideThreshold = with(density) { 20.dp.toPx() }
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

    // 点击 Tab 或程序切页：瞬切驱动 Pager（零延迟，避免横穿中间页）
    LaunchedEffect(state.selectedIndex) {
        if (pagerState.currentPage != state.selectedIndex) {
            pagerState.scrollToPage(state.selectedIndex)
        }
        barHidden.value = false
        accumulated.floatValue = 0f
    }

    LaunchedEffect(barHidden.value, barExtraDp) {
        onBottomBarHeightChange(if (barHidden.value) 0.dp else barExtraDp)
    }

    // 手指左右滑切页完成后同步选中态（Pager 虽禁手势，留作保险）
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
        CompositionLocalProvider(LocalAppBottomBarInset provides bottomInset) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = if (preloadAdjacentTabs) 1 else 0,
                userScrollEnabled = false,
                modifier = Modifier
                    .fillMaxSize()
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
            NavigationBar(
                modifier = Modifier.onSizeChanged { barPx = it.height },
            ) {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = state.selectedIndex == index,
                        onClick = {
                            if (index == state.selectedIndex) {
                                onReselect(index)
                            } else {
                                state.select(index)
                                barHidden.value = false
                                accumulated.floatValue = 0f
                            }
                        },
                        icon = tab.icon,
                        label = tab.label,
                        badge = tab.badge?.let { badgeText -> { TabBadge(badgeText) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabBadge(text: String) {
    if (text.isEmpty()) {
        // 空串表示只提示「有状态」：渲染成 miuix 默认小圆点。
        Badge()
    } else {
        Badge { Text(text = text) }
    }
}
