package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.theme.MochiTheme

@Composable
fun FeedsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onSelectDone: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmMarkAll by remember { mutableStateOf(false) }

    val cs = MochiTheme.colorScheme
    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val red = appTone(AppTone.Red)
    val slate = appTone(AppTone.Slate)

    val groupedFeeds = remember(state.feeds) {
        state.feeds
            .groupBy { it.groupName.trim().ifEmpty { "未分组" } }
            .toSortedMap()
    }

    MochiLazyCompactTitleScaffold(
        title = "订阅源",
        navigationIcon = { MochiBackButton(history = backTitle) },
        actions = {
            MochiBarGroup(navId = "feeds.actions") {
                MochiBarGroupItem(
                    onClick = {
                        scope.launch {
                            store.pullRefresh()
                                .onSuccess { added ->
                                    toast.show(if (added > 0) "拉取到 $added 篇新文章" else "所有订阅已是最新")
                                }
                                .onFailure { toast.show("刷新失败", subtitle = it.message) }
                        }
                    },
                    navId = "feeds.refresh",
                    contentKey = "refresh",
                    modifier = Modifier.semantics { contentDescription = "全部刷新" },
                ) {
                    MochiLucideIcon("refresh-cw", size = 19.dp)
                }
                MochiBarGroupItem(
                    onClick = { confirmMarkAll = true },
                    navId = "feeds.markall",
                    contentKey = "markall",
                    modifier = Modifier.semantics { contentDescription = "全部标为已读" },
                ) {
                    MochiLucideIcon("check-check", size = 19.dp)
                }
            }
        },
        onRefresh = {
            store.pullRefresh()
                .onSuccess { added ->
                    toast.show(if (added > 0) "拉取到 $added 篇新文章" else "已是最新")
                }
                .onFailure { toast.show("刷新失败", subtitle = it.message) }
        },
    ) {
        mochiListSection(key = "summary") {
            row(key = "all-feeds") {
                MochiListRow(
                    title = "全部订阅",
                    subtitle = "${state.feeds.size} 个订阅源",
                    status = if (state.unreadTotal > 0) {
                        {
                            MochiListStatusChip(
                                text = "${state.unreadTotal}",
                                containerColor = softTint(orange),
                                contentColor = orange,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        scope.launch { store.selectFeed(null) }
                        onSelectDone()
                    },
                )
            }
        }

        if (groupedFeeds.isEmpty()) {
            item(key = "empty-feeds") {
                MochiEmptyState(
                    title = "暂无订阅源",
                    message = "可在网页版 RSS 阅读器添加订阅或导入 OPML，下拉同步。",
                    icon = { MochiLucideIcon("rss", size = 34.dp, tint = slate) },
                    modifier = Modifier.padding(top = 36.dp),
                )
            }
        } else {
            groupedFeeds.forEach { (groupName, feeds) ->
                mochiListSection(
                    key = "group-$groupName",
                    header = "$groupName（${feeds.size}）",
                    footer = if (groupName == groupedFeeds.lastKey()) "左滑单个订阅源可立即刷新。" else null,
                ) {
                    rows(feeds, key = { it.id }) { feed ->
                        val refreshAction = MochiSwipeAction(
                            label = "刷新",
                            color = blue,
                            onClick = {
                                scope.launch {
                                    store.refreshSingleFeed(feed.id)
                                        .onSuccess { res ->
                                            val msg = when (res.status) {
                                                "error" -> res.error ?: "刷新失败"
                                                "not_modified" -> "暂无更新"
                                                else -> if (res.added > 0) "新增 ${res.added} 篇" else "已是最新"
                                            }
                                            toast.show(RssFormatters.displayFeedName(feed.title, feed.siteUrl), subtitle = msg)
                                        }
                                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                }
                            },
                            icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
                        )

                        val subtitleText = when {
                            !feed.lastError.isNullOrBlank() -> "错误：${feed.lastError}"
                            feed.lastFetchedAt != null -> "更新于 ${RssFormatters.relativeTime(feed.lastFetchedAt)}"
                            else -> feed.url
                        }

                        MochiSwipeRow(actions = listOf(refreshAction)) {
                            MochiListRow(
                                title = RssFormatters.displayFeedName(feed.title, feed.siteUrl),
                                subtitle = subtitleText,
                                status = when {
                                    !feed.lastError.isNullOrBlank() -> {
                                        {
                                            MochiListStatusChip(
                                                text = "异常",
                                                containerColor = softTint(red),
                                                contentColor = red,
                                            )
                                        }
                                    }
                                    feed.unreadCount > 0 -> {
                                        {
                                            MochiListStatusChip(
                                                text = "${feed.unreadCount}",
                                                containerColor = softTint(orange),
                                                contentColor = orange,
                                            )
                                        }
                                    }
                                    else -> null
                                },
                                onClick = {
                                    scope.launch { store.selectFeed(feed.id) }
                                    onSelectDone()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    MochiDialog(
        visible = confirmMarkAll,
        onDismissRequest = { confirmMarkAll = false },
        title = "全部标为已读？",
        message = "将所有订阅源的未读文章全部标为已读。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmMarkAll = false
            },
            MochiDialogAction("确认", MochiDialogActionRole.Destructive) {
                confirmMarkAll = false
                scope.launch {
                    store.markAllRead()
                        .onSuccess { count -> toast.show("已标读 $count 篇文章") }
                        .onFailure { toast.show("操作失败", subtitle = it.message) }
                }
            },
        ),
    )
}
