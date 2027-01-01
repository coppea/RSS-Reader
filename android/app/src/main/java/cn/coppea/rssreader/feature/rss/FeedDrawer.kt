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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.MochiCompactSurface
import cn.coppea.rssreader.core.ui.onLongPressOverlay
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.theme.MochiTheme

// 抽屉体量与 Inoreader 对齐：宽约屏宽 78%，导航行 46dp，订阅源头像 26dp，名称 14sp，分组标题 12sp。
private val DrawerWidthFraction = 0.78f
private val DrawerRowHeight = 46.dp
private val DrawerGroupHeight = 34.dp
private val DrawerAvatarSize = 26.dp
private val DrawerRowInset = 8.dp

/**
 * 阅读页左侧抽屉（对标 Inoreader 的导航抽屉）：只做「只读导航」，不做管理。
 *
 * 自上而下：搜索文章 → 所有文章 → 各分组（点击按分组筛选，长按整组标已读）+ 组内订阅源
 * （点击按该源筛选，长按该源标已读）→ 星标文章 → 底部固定的「管理订阅源」「设置」。
 * 选范围后由调用方关闭抽屉并原地刷新时间线（不压新页面）。
 *
 * 遮罩点按 / 系统返回键关闭；面板约屏宽 78%，顶部避状态栏、底部避手势条。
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
                    .fillMaxWidth(DrawerWidthFraction)
                    .background(cs.surface)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Text(
                    text = "订阅源",
                    style = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 2.dp),
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(top = 2.dp, bottom = 6.dp),
                ) {
                    item(key = "drawer-search") {
                        DrawerNavRow(
                            title = "搜索文章",
                            icon = "search",
                            onClick = onOpenSearch,
                        )
                    }

                    item(key = "drawer-all") {
                        DrawerNavRow(
                            title = "所有文章",
                            icon = "newspaper",
                            selected = selectedGroup == null && selectedFeedId == null,
                            unread = totalUnread,
                            onClick = { onSelectScope(null, null) },
                        )
                    }

                    grouped.forEach { (groupName, list) ->
                        item(key = "drawer-group:$groupName") {
                            DrawerGroupRow(
                                title = groupName,
                                unread = list.sumOf { it.unreadCount },
                                selected = selectedGroup == groupName,
                                longPressKey = "drawer-group-$groupName",
                                longPressLabel = "把「$groupName」分组标为已读",
                                onLongPress = { onMarkAllRead(null, groupName) },
                                onClick = { onSelectScope(groupName, null) },
                            )
                        }
                        items(items = list, key = { "drawer-feed-${it.id}" }) { feed ->
                            val feedName = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                            val tone = tones[((feed.id % tones.size).toInt() + tones.size) % tones.size]
                            DrawerFeedRow(
                                title = feedName,
                                initial = feedName.trim().firstOrNull()?.toString() ?: "源",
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

                    item(key = "drawer-starred") {
                        Column {
                            Spacer(Modifier.height(10.dp))
                            DrawerNavRow(
                                title = "星标文章",
                                icon = "star",
                                onClick = onOpenStarred,
                            )
                        }
                    }
                }

                // 底部固定入口：不随列表滚动
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(0.5.dp)
                        .background(cs.onSurface.copy(alpha = 0.10f)),
                )
                Column(modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                    DrawerNavRow(
                        title = "管理订阅源",
                        icon = "rss",
                        onClick = onOpenManageFeeds,
                    )
                    DrawerNavRow(
                        title = "设置",
                        icon = "settings",
                        onClick = onOpenSettings,
                    )
                }
            }
        }
    }
}

/** 顶部一级入口（搜索 / 所有文章 / 星标 / 管理订阅源 / 设置）：左侧线性图标 + 名称 + 可选未读数。 */
@Composable
private fun DrawerNavRow(
    title: String,
    icon: String,
    selected: Boolean = false,
    unread: Int = 0,
    onClick: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val blue = appTone(AppTone.Blue)
    DrawerRowFrame(
        title = title,
        selected = selected,
        unread = unread,
        onClick = onClick,
        leading = {
            Box(modifier = Modifier.size(DrawerAvatarSize), contentAlignment = Alignment.Center) {
                MochiLucideIcon(
                    name = icon,
                    size = 19.dp,
                    tint = if (selected) blue else cs.onSurfaceVariant,
                )
            }
        },
    )
}

/** 组内订阅源行：圆形首字母头像 + 源名（14sp）+ 未读数。 */
@Composable
private fun DrawerFeedRow(
    title: String,
    initial: String,
    tone: Color,
    selected: Boolean,
    unread: Int,
    longPressKey: Any,
    longPressLabel: String,
    onLongPress: () -> Unit,
    onClick: () -> Unit,
) {
    val captionStyle = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp)
    DrawerRowFrame(
        title = title,
        selected = selected,
        unread = unread,
        longPressKey = longPressKey,
        longPressLabel = longPressLabel,
        onLongPress = onLongPress,
        onClick = onClick,
        leading = {
            Box(
                modifier = Modifier
                    .size(DrawerAvatarSize)
                    .clip(CircleShape)
                    .background(tone),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initial,
                    style = captionStyle,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        },
    )
}

/** 分组标题行：小号灰字（12sp）+ 该组未读合计；点选按分组筛选，长按整组标已读。 */
@Composable
private fun DrawerGroupRow(
    title: String,
    unread: Int,
    selected: Boolean,
    longPressKey: Any,
    longPressLabel: String,
    onLongPress: () -> Unit,
    onClick: () -> Unit,
) {
    val cs = MochiTheme.colorScheme
    val blue = appTone(AppTone.Blue)
    val captionStyle = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .onLongPressOverlay(longPressKey) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            },
    ) {
        MochiCompactSurface(
            onClick = onClick,
            shape = RoundedCornerShape(8.dp),
            color = if (selected) softTint(blue) else Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DrawerRowInset)
                .height(DrawerGroupHeight)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(longPressLabel) {
                            onLongPress()
                            true
                        },
                    )
                },
            contentPadding = PaddingValues(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = captionStyle,
                    color = if (selected) blue else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread > 0) {
                    Text(text = "$unread", style = captionStyle, color = blue, maxLines = 1)
                }
            }
        }
    }
}

/**
 * 紧凑行骨架：46dp 高、左右各留 8dp 的高亮背景、名称 14sp、右侧未读数 12sp 蓝色（>0 才显示）。
 * 传了 [onLongPress] 时整行可长按（用于整源标已读），并补读屏自定义操作。
 */
@Composable
private fun DrawerRowFrame(
    title: String,
    selected: Boolean,
    unread: Int,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
    longPressKey: Any? = null,
    longPressLabel: String? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val cs = MochiTheme.colorScheme
    val blue = appTone(AppTone.Blue)
    val titleStyle = MochiTheme.textStyles.body.copy(fontSize = 14.sp, lineHeight = 19.sp)
    val countStyle = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp)

    val rowModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = DrawerRowInset)
        .height(DrawerRowHeight)
        .then(
            if (onLongPress != null && longPressLabel != null) {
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
            },
        )

    val content: @Composable () -> Unit = {
        MochiCompactSurface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = if (selected) softTint(blue) else Color.Transparent,
            contentColor = if (selected) blue else cs.onSurface,
            modifier = rowModifier,
            contentPadding = PaddingValues(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                leading()
                Spacer(Modifier.width(12.dp))
                Text(
                    text = title,
                    style = titleStyle,
                    color = if (selected) blue else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread > 0) {
                    Text(text = "$unread", style = countStyle, color = blue, maxLines = 1)
                }
            }
        }
    }

    if (onLongPress != null && longPressKey != null) {
        val haptic = LocalHapticFeedback.current
        Box(
            modifier = Modifier.onLongPressOverlay(longPressKey) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            },
        ) {
            content()
        }
    } else {
        content()
    }
}
