package cn.coppea.rssreader.feature.rss

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.theme.MochiTheme

/**
 * 阅读页左侧抽屉（对标 Inoreader 的导航抽屉）：只做「只读导航」，不做管理。
 *
 * 自上而下：搜索文章 → 所有文章 → 各分组（点击按分组筛选，长按整组标已读）+ 组内订阅源
 * （点击按该源筛选，长按该源标已读）→ 星标文章 → 底部固定的「管理订阅源」「设置」。
 * 选范围后由调用方关闭抽屉并原地刷新时间线（不压新页面）。
 *
 * 遮罩点按 / 系统返回键关闭；面板约屏宽 82%，顶部避状态栏、底部避手势条。
 */
@Composable
internal fun FeedDrawer(
    visible: Boolean,
    feeds: List<FeedDto>,
    selectedGroup: String?,
    selectedFeedId: Long?,
    onDismiss: () -> Unit,
    onSelectScope: (group: String?, feedId: Long?) -> Unit,
    onMarkAllRead: (feedId: Long?, group: String?) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenStarred: () -> Unit,
    onOpenManageFeeds: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val grouped = remember(feeds) { groupFeedsForDisplay(feeds) }
    val totalUnread = remember(feeds) { feeds.sumOf { it.unreadCount } }

    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)
    val purple = appTone(AppTone.Purple)
    val tones = remember(orange, blue, amber, slate, purple) {
        listOf(orange, blue, amber, slate, purple)
    }

    BackHandler(enabled = visible) { onDismiss() }

    Box(modifier = Modifier.fillMaxSize()) {
        // 半透明遮罩：点按关闭；pointerInput 吃掉触摸，避免穿透到下层列表
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.matchParentSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(cs.scrim.copy(alpha = 0.42f))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            )
        }

        // 抽屉面板：从左侧滑入
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { -it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(200)) { -it } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.82f)
                    .background(cs.surface)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Text(
                    text = "订阅源",
                    style = MochiTheme.textStyles.footnote,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "drawer-search") {
                        MochiListSection {
                            DrawerRow(
                                title = "搜索文章",
                                icon = "search",
                                tone = blue,
                                onClick = onOpenSearch,
                            )
                        }
                    }

                    item(key = "drawer-all") {
                        MochiListSection {
                            DrawerRow(
                                title = "所有文章",
                                icon = "newspaper",
                                tone = orange,
                                selected = selectedGroup == null && selectedFeedId == null,
                                unread = totalUnread,
                                onClick = { onSelectScope(null, null) },
                            )
                        }
                    }

                    grouped.forEach { (groupName, list) ->
                        item(key = "drawer-group:$groupName") {
                            MochiListSection {
                                val groupUnread = list.sumOf { it.unreadCount }
                                DrawerRow(
                                    title = groupName,
                                    icon = "folder",
                                    tone = slate,
                                    selected = selectedGroup == groupName,
                                    unread = groupUnread,
                                    longPressKey = "drawer-group-$groupName",
                                    longPressLabel = "把「$groupName」分组标为已读",
                                    onLongPress = { onMarkAllRead(null, groupName) },
                                    onClick = { onSelectScope(groupName, null) },
                                )
                                list.forEach { feed ->
                                    val feedName = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                                    val tone = tones[((feed.id % tones.size).toInt() + tones.size) % tones.size]
                                    val initial = feedName.trim().firstOrNull()?.toString() ?: "源"
                                    DrawerRow(
                                        title = feedName,
                                        icon = "rss",
                                        initial = initial,
                                        tone = tone,
                                        selected = selectedFeedId == feed.id,
                                        unread = feed.unreadCount,
                                        longPressKey = "drawer-feed-${feed.id}",
                                        longPressLabel = "把「$feedName」标为已读",
                                        onLongPress = { onMarkAllRead(feed.id, null) },
                                        onClick = { onSelectScope(null, feed.id) },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "drawer-starred") {
                        MochiListSection {
                            DrawerRow(
                                title = "星标文章",
                                icon = "star",
                                tone = amber,
                                onClick = onOpenStarred,
                            )
                        }
                    }
                }

                // 底部固定入口：不随列表滚动
                Column(modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)) {
                    MochiListSection {
                        DrawerRow(
                            title = "管理订阅源",
                            icon = "rss",
                            tone = slate,
                            onClick = onOpenManageFeeds,
                        )
                        DrawerRow(
                            title = "设置",
                            icon = "settings",
                            tone = slate,
                            onClick = onOpenSettings,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 抽屉里的一行：左侧 Tile 图标（或首字母），右侧未读数（>0 才显示），选中态高亮。
 * 传了 [onLongPress] 时整行可长按（用于整组/整源标已读），并补读屏自定义操作。
 */
@Composable
private fun DrawerRow(
    title: String,
    icon: String,
    tone: Color,
    selected: Boolean = false,
    unread: Int = 0,
    initial: String? = null,
    longPressKey: Any? = null,
    longPressLabel: String? = null,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val trailing: (@Composable () -> Unit)? = if (unread > 0) {
        { MochiListTrailingValue("$unread") }
    } else {
        null
    }
    val rowModifier = if (onLongPress != null && longPressLabel != null) {
        Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction(longPressLabel) {
                    onLongPress()
                    true
                },
            )
        }
    } else {
        Modifier
    }
    if (onLongPress != null) {
        val haptic = LocalHapticFeedback.current
        Box(
            modifier = Modifier.onLongPressOverlay(longPressKey ?: title) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            },
        ) {
            DrawerRowContent(
                title = title,
                icon = icon,
                tone = tone,
                initial = initial,
                selected = selected,
                trailing = trailing,
                modifier = rowModifier,
                onClick = onClick,
            )
        }
    } else {
        DrawerRowContent(
            title = title,
            icon = icon,
            tone = tone,
            initial = initial,
            selected = selected,
            trailing = trailing,
            modifier = rowModifier,
            onClick = onClick,
        )
    }
}

@Composable
private fun DrawerRowContent(
    title: String,
    icon: String,
    tone: Color,
    initial: String?,
    selected: Boolean,
    trailing: (@Composable () -> Unit)?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    MochiListRow(
        title = title,
        modifier = modifier,
        onClick = onClick,
        trailing = trailing,
        leadingStyle = MochiListLeadingStyle.Tile,
        leading = {
            MochiListIconTile(containerColor = tone) {
                if (initial != null) {
                    Text(
                        text = initial,
                        style = MochiTheme.textStyles.footnote,
                        color = Color.White,
                    )
                } else {
                    MochiLucideIcon(icon, size = 16.dp)
                }
            }
        },
        selected = selected,
    )
}
