package cn.coppea.rssreader

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppNavEntry
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.RssTheme
import cn.coppea.rssreader.core.theme.appIsDark
import cn.coppea.rssreader.core.ui.AppToastHost
import cn.coppea.rssreader.core.ui.LocalAppBack
import cn.coppea.rssreader.core.ui.rememberAppToastState
import cn.coppea.rssreader.feature.rss.AiSettingsScreen
import cn.coppea.rssreader.feature.rss.ArticleScreen
import cn.coppea.rssreader.feature.rss.CacheSyncSettingsScreen
import cn.coppea.rssreader.feature.rss.FeedsScreen
import cn.coppea.rssreader.feature.rss.OpmlSettingsScreen
import cn.coppea.rssreader.feature.rss.ReadingSettingsScreen
import cn.coppea.rssreader.feature.rss.RetentionSettingsScreen
import cn.coppea.rssreader.feature.rss.RssUiState
import cn.coppea.rssreader.feature.rss.RuleEditorScreen
import cn.coppea.rssreader.feature.rss.RulesScreen
import cn.coppea.rssreader.feature.rss.ScopedTimelineScreen
import cn.coppea.rssreader.feature.rss.SearchScreen
import cn.coppea.rssreader.feature.rss.ServerSettingsScreen
import cn.coppea.rssreader.feature.rss.SettingsScreen
import cn.coppea.rssreader.feature.rss.TimelineScreen
import cn.coppea.rssreader.feature.rss.UpdateSettingsScreen
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ListView
import top.yukonga.miuix.kmp.icon.symbol.Read
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavController
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.symbol.toImageVector

/** 根导航壳只关心两项数据：未读角标与订阅错误提示；其余状态变化不应触发整棵根树重组。 */
internal data class HomeTabChrome(
    val unreadBadge: String? = null,
    val hasFeedError: Boolean = false,
)

internal fun homeTabChromeFor(state: RssUiState): HomeTabChrome = HomeTabChrome(
    unreadBadge = when {
        !state.config.isReady || state.unreadTotal <= 0 -> null
        state.unreadTotal > 99 -> "99+"
        else -> "${state.unreadTotal}"
    },
    hasFeedError = state.feeds.any { !it.lastError.isNullOrBlank() },
)

@Composable
fun RssReaderApp(container: AppContainer) {
    RssTheme {
        val isDark = appIsDark()
        LaunchedEffect(isDark) {
            container.articleWebViewPool.scheduleWarmUp(isDark)
            container.articleWebViewPool.updateTheme(isDark)
        }
        // miuix-nav：栈里每项是「uid + 路由」。每次 push 换新 uid，允许同一路由在栈里出现多次
        // （同源时间线 / 同一篇文章会被反复打开）；uid 跟着栈一起存盘，进程重建后仍不冲突。
        val nav = rememberNavController<AppNavEntry>(AppNavEntry(uid = 0L, route = AppRoute.Home))
        val uidSeq = remember { longArrayOf(0L) }
        val pushRoute: (AppRoute) -> Unit = remember(nav) {
            { route: AppRoute ->
                val uid = maxOf(uidSeq[0], nav.backStack.maxOfOrNull { (it as AppNavEntry).uid } ?: 0L) + 1L
                uidSeq[0] = uid
                nav.push(AppNavEntry(uid = uid, route = route))
            }
        }
        val tabState = rememberHomeTabState()
        val toast = rememberAppToastState()
        val initialChrome = remember(container.rssStore) {
            homeTabChromeFor(container.rssStore.state.value)
        }
        val chromeFlow = remember(container.rssStore) {
            container.rssStore.state
                .map(::homeTabChromeFor)
                .distinctUntilChanged()
        }
        val chrome by chromeFlow.collectAsState(initial = initialChrome)
        val appScope = rememberCoroutineScope()
        val timelineListState = rememberLazyListState()
        val feedsListState = rememberLazyListState()
        var homeBarRevealTick by remember { mutableIntStateOf(0) }
        var homeBarOffset by remember { mutableStateOf(0.dp) }

        // 顶栏返回按钮走这里——先让导航栈 pop，栈空时交给系统返回（等价返回键的兜底）。
        val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
        val appBack: () -> Unit = remember(nav, backDispatcher) {
            {
                if (!nav.pop()) backDispatcher?.onBackPressed()
            }
        }

        val unreadBadge = chrome.unreadBadge
        val hasFeedError = chrome.hasFeedError

        val readIcon = remember { MiuixIcons.Symbol.Read.toImageVector() }
        val feedsIcon = remember { MiuixIcons.Symbol.ListView.toImageVector() }
        val settingsIcon = remember { MiuixIcons.Symbol.Settings.toImageVector() }
        val tabs = remember(unreadBadge, hasFeedError) {
            persistentListOf(
                HomeTabItem(
                    label = "阅读",
                    icon = readIcon,
                    badge = unreadBadge,
                ),
                HomeTabItem(
                    label = "订阅",
                    icon = feedsIcon,
                    badge = if (hasFeedError) "" else null,
                ),
                HomeTabItem(
                    label = "设置",
                    icon = settingsIcon,
                ),
            )
        }

        CompositionLocalProvider(LocalAppBack provides appBack) {
            // 转场用 miuix 默认（MiuixDefault：新页从右滑入 + 前页视差 + 进入页圆角裁切），
            // 圆角取设备屏幕圆角；系统预测性返回由 NavDisplay 自己接管（栈只剩根时放行给系统）。
            NavDisplay(
                navController = nav,
                modifier = Modifier.fillMaxSize(),
                effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
            ) {
                entry<AppNavEntry> { item ->
                    when (val route = item.route) {
                        is AppRoute.Home -> {
                            val pushFromHome: (AppRoute) -> Unit = { next ->
                                homeBarRevealTick += 1
                                pushRoute(next)
                            }
                            HomeTabHost(
                                tabs = tabs,
                                state = tabState,
                                revealTick = homeBarRevealTick,
                                onBottomBarHeightChange = { homeBarOffset = it },
                                onReselect = { index ->
                                    appScope.launch {
                                        when (index) {
                                            0 -> timelineListState.animateScrollToItem(0)
                                            1 -> feedsListState.animateScrollToItem(0)
                                        }
                                    }
                                },
                            ) { index ->
                                when (index) {
                                    0 -> TimelineScreen(
                                        store = container.rssStore,
                                        imageLoader = container.imageLoader,
                                        toast = toast,
                                        listState = timelineListState,
                                        onOpenArticle = { id -> pushFromHome(AppRoute.Article(id)) },
                                        onOpenServerSettings = { pushFromHome(AppRoute.ServerSettings) },
                                        webViewPool = container.articleWebViewPool,
                                    )

                                    1 -> FeedsScreen(
                                        store = container.rssStore,
                                        imageLoader = container.imageLoader,
                                        toast = toast,
                                        listState = feedsListState,
                                        onOpenScopedTimeline = { next -> pushFromHome(next) },
                                        onOpenSearch = { pushFromHome(AppRoute.Search) },
                                        onOpenServerSettings = { pushFromHome(AppRoute.ServerSettings) },
                                        onCreateRuleForFeed = { feedId ->
                                            pushFromHome(AppRoute.RuleEditor(presetFeedId = feedId))
                                        },
                                        onCreateRuleForGroup = { groupName ->
                                            pushFromHome(AppRoute.RuleEditor(presetGroup = groupName))
                                        },
                                        onOpenRules = { pushFromHome(AppRoute.Rules) },
                                    )

                                    else -> SettingsScreen(
                                        store = container.rssStore,
                                        updater = container.appUpdater,
                                        toast = toast,
                                        onOpenServerSettings = { pushFromHome(AppRoute.ServerSettings) },
                                        onOpenReadingSettings = { pushFromHome(AppRoute.ReadingSettings) },
                                        onOpenAiSettings = { pushFromHome(AppRoute.AiSettings) },
                                        onOpenRules = { pushFromHome(AppRoute.Rules) },
                                        onOpenCacheSyncSettings = { pushFromHome(AppRoute.CacheSyncSettings) },
                                        onOpenRetentionSettings = { pushFromHome(AppRoute.RetentionSettings) },
                                        onOpenOpmlSettings = { pushFromHome(AppRoute.OpmlSettings) },
                                        onOpenUpdateSettings = { pushFromHome(AppRoute.UpdateSettings) },
                                    )
                                }
                            }
                        }

                        is AppRoute.ScopedTimeline -> ScopedTimelineScreen(
                            route = route,
                            store = container.rssStore,
                            imageLoader = container.imageLoader,
                            toast = toast,
                            onOpenArticle = { id -> pushRoute(AppRoute.Article(id)) },
                            onCreateRuleForFeed = { feedId ->
                                pushRoute(AppRoute.RuleEditor(presetFeedId = feedId))
                            },
                            onCreateRuleForGroup = { groupName ->
                                pushRoute(AppRoute.RuleEditor(presetGroup = groupName))
                            },
                            onOpenRules = { pushRoute(AppRoute.Rules) },
                            onFeedDeleted = { nav.pop() },
                            webViewPool = container.articleWebViewPool,
                        )

                        is AppRoute.Search -> SearchScreen(
                            store = container.rssStore,
                            imageLoader = container.imageLoader,
                            toast = toast,
                            onOpenArticle = { id -> pushRoute(AppRoute.Article(id)) },
                        )

                        is AppRoute.Article -> ArticleScreen(
                            initialEntryId = route.entryId,
                            store = container.rssStore,
                            imageLoader = container.imageLoader,
                            clipboardHelper = container.clipboardHelper,
                            webViewPool = container.articleWebViewPool,
                            toast = toast,
                            onOpenAiSettings = { pushRoute(AppRoute.AiSettings) },
                            onOpenFeed = { scopedRoute -> pushRoute(scopedRoute) },
                            onCreateRuleForFeed = { feedId ->
                                pushRoute(AppRoute.RuleEditor(presetFeedId = feedId))
                            },
                            onFeedDeleted = { nav.pop() },
                            onRegisterVolumeNav = { handler ->
                                container.volumeNavHandler = handler
                            },
                        )

                        is AppRoute.ServerSettings -> ServerSettingsScreen(
                            store = container.rssStore,
                            toast = toast,
                            onSaved = { nav.pop() },
                        )

                        is AppRoute.ReadingSettings -> ReadingSettingsScreen(
                            store = container.rssStore,
                        )

                        is AppRoute.CacheSyncSettings -> CacheSyncSettingsScreen(
                            store = container.rssStore,
                            toast = toast,
                        )

                        is AppRoute.RetentionSettings -> RetentionSettingsScreen(
                            store = container.rssStore,
                            toast = toast,
                        )

                        is AppRoute.OpmlSettings -> OpmlSettingsScreen(
                            store = container.rssStore,
                            toast = toast,
                        )

                        is AppRoute.UpdateSettings -> UpdateSettingsScreen(
                            store = container.rssStore,
                            updater = container.appUpdater,
                            toast = toast,
                            onSaved = { nav.pop() },
                        )

                        is AppRoute.AiSettings -> AiSettingsScreen(
                            store = container.rssStore,
                            toast = toast,
                            onSaved = { nav.pop() },
                        )

                        is AppRoute.Rules -> RulesScreen(
                            store = container.rssStore,
                            toast = toast,
                            onCreateRule = { pushRoute(AppRoute.RuleEditor(null)) },
                            onEditRule = { id -> pushRoute(AppRoute.RuleEditor(id)) },
                            onOpenHidden = {
                                pushRoute(
                                    AppRoute.ScopedTimeline(
                                        filterWire = "hidden",
                                        title = "规则隐藏",
                                    ),
                                )
                            },
                        )

                        is AppRoute.RuleEditor -> RuleEditorScreen(
                            ruleId = route.ruleId,
                            presetFeedId = route.presetFeedId,
                            presetGroup = route.presetGroup,
                            store = container.rssStore,
                            toast = toast,
                            onDone = { nav.pop() },
                        )
                    }
                }
            }

            val isOnHome = (nav.backStack.lastOrNull() as? AppNavEntry)?.route is AppRoute.Home
            AppToastHost(
                state = toast,
                bottomOffset = if (isOnHome) homeBarOffset else 0.dp,
            )
        }
    }
}
