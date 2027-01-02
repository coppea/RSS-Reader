package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.AppCapsuleShape
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixSearchField
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.menu.WindowIconDropdownMenu
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ArticleTopBar(
    title: String,
    showTitle: Boolean,
    isStarred: Boolean,
    isRead: Boolean,
    hasUrl: Boolean,
    hasDetail: Boolean,
    canEditFeed: Boolean,
    amberTint: Color,
    onToggleStar: () -> Unit,
    onOpenOriginal: () -> Unit,
    onOpenTranslate: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenFind: () -> Unit,
    onRetryExtract: () -> Unit,
    onShare: () -> Unit,
    onToggleRead: () -> Unit,
    onOpenFeed: () -> Unit,
    onEditFeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme

    Box(modifier = modifier.fillMaxWidth()) {
        SmallTopAppBar(
            title = if (showTitle) title else "",
            navigationIcon = { MiuixBackButton() },
            actions = {
                MiuixBarIconButton(
                    onClick = onToggleStar,
                    modifier = Modifier.semantics {
                        contentDescription = if (isStarred) "取消星标" else "星标"
                    },
                ) {
                    AppIcon(
                        name = if (isStarred) "star-filled" else "star",
                        size = 20.dp,
                        tint = if (isStarred) amberTint else LocalContentColor.current,
                    )
                }
                MiuixBarIconButton(
                    onClick = onShare,
                    enabled = hasUrl,
                    modifier = Modifier.semantics { contentDescription = "分享文章" },
                ) {
                    AppIcon(
                        name = "share-2",
                        size = 20.dp,
                        tint = if (hasUrl) {
                            LocalContentColor.current
                        } else {
                            cs.onSurfaceVariantSummary.copy(alpha = 0.45f)
                        },
                    )
                }
                val menuTint = DropdownDefaults.dropdownColors().contentColor
                fun menuItem(text: String, icon: String, onClick: () -> Unit) = DropdownItem(
                    text = text,
                    icon = { _ -> AppIcon(icon, size = 18.dp, tint = menuTint) },
                    onClick = onClick,
                )
                val items = buildList {
                    add(menuItem("双语翻译", "layers", onOpenTranslate))
                    add(menuItem("排版外观", "sliders-horizontal", onOpenAppearance))
                    add(menuItem("页内查找", "search", onOpenFind))
                    if (hasUrl) {
                        add(menuItem("重新抓取原文", "refresh-cw", onRetryExtract))
                        add(menuItem("打开原文", "globe", onOpenOriginal))
                    }
                    add(menuItem(if (isRead) "标为未读" else "标为已读", if (isRead) "mail" else "check", onToggleRead))
                    if (hasDetail) {
                        add(menuItem("查看订阅源", "rss", onOpenFeed))
                    }
                    if (canEditFeed) {
                        add(menuItem("编辑订阅源", "pencil", onEditFeed))
                    }
                }
                WindowIconDropdownMenu(
                    entry = DropdownEntry(items = items),
                    modifier = Modifier.semantics { contentDescription = "更多操作" },
                ) {
                    AppIcon("ellipsis", size = 20.dp)
                }
            },
        )
    }
}

@Composable
internal fun ArticleFindBar(
    query: String,
    activeOrdinal: Int,
    totalMatches: Int,
    onQueryChange: (String) -> Unit,
    onFindPrev: () -> Unit,
    onFindNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surface)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiuixSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = "页内查找",
                color = cs.surfaceContainer,
                autoFocus = true,
                modifier = Modifier.weight(1f),
            )
            if (query.isNotBlank()) {
                Text(
                    text = formatFindMatchCounter(activeOrdinal, totalMatches),
                    style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                MiuixBarIconButton(
                    onClick = onFindPrev,
                    enabled = totalMatches > 0,
                    modifier = Modifier.semantics { contentDescription = "上一个匹配" },
                ) {
                    AppIcon("chevron-up", size = 18.dp, tint = LocalContentColor.current)
                }
                MiuixBarIconButton(
                    onClick = onFindNext,
                    enabled = totalMatches > 0,
                    modifier = Modifier.semantics { contentDescription = "下一个匹配" },
                ) {
                    AppIcon("chevron-down", size = 18.dp, tint = LocalContentColor.current)
                }
            }
            MiuixBarIconButton(
                onClick = onClose,
                modifier = Modifier.semantics { contentDescription = "关闭查找" },
            ) {
                AppIcon("x", size = 18.dp, tint = LocalContentColor.current)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(cs.outline.copy(alpha = 0.2f)),
        )
    }
}

internal fun shouldShowArticleNavCapsule(
    hasPrev: Boolean,
    hasNext: Boolean,
    hideChrome: Boolean,
    findBarOpen: Boolean,
    extracting: Boolean,
): Boolean = (hasPrev || hasNext) && !hideChrome && !findBarOpen && !extracting

@Composable
internal fun ArticleAdjacentNavCapsule(
    canGoPrev: Boolean,
    canGoNext: Boolean,
    isDark: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val capsuleBg = if (isDark) cs.surfaceContainerHigh else cs.surfaceContainer
    val borderColor = cs.outline.copy(alpha = if (isDark) 0.28f else 0.16f)
    val disabledTint = cs.onSurfaceVariantSummary.copy(alpha = 0.35f)

    Row(
        modifier = modifier
            .shadow(
                elevation = if (isDark) 10.dp else 8.dp,
                shape = AppCapsuleShape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.14f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.18f),
            )
            .clip(AppCapsuleShape)
            .background(capsuleBg)
            .border(width = 0.5.dp, color = borderColor, shape = AppCapsuleShape)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onPrev,
            enabled = canGoPrev,
            minWidth = 48.dp,
            minHeight = 44.dp,
            modifier = Modifier.semantics { contentDescription = "上一篇" },
        ) {
            AppIcon(
                name = "chevron-up",
                size = 20.dp,
                tint = if (canGoPrev) cs.onSurface else disabledTint,
            )
        }
        IconButton(
            onClick = onNext,
            enabled = canGoNext,
            minWidth = 48.dp,
            minHeight = 44.dp,
            modifier = Modifier.semantics { contentDescription = "下一篇" },
        ) {
            AppIcon(
                name = "chevron-down",
                size = 20.dp,
                tint = if (canGoNext) cs.onSurface else disabledTint,
            )
        }
    }
}
