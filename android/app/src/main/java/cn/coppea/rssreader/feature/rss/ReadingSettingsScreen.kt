package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixPickerRow
import kotlinx.collections.immutable.persistentListOf
import top.yukonga.miuix.kmp.basic.Switch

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
        navigationIcon = { MiuixBackButton(history = backTitle) },
    ) {
        MiuixListSection(
            header = "列表与交互",
            footer = "所有阅读与交互偏好均即时生效并自动保存在本机。",
        ) {
            MiuixPickerRow(
                title = "默认打开视图",
                options = defaultFilterOptions,
                selectedIndex = selectedDefaultFilterIdx,
                onSelect = { idx ->
                    val target = if (idx == 1) EntryFilter.ALL else EntryFilter.UNREAD
                    store.updatePrefs { it.copy(defaultFilter = target) }
                },
            )
            MiuixListRow(
                title = "列表显示缩略图",
                trailing = {
                    Switch(
                        checked = state.prefs.showThumbnails,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(showThumbnails = checked) }
                        },
                    )
                },
            )
            MiuixListRow(
                title = "音量键上下切换",
                subtitle = "阅读时按音量上键切换上一篇，音量下键切换下一篇",
                trailing = {
                    Switch(
                        checked = state.prefs.volumeKeySwitch,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(volumeKeySwitch = checked) }
                        },
                    )
                },
            )
        }
    }
}
