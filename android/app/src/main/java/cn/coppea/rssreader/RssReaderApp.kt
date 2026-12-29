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
import cn.coppea.rssreader.feature.rss.FeedEditorSheet
import cn.coppea.rssreader.feature.rss.FeedsScreen
import cn.coppea.rssreader.feature.rss.RulesScreen
import cn.coppea.rssreader.feature.rss.SettingsScreen
import cn.coppea.rssreader.feature.rss.TimelineScreen
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiCompactTitleScaffold
import ui.feice.mochi.navigation.typed.MochiTypedNavHost
import ui.feice.mochi.navigation.typed.rememberMochiTypedNavigator

@Composable
fun RssReaderApp(container: AppContainer) {
    RssTheme {
        val nav = rememberMochiTypedNavigator(AppRoute.Timeline)
        val toast = rememberMochiToastState()
        val rssState by container.rssStore.state.collectAsState()
        val shareSheet = rememberSaveableMochiSheetState()
        var sharedUrl by remember { mutableStateOf("") }

        val backTitle: (String) -> String = { route ->
            when (nav.decodeRoute(route)) {
                is AppRoute.Timeline -> "阅读"
                is AppRoute.Feeds -> "订阅源"
                is AppRoute.Article -> "正文"
                is AppRoute.Settings -> "设置"
                is AppRoute.AiSettings -> "AI 配置"
                is AppRoute.Rules -> "内容规则"
                else -> "返回"
            }
        }

        LaunchedEffect(container) {
            container.sharedEvents.collect { event ->
                if (event == null) return@collect
                container.consumeSharedText(event.id)
                if (!rssState.config.isReady) {
                    toast.show("请先配置服务器与 Token")
                    nav.push(AppRoute.Settings)
                    return@collect
                }
                sharedUrl = event.url
                shareSheet.show()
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
                entry<AppRoute.Timeline> {
                    TimelineScreen(
                        store = container.rssStore,
                        imageLoader = container.imageLoader,
                        toast = toast,
                        onOpenFeeds = { nav.push(AppRoute.Feeds) },
                        onOpenArticle = { id -> nav.push(AppRoute.Article(id)) },
                        onOpenSettings = { nav.push(AppRoute.Settings) },
                    )
                }

                entry<AppRoute.Feeds> {
                    FeedsScreen(
                        store = container.rssStore,
                        toast = toast,
                        backTitle = backTitle,
                        onSelectDone = { nav.pop() },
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
                        onRegisterVolumeScroll = { handler ->
                            container.volumeScrollHandler = handler
                        },
                    )
                }

                entry<AppRoute.Settings> {
                    SettingsScreen(
                        store = container.rssStore,
                        updater = container.appUpdater,
                        toast = toast,
                        backTitle = backTitle,
                        onOpenAiSettings = { nav.push(AppRoute.AiSettings) },
                        onOpenRules = { nav.push(AppRoute.Rules) },
                        onSaved = { nav.pop() },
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
                    )
                }
            }

            FeedEditorSheet(
                state = shareSheet,
                editingFeed = null,
                initialUrl = sharedUrl,
                store = container.rssStore,
                toast = toast,
                onDone = { sharedUrl = "" },
            )

            MochiToastHost(toast)
        }
    }
}
