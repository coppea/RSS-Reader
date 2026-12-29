package cn.coppea.rssreader

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.RssTheme
import cn.coppea.rssreader.feature.rss.ArticleScreen
import cn.coppea.rssreader.feature.rss.FeedsScreen
import cn.coppea.rssreader.feature.rss.SettingsScreen
import cn.coppea.rssreader.feature.rss.TimelineScreen
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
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

        val backTitle: (String) -> String = { route ->
            when (nav.decodeRoute(route)) {
                is AppRoute.Timeline -> "阅读"
                is AppRoute.Feeds -> "订阅源"
                is AppRoute.Article -> "正文"
                is AppRoute.Settings -> "设置"
                else -> "返回"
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
                    )
                }

                entry<AppRoute.Settings> {
                    SettingsScreen(
                        store = container.rssStore,
                        updater = container.appUpdater,
                        toast = toast,
                        backTitle = backTitle,
                        onSaved = { nav.pop() },
                    )
                }
            }

            MochiToastHost(toast)
        }
    }
}
