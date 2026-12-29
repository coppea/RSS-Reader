package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme

@Composable
fun ReadingSettingsScreen(
    store: RssStore,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val cs = MochiTheme.colorScheme

    val fontLabels = remember { ReaderPrefs.FONT_SIZES.map { "$it pt" }.toImmutableList() }
    val selectedFontIdx = ReaderPrefs.FONT_SIZES.indexOf(state.prefs.fontSizeSp).coerceAtLeast(0)
    val lineHeightLabels = remember { ReaderPrefs.LINE_HEIGHT_LABELS.toImmutableList() }
    val selectedLhIdx = ReaderPrefs.LINE_HEIGHTS.indices
        .minByOrNull { kotlin.math.abs(ReaderPrefs.LINE_HEIGHTS[it] - state.prefs.lineHeight) }
        ?: 1
    val defaultFilterOptions = remember { persistentListOf("未读", "全部") }
    val selectedDefaultFilterIdx = if (state.prefs.defaultFilter == EntryFilter.ALL) 1 else 0
    val swipeLabels = remember { SwipeGestureAction.entries.map { it.label }.toImmutableList() }
    val selectedRightSwipeIdx = SwipeGestureAction.entries.indexOf(state.prefs.rightSwipeAction).coerceAtLeast(0)
    val selectedLeftSwipeIdx = SwipeGestureAction.entries.indexOf(state.prefs.leftSwipeAction).coerceAtLeast(0)

    FeatureSettingsScaffold(
        title = "阅读与外观",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(header = "排版预览") {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "好的阅读体验应当安静、清晰且专注",
                    style = MochiTheme.textStyles.body.copy(
                        fontSize = (state.prefs.fontSizeSp + 2).sp,
                        lineHeight = ((state.prefs.fontSizeSp + 2) * 1.35f).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = cs.onSurface,
                )
                Text(
                    text = "调整下方字号与行距时，这段文字会实时更新。A calm typography makes long-form reading effortless across light and dark screens.",
                    style = MochiTheme.textStyles.body.copy(
                        fontSize = state.prefs.fontSizeSp.sp,
                        lineHeight = (state.prefs.fontSizeSp * state.prefs.lineHeight).sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    color = cs.onSurfaceVariant,
                )
            }
        }

        MochiListSection(header = "正文排版") {
            MochiListPickerRow(
                title = "正文字号",
                options = fontLabels,
                selectedIndex = selectedFontIdx,
                onSelect = { idx ->
                    val sp = ReaderPrefs.FONT_SIZES.getOrElse(idx) { 16 }
                    store.updatePrefs { it.copy(fontSizeSp = sp) }
                },
            )
            MochiListPickerRow(
                title = "正文行距",
                options = lineHeightLabels,
                selectedIndex = selectedLhIdx,
                onSelect = { idx ->
                    val lh = ReaderPrefs.LINE_HEIGHTS.getOrElse(idx) { 1.75f }
                    store.updatePrefs { it.copy(lineHeight = lh) }
                },
            )
        }

        MochiListSection(
            header = "列表与交互",
            footer = "所有阅读与外观偏好均即时生效并自动保存在本机。",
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
            footer = "右滑与左滑均可直接触发快捷动作，长按文章可批量标为已读。正文横滑会自动避开系统侧滑返回边缘。",
        ) {
            MochiListPickerRow(
                title = "列表右滑动作",
                options = swipeLabels,
                selectedIndex = selectedRightSwipeIdx,
                onSelect = { idx ->
                    val action = SwipeGestureAction.entries.getOrElse(idx) { SwipeGestureAction.TOGGLE_READ }
                    store.updatePrefs { it.copy(rightSwipeAction = action) }
                },
            )
            MochiListPickerRow(
                title = "列表左滑动作",
                options = swipeLabels,
                selectedIndex = selectedLeftSwipeIdx,
                onSelect = { idx ->
                    val action = SwipeGestureAction.entries.getOrElse(idx) { SwipeGestureAction.TOGGLE_STAR }
                    store.updatePrefs { it.copy(leftSwipeAction = action) }
                },
            )
            MochiListRow(
                title = "滚动自动标已读",
                subtitle = "文章完全滑出屏幕顶部后自动标为已读",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.markReadOnScroll,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(markReadOnScroll = checked) }
                        },
                    )
                },
            )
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

        MochiListSection(
            header = "浏览器与外链",
            footer = "Chrome Custom Tabs 可复用系统浏览器登录态，无兼容浏览器时会自动回退到外部浏览器。",
        ) {
            MochiListRow(
                title = "外链使用内置浏览器",
                subtitle = "点击正文内链接时通过 Custom Tabs 打开",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.useCustomTabsForLinks,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(useCustomTabsForLinks = checked) }
                        },
                    )
                },
            )
            MochiListRow(
                title = "「原页」直接用内置浏览器",
                subtitle = "关闭时在文章内嵌 WebView 中加载原页",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.originalPageInCustomTabs,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(originalPageInCustomTabs = checked) }
                        },
                    )
                },
            )
        }
    }
}
