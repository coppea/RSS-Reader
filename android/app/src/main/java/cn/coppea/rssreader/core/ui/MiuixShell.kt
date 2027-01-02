package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * B5 壳层：返回键 / 顶栏按钮 / 页面骨架（滚动版与懒加载版）全部换成 miuix 原语。
 *
 * 形态规则（对应 Folo 式三 Tab + 二级页）：
 * - 顶层 Tab 页（无 `navigationIcon`）用 miuix `TopAppBar` 大标题，滚动折叠；
 * - 二级页（有 `navigationIcon`）用 `SmallTopAppBar` 小标题，返回键固定；
 * - 页面底色 `surface`（miuix：浅色 #F7F7F7 / 深色 #000000）；
 * - 水平边距统一对齐 miuix 官方口径：卡片左右 12dp、行内 16dp、标题/脚注 28dp；
 * - 底部留白按 [appContentBottomPadding]（无底栏 = 导航栏 + 40dp；有底栏 = max(导航栏 + 40dp, 底栏 + 16dp)）。
 */

/** 根部提供的返回动作（当前是 miuix-nav 返回栈 `pop`，栈空时交给系统返回）；未提供时点击无操作。 */
val LocalAppBack: ProvidableCompositionLocal<() -> Unit> = compositionLocalOf { {} }

/** 底部标签栏实际高度（含系统导航栏），由 `HomeTabHost` 量出后提供；页面底部留白用它，显隐时不跳动。 */
val LocalAppBottomBarInset: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/** 页面内容底部留白（口径沿用旧 `MochiTabScaffoldDefaults.contentBottomPadding`）。 */
@Composable
fun appContentBottomPadding(): Dp {
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bar = LocalAppBottomBarInset.current
    return if (bar > 0.dp) maxOf(nav + 40.dp, bar + 16.dp) else nav + 40.dp
}

/**
 * 返回按钮（对应旧 `MochiBackButton`）：点击调用 `onClick`，没有时走 [LocalAppBack]。
 * 旧导航壳的长按返回历史菜单未迁移（B7 一并去掉了只为它服务的 `history` 参数）。
 */
@Composable
fun MiuixBackButton(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val back = LocalAppBack.current
    val layoutDirection = LocalLayoutDirection.current
    IconButton(
        onClick = { if (onClick != null) onClick() else back() },
        modifier = modifier.semantics { contentDescription = "返回" },
    ) {
        Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Back, weight = SymbolWeights.Regular),
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                },
        )
    }
}

/** 顶栏图标按钮（对应旧 `MochiBarIconButton`）：miuix `IconButton`，尺寸沿用旧栏内 44dp。 */
@Composable
fun MiuixBarIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = 44.dp,
        minHeight = 44.dp,
    ) {
        content()
    }
}

/** 顶栏文字按钮（对应旧 `MochiBarButton`）：miuix `TextButton`，透明底 + primary 文字。 */
@Composable
fun MiuixBarButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val cs = MiuixTheme.colorScheme
    TextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            color = Color.Transparent,
            disabledColor = Color.Transparent,
            textColor = cs.primary,
            disabledTextColor = cs.disabledOnSecondaryVariant,
        ),
        textStyle = MiuixTheme.textStyles.body1,
    )
}

/** 普通图标按钮（对应旧 `MochiIconButton`）：miuix `IconButton`。 */
@Composable
fun MiuixIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    ) {
        content()
    }
}

/** 主操作按钮（对应旧 `MochiButton` 默认 Filled 样式）：miuix 主色 `Button`。 */
@Composable
fun MiuixButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColorsPrimary(),
    ) {
        // miuix `Button` 已在内部提供 `LocalContentColor`（按钮文字色），调用点文字/图标直接继承。
        content()
    }
}

/**
 * 页面骨架（滚动版，对应旧 `MochiCompactTitleScaffold`）：
 * 顶栏 + 一个自带 `verticalScroll` 的 `Column`；块间距 `contentSpacing`，水平边距由内部 `MiuixListSection` 按官方 12dp/28dp 控制。
 * `largeTitle = true` 时用大标题 `TopAppBar`（滚动折叠），用于顶层页。
 */
@Composable
fun MiuixScrollScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scrollState: ScrollState = rememberScrollState(),
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    contentSpacing: Dp = 16.dp,
    largeTitle: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val behavior = MiuixScrollBehavior()
    val layoutDirection = LocalLayoutDirection.current
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            if (largeTitle) {
                TopAppBar(
                    title = title,
                    subtitle = subtitle.orEmpty(),
                    navigationIcon = { navigationIcon?.invoke() },
                    actions = { actions?.invoke(this) },
                    scrollBehavior = behavior,
                )
            } else {
                SmallTopAppBar(
                    title = title,
                    subtitle = subtitle.orEmpty(),
                    navigationIcon = { navigationIcon?.invoke() },
                    actions = { actions?.invoke(this) },
                )
            }
        },
    ) { innerPadding ->
        val contentPaddingBottom = maxOf(innerPadding.calculateBottomPadding(), appContentBottomPadding())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (largeTitle) Modifier.nestedScroll(behavior.nestedScrollConnection) else Modifier,
                )
                .verticalScroll(scrollState)
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    top = innerPadding.calculateTopPadding(),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                    bottom = contentPaddingBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
            content = content,
        )
    }
}

/**
 * 页面骨架（懒加载版，对应旧 `MochiLazyCompactTitleScaffold`）：
 * 顶栏 + `LazyColumn`（左右 12dp，块间距 `contentSpacing`，同时作为懒加载分组的项间距）。
 * `searchBar` 是列表第 0 项，随内容滚走（旧骨架的行为）。
 * 传了 `onRefresh` 时用 miuix `PullToRefresh` 包住列表：下拉松开触发挂起刷新，刷新期间显示指示器。
 */
@Composable
fun MiuixLazyScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    listState: LazyListState = rememberLazyListState(),
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    searchBar: (@Composable () -> Unit)? = null,
    contentSpacing: Dp = MiuixListDefaults.SectionSpacing,
    onRefresh: (suspend () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    // 有返回键的二级页用固定小标题；顶层 Tab 页用大标题并按滚动折叠（与 Folo / HyperOS 一致）。
    val largeTitle = navigationIcon == null
    val behavior = MiuixScrollBehavior()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val layoutDirection = LocalLayoutDirection.current
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            if (largeTitle) {
                TopAppBar(
                    title = title,
                    subtitle = subtitle.orEmpty(),
                    navigationIcon = { navigationIcon?.invoke() },
                    actions = { actions?.invoke(this) },
                    scrollBehavior = behavior,
                )
            } else {
                SmallTopAppBar(
                    title = title,
                    subtitle = subtitle.orEmpty(),
                    navigationIcon = { navigationIcon?.invoke() },
                    actions = { actions?.invoke(this) },
                )
            }
        },
    ) { innerPadding ->
        val listContentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + 12.dp,
            top = innerPadding.calculateTopPadding(),
            end = innerPadding.calculateEndPadding(layoutDirection) + 12.dp,
            bottom = maxOf(innerPadding.calculateBottomPadding(), appContentBottomPadding()),
        )
        CompositionLocalProvider(LocalMiuixListItemSpacing provides contentSpacing) {
            val list: @Composable () -> Unit = {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (largeTitle && onRefresh == null) {
                                Modifier.nestedScroll(behavior.nestedScrollConnection)
                            } else {
                                Modifier
                            },
                        ),
                    contentPadding = listContentPadding,
                    verticalArrangement = Arrangement.spacedBy(contentSpacing),
                ) {
                    if (searchBar != null) {
                        item(key = "searchBar") { searchBar() }
                    }
                    content()
                }
            }
            if (onRefresh != null) {
                PullToRefresh(
                    isRefreshing = refreshing,
                    onRefresh = {
                        if (!refreshing) {
                            refreshing = true
                            scope.launch {
                                try {
                                    onRefresh()
                                } finally {
                                    refreshing = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = innerPadding,
                    topAppBarScrollBehavior = if (largeTitle) behavior else null,
                    color = cs.primary,
                    refreshTexts = RefreshTexts,
                    content = list,
                )
            } else {
                list()
            }
        }
    }
}

private val RefreshTexts = listOf("下拉刷新", "松开刷新", "正在刷新…", "刷新完成")
