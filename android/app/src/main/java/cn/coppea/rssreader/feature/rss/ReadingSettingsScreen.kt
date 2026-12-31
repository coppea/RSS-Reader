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
    val capsuleToneOptions = remember { persistentListOf("浅灰", "近白") }
    val selectedCapsuleToneIdx = ReaderPrefs.CAPSULE_TONES.indexOf(state.prefs.capsuleTone).coerceAtLeast(0)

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
                title = "音量键上下切换",
                subtitle = "阅读时按音量上键切换上一篇，音量下键切换下一篇",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.volumeKeySwitch,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(volumeKeySwitch = checked) }
                        },
                    )
                },
            )
            MochiListPickerRow(
                title = "阅读页胶囊底色",
                options = capsuleToneOptions,
                selectedIndex = selectedCapsuleToneIdx,
                onSelect = { idx ->
                    store.updatePrefs { it.copy(capsuleTone = ReaderPrefs.CAPSULE_TONES.getOrElse(idx) { "high" }) }
                },
            )
        }
    }
}
