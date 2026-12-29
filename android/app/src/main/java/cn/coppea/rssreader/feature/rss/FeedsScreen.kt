package cn.coppea.rssreader.feature.rss

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

@Composable
fun FeedsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onSelectDone: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var confirmMarkAll by remember { mutableStateOf(false) }
    var editingFeed by remember { mutableStateOf<FeedDto?>(null) }
    val editorSheet = rememberSaveableMochiSheetState()

    val importOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val xml = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }
            if (xml.isNullOrBlank()) {
                toast.show("无法读取 OPML 文件")
                return@launch
            }
            store.importOpml(xml)
                .onSuccess { res ->
                    toast.show("OPML 导入完成", subtitle = "新增 ${res.added}，跳过 ${res.skipped}")
                }
                .onFailure { toast.show("OPML 导入失败", subtitle = it.message) }
        }
    }

    val exportOpmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            store.exportOpml()
                .onSuccess { xml ->
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                                it.write(xml)
                            } != null
                        }.getOrDefault(false)
                    }
                    toast.show(if (ok) "已导出 OPML 文件" else "写入文件失败")
                }
                .onFailure { toast.show("导出失败", subtitle = it.message) }
        }
    }

    val orange = appTone(AppTone.Orange)
    val blue = appTone(AppTone.Blue)
    val amber = appTone(AppTone.Amber)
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
                        editingFeed = null
                        editorSheet.show()
                    },
                    navId = "feeds.add",
                    contentKey = "add",
                    modifier = Modifier.semantics { contentDescription = "添加订阅源" },
                ) {
                    MochiLucideIcon("plus", size = 19.dp)
                }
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
                    message = "点击右上角加号添加订阅，或下方导入 OPML 文件。",
                    icon = { MochiLucideIcon("rss", size = 34.dp, tint = slate) },
                    modifier = Modifier.padding(top = 36.dp),
                )
            }
        } else {
            groupedFeeds.forEach { (groupName, feeds) ->
                mochiListSection(
                    key = "group-$groupName",
                    header = "$groupName（${feeds.size}）",
                    footer = if (groupName == groupedFeeds.lastKey()) "左滑订阅源可刷新或编辑备注、分组与代理开关。" else null,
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
                                            toast.show(
                                                RssFormatters.displayFeedName(feed.title, feed.siteUrl),
                                                subtitle = msg,
                                            )
                                        }
                                        .onFailure { toast.show("刷新失败", subtitle = it.message) }
                                }
                            },
                            icon = { tint -> MochiLucideIcon("refresh-cw", size = 18.dp, tint = tint) },
                        )
                        val editAction = MochiSwipeAction(
                            label = "编辑",
                            color = amber,
                            onClick = {
                                editingFeed = feed
                                editorSheet.show()
                            },
                            icon = { tint -> MochiLucideIcon("pencil", size = 18.dp, tint = tint) },
                        )

                        val subtitleText = when {
                            !feed.lastError.isNullOrBlank() -> "错误：${feed.lastError}"
                            !feed.enabled -> "已暂停定时更新"
                            feed.lastFetchedAt != null -> "更新于 ${RssFormatters.relativeTime(feed.lastFetchedAt)}"
                            else -> feed.url
                        }

                        MochiSwipeRow(actions = listOf(editAction, refreshAction)) {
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

        mochiListSection(key = "opml", header = "OPML 导入与导出") {
            row(key = "import-opml") {
                MochiListButton(
                    text = "导入 OPML 文件",
                    onClick = {
                        importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                    },
                )
            }
            row(key = "export-opml") {
                MochiListButton(
                    text = "导出 OPML 文件",
                    onClick = {
                        exportOpmlLauncher.launch("rss-reader-feeds.opml")
                    },
                )
            }
        }
    }

    FeedEditorSheet(
        state = editorSheet,
        editingFeed = editingFeed,
        store = store,
        toast = toast,
    )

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
