package cn.coppea.rssreader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.RssTheme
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
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.navigation.rememberMochiTabScaffoldState
import ui.feice.mochi.navigation.typed.MochiTypedNavHost
import ui.feice.mochi.navigation.typed.rememberMochiTypedNavigator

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
        val nav = rememberMochiTypedNavigator(AppRoute.Home)
        val tabState = rememberMochiTabScaffoldState()
        val toast = rememberMochiToastState()
        val chromeFlow = remember(container.rssStore) {
            container.rssStore.state
                .map(::homeTabChromeFor)
                .distinctUntilChanged()
        }
        // StateFlow 订阅后会立即发出当前值，初值用空壳即可，避免在组合期直接读 .value
        val chrome by chromeFlow.collectAsState(initial = HomeTabChrome())
        val appScope = rememberCoroutineScope()
        val timelineListState = rememberLazyListState()
        val feedsListState = rememberLazyListState()
        var homeBarRevealTick by remember { mutableIntStateOf(0) }

        val backTitle: (String) -> String = { route ->
            when (val decoded = nav.decodeRoute(route)) {
                is AppRoute.Home -> when (tabState.selectedIndex) {
                    1 -> "订阅"
                    2 -> "设置"
                    else -> "阅读"
                }
                is AppRoute.ScopedTimeline -> decoded.title
                is AppRoute.Search -> "搜索文章"
                is AppRoute.Article -> "正文"
                is AppRoute.ServerSettings -> "服务器连接"
                is AppRoute.ReadingSettings -> "阅读与交互"
                is AppRoute.CacheSyncSettings -> "离线缓存与同步"
                is AppRoute.RetentionSettings -> "文章留存与清理"
                is AppRoute.OpmlSettings -> "OPML 订阅迁移"
                is AppRoute.UpdateSettings -> "版本与更新"
                is AppRoute.AiSettings -> "AI 总结与翻译"
                is AppRoute.Rules -> "内容规则"
                is AppRoute.RuleEditor -> if (decoded.ruleId == null) "新建规则" else "编辑规则"
                else -> "返回"
            }
        }

        val unreadBadge = chrome.unreadBadge
        val hasFeedError = chrome.hasFeedError

        val tabs = remember(unreadBadge, hasFeedError) {
            persistentListOf(
                MochiTabItem(
                    label = "阅读",
                    selectedIcon = { tint ->
                        MochiLucideIcon("newspaper", tint = tint, style = MochiIconStyle.Filled)
                    },
                    badge = unreadBadge,
                ) { tint ->
                    MochiLucideIcon("newspaper", tint = tint)
                },
                MochiTabItem(
                    label = "订阅",
                    selectedIcon = { tint ->
                        MochiLucideIcon("rss", tint = tint, style = MochiIconStyle.Filled)
                    },
                    badge = if (hasFeedError) "" else null,
                ) { tint ->
                    MochiLucideIcon("rss", tint = tint)
                },
                MochiTabItem(
                    label = "设置",
                    selectedIcon = { tint ->
                        MochiLucideIcon("settings", tint = tint, style = MochiIconStyle.Filled)
                    },
                ) { tint ->
                    MochiLucideIcon("settings", tint = tint)
                },
            )
        }

        ProvideMochiOverscroll {
            MochiTypedNavHost(
                navigator = nav,
                modifier = Modifier.fillMaxSize(),
                fallback = {
                    MochiCompactTitleScaffold(
                        title = "页面不可用",
                        navigationIcon = { MochiBackButton(history = backTitle) },
                    ) {
                        MochiListSection {
                            MochiListRow(title = "未找到对应页面")
                        }
                    }
                },
            ) {
                entry<AppRoute.Home> {
                    val pushFromHome: (AppRoute) -> Unit = { route ->
                        homeBarRevealTick += 1
                        nav.push(route)
                    }
                    MochiHomeTabHost(
                        tabs = tabs,
                        state = tabState,
                        revealTick = homeBarRevealTick,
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
                                onOpenSearch = { pushFromHome(AppRoute.Search) },
                                onOpenStarred = {
                                    pushFromHome(AppRoute.ScopedTimeline(filterWire = "starred", title = "星标文章"))
                                },
                                onOpenManageFeeds = { tabState.select(1) },
                                onOpenSettings = { tabState.select(2) },
                            )

                            1 -> FeedsScreen(
                                store = container.rssStore,
                                toast = toast,
                                listState = feedsListState,
                                onOpenScopedTimeline = { route -> pushFromHome(route) },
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

                entry<AppRoute.ScopedTimeline> { route ->
                    ScopedTimelineScreen(
                        route = route,
                        store = container.rssStore,
                        imageLoader = container.imageLoader,
                        toast = toast,
                        backTitle = backTitle,
                        onOpenArticle = { id -> nav.push(AppRoute.Article(id)) },
                        onCreateRuleForFeed = { feedId ->
                            nav.push(AppRoute.RuleEditor(presetFeedId = feedId))
                        },
                        onCreateRuleForGroup = { groupName ->
                            nav.push(AppRoute.RuleEditor(presetGroup = groupName))
                        },
                        onOpenRules = { nav.push(AppRoute.Rules) },
                        onFeedDeleted = { nav.pop() },
                    )
                }

                entry<AppRoute.Search> {
                    SearchScreen(
                        store = container.rssStore,
                        imageLoader = container.imageLoader,
                        toast = toast,
                        backTitle = backTitle,
                        onOpenArticle = { id -> nav.push(AppRoute.Article(id)) },
                    )
                }

                entry<AppRoute.Article> { route ->
                    ArticleScreen(
                        initialEntryId = route.entryId,
                        store = container.rssStore,
                        imageLoader = container.imageLoader,
                        clipboardHelper = container.clipboardHelper,
                        toast = toast,
                        backTitle = backTitle,
                        onOpenAiSettings = { nav.push(AppRoute.AiSettings) },
                        onOpenFeed = { scopedRoute -> nav.push(scopedRoute) },
                        onCreateRuleForFeed = { feedId ->
                            nav.push(AppRoute.RuleEditor(presetFeedId = feedId))
                        },
                        onFeedDeleted = { nav.pop() },
                        onRegisterVolumeNav = { handler ->
                            container.volumeNavHandler = handler
                        },
                    )
                }

                entry<AppRoute.ServerSettings> {
                    ServerSettingsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                        onSaved = { nav.pop() },
                    )
                }

                entry<AppRoute.ReadingSettings> {
                    ReadingSettingsScreen(
                        store = container.rssStore,
                        backTitle = backTitle,
                    )
                }

                entry<AppRoute.CacheSyncSettings> {
                    CacheSyncSettingsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                    )
                }

                entry<AppRoute.RetentionSettings> {
                    RetentionSettingsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                    )
                }

                entry<AppRoute.OpmlSettings> {
                    OpmlSettingsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                    )
                }

                entry<AppRoute.UpdateSettings> {
                    UpdateSettingsScreen(
                        store = container.rssStore,
                        updater = container.appUpdater,
                        toast = toast,
                        backTitle = backTitle,
                    )
                }

                entry<AppRoute.AiSettings> {
                    AiSettingsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                        onSaved = { nav.pop() },
                    )
                }

                entry<AppRoute.Rules> {
                    RulesScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                        onCreateRule = { nav.push(AppRoute.RuleEditor(null)) },
                        onEditRule = { id -> nav.push(AppRoute.RuleEditor(id)) },
                        onOpenHidden = {
                            nav.push(
                                AppRoute.ScopedTimeline(
                                    filterWire = "hidden",
                                    title = "规则隐藏",
                                ),
                            )
                        },
                    )
                }

                entry<AppRoute.RuleEditor> { route ->
                    RuleEditorScreen(
                        ruleId = route.ruleId,
                        presetFeedId = route.presetFeedId,
                        presetGroup = route.presetGroup,
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                        onDone = { nav.pop() },
                    )
                }
            }

            MochiToastHost(toast)
        }
    }
}
