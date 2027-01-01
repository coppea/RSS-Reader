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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

// 抽屉向 mochi 卡片体系靠拢、但整体比设置页小一档：
// 宽 80%，卡片圆角 18dp，行高 48dp，行标题 13sp，分组小标题 12.5sp 半粗，彩色图标块 24dp。
private val DrawerWidthFraction = 0.80f
private val DrawerPanelCorner = 26.dp
private val DrawerCardCorner = 18.dp
private val DrawerCardPadding = 4.dp
private val DrawerRowCorner = 13.dp
private val DrawerRowHeight = 48.dp
private val DrawerRowHPadding = 8.dp
private val DrawerGroupHeight = 34.dp
private val DrawerTileSize = 24.dp
private val DrawerTileCorner = 7.dp
private val DrawerTileGap = 11.dp
private val DrawerTileIconSize = 13.dp
private val DrawerEdgeInset = 12.dp

/**
 * 阅读页左侧抽屉（对标 Inoreader 的导航抽屉）：只做「只读导航」，不做管理。
 *
 * 视觉沿用 App 的 mochi 卡片语言（分组小标题 + 白卡片 + 彩色圆角图标块 + 行间分隔线），
 * 但整体比设置页小一档：行高 48dp、标题 13sp、分组小标题 12.5sp 半粗、图标块 24dp。
 * 面板宽 80%、右缘 26dp 连续圆角（左缘贴边），底色用页面底色，让内部白卡片显出来。
 *
 * 自上而下：搜索文章 / 所有文章 → 各分组（组标题可点选分组、长按整组标已读）与组内订阅源
 * （点击按该源筛选，长按该源标已读）→ 底部固定的「星标文章 / 管理订阅源 / 设置」。
 * 选范围后由调用方关闭抽屉并原地刷新时间线（不压新页面）。
 *
 * 遮罩点按 / 系统返回键关闭；顶部避状态栏、底部避手势条。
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

    val pageBg = MochiDefaults.groupedBackground()
    val cardBg = MochiDefaults.groupedContainer()
    val dividerColor = cs.outlineVariant.copy(alpha = 0.6f)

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

        // 抽屉面板：从左侧滑入；左缘贴边（左圆角移到屏外），右缘保留 26dp 连续圆角
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { -it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(200)) { -it } + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(DrawerWidthFraction),
            ) {
                val edge = DrawerPanelCorner
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .layout { measurable, constraints ->
                            // 面板比抽屉可视宽度多出 edge，整体左移 edge：左侧两角圆角落到屏外，
                            // 右侧保留 26dp 连续圆角；对父级仍报告抽屉宽度（80% 屏宽）
                            val edgePx = edge.roundToPx()
                            val panelWidth = constraints.maxWidth + edgePx
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = panelWidth, maxWidth = panelWidth),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.place(-edgePx, 0)
                            }
                        }
                        .clip(MochiRoundedRectangle(DrawerPanelCorner))
                        .background(pageBg),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            // 面板左移了 edge，内容补回同样的左内边距，视觉上才回到屏幕左侧
                            .padding(start = edge),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 22.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                text = "订阅源",
                                style = MochiTheme.textStyles.footnote.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.3.sp,
                                ),
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            if (totalUnread > 0) {
                                Text(
                                    text = "$totalUnread 未读",
                                    style = MochiTheme.textStyles.footnote.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(
                                start = DrawerEdgeInset,
                                end = DrawerEdgeInset,
                                bottom = 8.dp,
                            ),
                        ) {
                            item(key = "drawer-top-card") {
                                DrawerCard(cardBg) {
                                    DrawerRow(
                                        title = "搜索文章",
                                        icon = "search",
                                        tileColor = blue,
                                        onClick = onOpenSearch,
                                    )
                                    DrawerDivider(dividerColor)
                                    DrawerRow(
                                        title = "所有文章",
                                        icon = "newspaper",
                                        tileColor = orange,
                                        selected = selectedGroup == null && selectedFeedId == null,
                                        unread = totalUnread,
                                        onClick = { onSelectScope(null, null) },
                                    )
                                }
                            }

                            grouped.forEach { (groupName, list) ->
                                item(key = "drawer-group:$groupName") {
                                    DrawerGroupHeader(
                                        title = groupName,
                                        unread = list.sumOf { it.unreadCount },
                                        selected = selectedGroup == groupName,
                                        longPressKey = "drawer-group-$groupName",
                                        longPressLabel = "把「$groupName」分组标为已读",
                                        onLongPress = { onMarkAllRead(null, groupName) },
                                        onClick = { onSelectScope(groupName, null) },
                                    )
                                }
                                item(key = "drawer-group-feeds:$groupName") {
                                    DrawerCard(cardBg) {
                                        list.forEachIndexed { index, feed ->
                                            val feedName = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
                                            val tone = tones[((feed.id % tones.size).toInt() + tones.size) % tones.size]
                                            val selected = selectedFeedId == feed.id
                                            val prevSelected = index > 0 && selectedFeedId == list[index - 1].id
                                            if (index > 0 && !selected && !prevSelected) {
                                                DrawerDivider(dividerColor)
                                            }
                                            DrawerRow(
                                                title = feedName,
                                                initial = feedName.trim().firstOrNull()?.toString() ?: "源",
                                                tileColor = tone,
                                                selected = selected,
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
                        }

                        // 底部固定入口：不随列表滚动
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = DrawerEdgeInset, end = DrawerEdgeInset, bottom = 30.dp),
                        ) {
                            DrawerCard(cardBg) {
                                DrawerRow(
                                    title = "星标文章",
                                    icon = "star",
                                    tileColor = amber,
                                    onClick = onOpenStarred,
                                )
                                DrawerDivider(dividerColor)
                                DrawerRow(
                                    title = "管理订阅源",
                                    icon = "rss",
                                    tileColor = orange,
                                    onClick = onOpenManageFeeds,
                                )
                                DrawerDivider(dividerColor)
                                DrawerRow(
                                    title = "设置",
                                    icon = "settings",
                                    tileColor = slate,
                                    onClick = onOpenSettings,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 一张白卡片：18dp 圆角、4dp 内边距，对齐 mochi 卡片（只是小一档）。 */
@Composable
private fun DrawerCard(
    background: Color,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MochiRoundedRectangle(DrawerCardCorner))
            .background(background)
            .padding(DrawerCardPadding),
    ) {
        content()
    }
}

/** 行间分隔线：从文字起点（8dp 行内边距 + 24dp 图标块 + 11dp 间距）到行尾，0.5dp。 */
@Composable
private fun DrawerDivider(color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DrawerRowHPadding + DrawerTileSize + DrawerTileGap, end = DrawerRowHPadding)
            .height(0.5.dp)
            .background(color),
    )
}

/**
 * 卡片内一行：48dp 高、13dp 圆角高亮底、24dp 彩色圆角图标块（白色线条图标或白首字母）、
 * 标题 13sp、行尾未读数 12sp 蓝（>0 才显示）。传了 [onLongPress] 时整行可长按（整源标已读）。
 */
@Composable
private fun DrawerRow(
    title: String,
    tileColor: Color,
    onClick: () -> Unit,
    icon: String? = null,
    initial: String? = null,
    selected: Boolean = false,
    unread: Int = 0,
    longPressKey: Any? = null,
    longPressLabel: String? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val cs = MochiTheme.colorScheme
    val blue = appTone(AppTone.Blue)
    val titleStyle = MochiTheme.textStyles.body.copy(fontSize = 13.sp, lineHeight = 18.sp)
    val countStyle = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val initialStyle = countStyle.copy(fontWeight = FontWeight.SemiBold)

    val rowModifier = Modifier
        .fillMaxWidth()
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
            shape = MochiRoundedRectangle(DrawerRowCorner),
            color = if (selected) softTint(blue) else Color.Transparent,
            contentColor = if (selected) blue else cs.onSurface,
            modifier = rowModifier,
            contentPadding = PaddingValues(horizontal = DrawerRowHPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(DrawerTileSize)
                        .clip(MochiRoundedRectangle(DrawerTileCorner))
                        .background(tileColor),
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon != null) {
                        MochiLucideIcon(name = icon, size = DrawerTileIconSize, tint = Color.White)
                    } else {
                        Text(
                            text = initial ?: "",
                            style = initialStyle,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(DrawerTileGap))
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

/** 分组小标题行：12.5sp 半粗灰字（对齐 mochi section 小标题，只是更小）+ 该组未读合计；点选分组、长按整组标已读。 */
@Composable
private fun DrawerGroupHeader(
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
    val labelStyle = MochiTheme.textStyles.footnote.copy(
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.3.sp,
    )
    val countStyle = MochiTheme.textStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .onLongPressOverlay(longPressKey) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
            },
    ) {
        MochiCompactSurface(
            onClick = onClick,
            shape = MochiRoundedRectangle(10.dp),
            color = if (selected) softTint(blue) else Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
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
                    style = labelStyle,
                    color = if (selected) blue else cs.onSurfaceVariant,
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
}
