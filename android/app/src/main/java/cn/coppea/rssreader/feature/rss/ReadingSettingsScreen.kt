package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixPickerRow
import cn.coppea.rssreader.core.ui.MiuixSegmentedRow
import cn.coppea.rssreader.core.ui.MiuixSwitchRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun ReadingSettingsScreen(
    store: RssStore,
) {
    val initialPrefs = remember(store) { store.state.value.prefs }
    val prefs by remember(store) {
        store.state.map { it.prefs }.distinctUntilChanged()
    }.collectAsState(initial = initialPrefs)

    val defaultFilterOptions = remember { persistentListOf("未读", "全部") }
    val selectedDefaultFilterIdx = if (prefs.defaultFilter == EntryFilter.ALL) 1 else 0
    val selectedFontSizeIdx = (prefs.articleFontSizeSp - ReaderPrefs.MIN_ARTICLE_FONT_SIZE_SP)
        .coerceIn(0, ReaderPrefs.FONT_SIZE_OPTIONS.lastIndex)
    val selectedLineHeightIdx = ReaderPrefs.lineHeightIndex(prefs.articleLineHeight)

    FeatureSettingsScaffold(
        title = "阅读与交互",
        navigationIcon = { MiuixBackButton() },
    ) {
        MiuixListSection(
            header = "正文排版",
            footer = "字号与行距也可在阅读页右上角菜单「排版外观」中即时调整。",
        ) {
            MiuixPickerRow(
                title = "正文字号",
                options = ReaderPrefs.FONT_SIZE_LABELS,
                selectedIndex = selectedFontSizeIdx,
                onSelect = { idx ->
                    val next = ReaderPrefs.FONT_SIZE_OPTIONS.getOrElse(idx) { ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP }
                    store.updatePrefs { it.copy(articleFontSizeSp = next) }
                },
            )
            MiuixSegmentedRow(
                title = "正文行距",
                options = ReaderPrefs.LINE_HEIGHT_LABELS,
                selectedIndex = selectedLineHeightIdx,
                onSelect = { idx ->
                    val next = ReaderPrefs.LINE_HEIGHT_OPTIONS.getOrElse(idx) { ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT }
                    store.updatePrefs { it.copy(articleLineHeight = next) }
                },
            )
        }
        MiuixListSection(
            header = "列表与交互",
            footer = "所有阅读与交互偏好均即时生效并自动保存在本机。",
        ) {
            MiuixSegmentedRow(
                title = "默认打开视图",
                options = defaultFilterOptions,
                selectedIndex = selectedDefaultFilterIdx,
                onSelect = { idx ->
                    val target = if (idx == 1) EntryFilter.ALL else EntryFilter.UNREAD
                    store.updatePrefs { it.copy(defaultFilter = target) }
                },
            )
            MiuixSwitchRow(
                title = "列表显示缩略图",
                checked = prefs.showThumbnails,
                onCheckedChange = { checked ->
                    store.updatePrefs { it.copy(showThumbnails = checked) }
                },
            )
            MiuixSwitchRow(
                title = "音量键上下切换",
                subtitle = "阅读时按音量上键切换上一篇，音量下键切换下一篇",
                checked = prefs.volumeKeySwitch,
                onCheckedChange = { checked ->
                    store.updatePrefs { it.copy(volumeKeySwitch = checked) }
                },
            )
        }
    }
}
