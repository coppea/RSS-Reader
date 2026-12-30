package cn.coppea.rssreader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.RssTheme
import cn.coppea.rssreader.feature.rss.AiSettingsScreen
import cn.coppea.rssreader.feature.rss.ArticleScreen
import cn.coppea.rssreader.feature.rss.DataSettingsScreen
import cn.coppea.rssreader.feature.rss.FeedEditorSheet
import cn.coppea.rssreader.feature.rss.FeedsScreen
import cn.coppea.rssreader.feature.rss.ReadingSettingsScreen
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.RuleEditorScreen
import cn.coppea.rssreader.feature.rss.RulesScreen
import cn.coppea.rssreader.feature.rss.ScopedTimelineScreen
import cn.coppea.rssreader.feature.rss.ServerSettingsScreen
import cn.coppea.rssreader.feature.rss.SettingsScreen
import cn.coppea.rssreader.feature.rss.ShareIntakeSheet
import cn.coppea.rssreader.feature.rss.TimelineScreen
import cn.coppea.rssreader.feature.rss.UpdateSettingsScreen
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.navigation.MochiTabScaffold
import ui.feice.mochi.navigation.rememberMochiTabScaffoldState
import ui.feice.mochi.navigation.typed.MochiTypedNavHost
import ui.feice.mochi.navigation.typed.rememberMochiTypedNavigator

@Composable
fun RssReaderApp(container: AppContainer) {
    RssTheme {
        val nav = rememberMochiTypedNavigator(AppRoute.Home)
        val tabState = rememberMochiTabScaffoldState()
        val toast = rememberMochiToastState()
        val rssState by container.rssStore.state.collectAsState()
        val intakeSheet = rememberSaveableMochiSheetState()
        val shareSheet = rememberSaveableMochiSheetState()
        var sharedUrl by remember { mutableStateOf("") }
        var sharedTitle by remember { mutableStateOf("") }

        val backTitle: (String) -> String = { route ->
            when (val decoded = nav.decodeRoute(route)) {
                is AppRoute.Home -> when (tabState.selectedIndex) {
                    1 -> "订阅"
                    2 -> "设置"
                    else -> "阅读"
                }
                is AppRoute.ScopedTimeline -> decoded.title
                is AppRoute.Article -> "正文"
                is AppRoute.ServerSettings -> "服务器与连接"
                is AppRoute.ReadingSettings -> "阅读与交互"
                is AppRoute.DataSettings -> "数据与存储"
                is AppRoute.UpdateSettings -> "版本与更新"
                is AppRoute.AiSettings -> "AI 总结与翻译"
                is AppRoute.Rules -> "内容规则"
                is AppRoute.RuleEditor -> if (decoded.ruleId == null) "新建规则" else "编辑规则"
                else -> "返回"
            }
        }

        val unreadBadge = remember(rssState.config.isReady, rssState.unreadTotal) {
            when {
                !rssState.config.isReady || rssState.unreadTotal <= 0 -> null
                rssState.unreadTotal > 99 -> "99+"
                else -> "${rssState.unreadTotal}"
            }
        }

        val hasFeedError = remember(rssState.feeds) {
            rssState.feeds.any { !it.lastError.isNullOrBlank() }
        }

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

        LaunchedEffect(container) {
            container.sharedEvents.collect { event ->
                if (event == null) return@collect
                container.consumeSharedText(event.id)
                if (!container.rssStore.state.value.config.isReady) {
                    toast.show("请先配置服务器与 Token")
                    nav.push(AppRoute.ServerSettings)
                    return@collect
                }
                sharedUrl = event.url
                sharedTitle = RssFormatters.extractSharedTitle(event.rawText, event.url).orEmpty()
                intakeSheet.show()
            }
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
                    MochiTabScaffold(
                        items = tabs,
                        state = tabState,
                    ) { index ->
                        when (index) {
                            0 -> TimelineScreen(
                                store = container.rssStore,
                                imageLoader = container.imageLoader,
                                toast = toast,
                                onOpenArticle = { id -> nav.push(AppRoute.Article(id)) },
                                onOpenServerSettings = { nav.push(AppRoute.ServerSettings) },
                            )

                            1 -> FeedsScreen(
                                store = container.rssStore,
                                toast = toast,
                                onOpenScopedTimeline = { route -> nav.push(route) },
                                onOpenServerSettings = { nav.push(AppRoute.ServerSettings) },
                                onCreateRuleForFeed = { feedId ->
                                    nav.push(AppRoute.RuleEditor(presetFeedId = feedId))
                                },
                                onCreateRuleForGroup = { groupName ->
                                    nav.push(AppRoute.RuleEditor(presetGroup = groupName))
                                },
                                onOpenRules = { nav.push(AppRoute.Rules) },
                            )

                            else -> SettingsScreen(
                                store = container.rssStore,
                                updater = container.appUpdater,
                                toast = toast,
                                onOpenServerSettings = { nav.push(AppRoute.ServerSettings) },
                                onOpenReadingSettings = { nav.push(AppRoute.ReadingSettings) },
                                onOpenAiSettings = { nav.push(AppRoute.AiSettings) },
                                onOpenRules = { nav.push(AppRoute.Rules) },
                                onOpenDataSettings = { nav.push(AppRoute.DataSettings) },
                                onOpenUpdateSettings = { nav.push(AppRoute.UpdateSettings) },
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
                        onRegisterVolumeScroll = { handler ->
                            container.volumeScrollHandler = handler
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

                entry<AppRoute.DataSettings> {
                    DataSettingsScreen(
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

            ShareIntakeSheet(
                state = intakeSheet,
                url = sharedUrl,
                initialTitle = sharedTitle,
                store = container.rssStore,
                toast = toast,
                onSwitchToFeed = { targetUrl ->
                    sharedUrl = targetUrl
                    shareSheet.show()
                },
                onOpenArticle = { entryId ->
                    nav.push(AppRoute.Article(entryId))
                },
                onDone = {
                    sharedUrl = ""
                    sharedTitle = ""
                },
            )

            FeedEditorSheet(
                state = shareSheet,
                editingFeed = null,
                initialUrl = sharedUrl,
                store = container.rssStore,
                toast = toast,
                onDone = {
                    sharedUrl = ""
                    sharedTitle = ""
                },
            )

            MochiToastHost(toast)
        }
    }
}
