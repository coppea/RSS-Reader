package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton

@Composable
fun ReadingSettingsScreen(
    store: RssStore,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val defaultFilterOptions = remember { persistentListOf("未读", "全部") }
    val selectedDefaultFilterIdx = if (state.prefs.defaultFilter == EntryFilter.ALL) 1 else 0

    FeatureSettingsScaffold(
        title = "阅读与交互",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(
            header = "列表与交互",
            footer = "所有阅读与交互偏好均即时生效并自动保存在本机。",
        ) {
            MochiListPickerRow(
                title = "默认打开视图",
                options = defaultFilterOptions,
                selectedIndex = selectedDefaultFilterIdx,
                onSelect = { idx ->
                    val target = if (idx == 1) EntryFilter.ALL else EntryFilter.UNREAD
                    store.updatePrefs { it.copy(defaultFilter = target) }
                },
            )
            MochiListRow(
                title = "列表显示缩略图",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.showThumbnails,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(showThumbnails = checked) }
                        },
                    )
                },
            )
            MochiListRow(
                title = "音量键翻页",
                subtitle = "阅读文章时用音量键上下翻屏",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.volumeKeyScroll,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(volumeKeyScroll = checked) }
                        },
                    )
                },
            )
        }

        MochiListSection(
            header = "手势与快捷操作",
            footer = "左滑文章可快捷标读或星标，长按文章可批量标为已读。正文横滑会自动避开系统侧滑返回边缘。",
        ) {
            MochiListRow(
                title = "正文左右滑切篇",
                subtitle = "横滑切换上一篇或下一篇",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.swipeArticleNav,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(swipeArticleNav = checked) }
                        },
                    )
                },
            )
        }
    }
}
