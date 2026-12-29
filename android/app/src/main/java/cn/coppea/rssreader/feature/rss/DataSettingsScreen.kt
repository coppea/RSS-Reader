package cn.coppea.rssreader.feature.rss

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton

private val RETENTION_OPTIONS = listOf(30, 60, 90, 180, 365, 0)
private val RETENTION_LABELS = persistentListOf("保留 30 天", "保留 60 天", "保留 90 天", "保留 180 天", "保留 365 天", "永久保留")

@Composable
fun DataSettingsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var retention by remember(state.retentionSummary) { mutableStateOf(state.retentionSummary) }
    var purging by remember { mutableStateOf(false) }
    var seeding by remember { mutableStateOf(false) }
    var syncingNow by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf(false) }
    var confirmClearLocal by remember { mutableStateOf(false) }

    LaunchedEffect(state.config.isReady) {
        store.refreshCacheStats()
        if (state.config.isReady) {
            store.loadRetention().onSuccess { retention = it }
        }
    }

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

    val ret = retention
    val selectedRetIdx = ret?.let { r ->
        RETENTION_OPTIONS.indexOf(r.retentionDays).takeIf { it >= 0 } ?: 2
    } ?: 2
    val cacheStats = state.localCacheStats
    val syncLabels = remember { ReaderPrefs.BG_SYNC_LABELS.toImmutableList() }
    val selectedSyncIdx = ReaderPrefs.BG_SYNC_INTERVALS.indexOf(state.prefs.bgSyncIntervalHours).coerceAtLeast(0)
    val maxLabels = remember { ReaderPrefs.OFFLINE_MAX_LABELS.toImmutableList() }
    val selectedMaxIdx = ReaderPrefs.OFFLINE_MAX_OPTIONS.indexOf(state.prefs.offlineMaxArticles).coerceAtLeast(1)

    FeatureSettingsScaffold(
        title = "数据与存储",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(
            header = "离线缓存与后台同步",
            footer = "弱网或离线时自动读取本地 SQLite 缓存，操作队列会在联网后自动回传服务端。",
        ) {
            MochiListRow(
                title = "已缓存正文",
                subtitle = "摘要 ${cacheStats.cachedEntries} 篇，AI 结果 ${cacheStats.cachedAi} 条",
                value = "${cacheStats.cachedContents} 篇",
            )
            MochiListRow(
                title = "待同步离线操作",
                value = if (cacheStats.pendingMutations > 0) "${cacheStats.pendingMutations} 条" else "已同步",
            )
            MochiListRow(
                title = "本地数据库大小",
                value = RssFormatters.formatBytes(cacheStats.dbSizeBytes),
            )
            MochiListPickerRow(
                title = "后台同步频率",
                options = syncLabels,
                selectedIndex = selectedSyncIdx,
                onSelect = { idx ->
                    val hours = ReaderPrefs.BG_SYNC_INTERVALS.getOrElse(idx) { 2 }
                    store.updatePrefs { it.copy(bgSyncIntervalHours = hours) }
                },
            )
            MochiListPickerRow(
                title = "正文缓存上限",
                options = maxLabels,
                selectedIndex = selectedMaxIdx,
                onSelect = { idx ->
                    val max = ReaderPrefs.OFFLINE_MAX_OPTIONS.getOrElse(idx) { 200 }
                    store.updatePrefs { it.copy(offlineMaxArticles = max) }
                },
            )
            MochiListRow(
                title = "仅 Wi-Fi 后台预缓存",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.offlineWifiOnly,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(offlineWifiOnly = checked) }
                        },
                    )
                },
            )
            MochiListButton(
                text = if (syncingNow) "正在同步并预缓存…" else "立即同步并预缓存未读",
                onClick = {
                    if (syncingNow) return@MochiListButton
                    syncingNow = true
                    scope.launch {
                        try {
                            val flushed = store.flushPendingMutations()
                            store.reloadFeeds()
                            store.reloadTimeline(showSpinner = false)
                            val prefetched = store.prefetchUnreadContents(maxFetch = 20)
                            toast.show(
                                "同步完成",
                                subtitle = "回传 $flushed 条操作，新缓存 $prefetched 篇正文",
                            )
                        } catch (err: Throwable) {
                            toast.show("同步失败", subtitle = err.message)
                        } finally {
                            syncingNow = false
                        }
                    }
                },
            )
            MochiListButton(
                text = "清空本地正文缓存",
                destructive = true,
                onClick = { confirmClearLocal = true },
            )
        }

        MochiListSection(header = "文章统计") {
            MochiListRow(
                title = "文章总数",
                value = if (ret != null) "${ret.totalEntries} 篇" else "读取中…",
            )
            MochiListRow(
                title = "星标收藏",
                subtitle = "星标文章永久保留，不受自动清理影响",
                value = if (ret != null) "${ret.starredEntries} 篇" else null,
            )
            MochiListRow(
                title = "可清理旧文章",
                subtitle = ret?.lastPurgeAt?.let { "上次清理：${RssFormatters.relativeTime(it)}" },
                value = if (ret != null) "${ret.expirableEntries} 篇" else null,
            )
        }

        MochiListSection(
            header = "自动留存与清理",
            footer = "自动清理仅删除超期且未加星标的旧文章。",
        ) {
            MochiListPickerRow(
                title = "文章保留天数",
                options = RETENTION_LABELS,
                selectedIndex = selectedRetIdx,
                onSelect = { idx ->
                    val days = RETENTION_OPTIONS.getOrElse(idx) { 90 }
                    scope.launch {
                        store.saveRetentionDays(days)
                            .onSuccess {
                                retention = it
                                toast.show(if (days == 0) "已设为永久保留" else "已设为保留 $days 天")
                            }
                            .onFailure { toast.show("保存失败", subtitle = it.message) }
                    }
                },
            )
            MochiListButton(
                text = if (purging) "正在清理…" else "立即清理过期未星标文章",
                destructive = true,
                onClick = {
                    if (purging) return@MochiListButton
                    if (ret == null || ret.retentionDays <= 0) {
                        toast.show("请先选择大于 0 的保留天数")
                        return@MochiListButton
                    }
                    confirmPurge = true
                },
            )
        }

        MochiListSection(
            header = "OPML 订阅迁移",
            footer = "可通过标准 OPML 文件批量导入或备份订阅源列表。",
        ) {
            MochiListButton(
                text = "导入 OPML 文件",
                onClick = {
                    importOpmlLauncher.launch(arrayOf("text/xml", "application/xml", "text/x-opml", "*/*"))
                },
            )
            MochiListButton(
                text = "导出 OPML 文件",
                onClick = {
                    exportOpmlLauncher.launch("rss-reader-feeds.opml")
                },
            )
            MochiListButton(
                text = if (seeding) "正在导入示例源…" else "导入示例订阅源",
                onClick = {
                    if (seeding) return@MochiListButton
                    seeding = true
                    scope.launch {
                        try {
                            store.seedDefaultFeeds()
                                .onSuccess { res ->
                                    toast.show("示例源已导入", subtitle = "新增 ${res.added} 个，跳过 ${res.skipped} 个")
                                }
                                .onFailure { toast.show("导入失败", subtitle = it.message) }
                        } finally {
                            seeding = false
                        }
                    }
                },
            )
        }
    }

    MochiDialog(
        visible = confirmClearLocal,
        onDismissRequest = { confirmClearLocal = false },
        title = "清空本地正文缓存？",
        message = "将清除已下载到本地的文章正文与 AI 缓存，不会影响服务端数据及待同步操作队列。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmClearLocal = false
            },
            MochiDialogAction("清空", MochiDialogActionRole.Destructive) {
                confirmClearLocal = false
                scope.launch {
                    store.clearLocalCache()
                    toast.show("已清空本地正文缓存")
                }
            },
        ),
    )

    MochiDialog(
        visible = confirmPurge,
        onDismissRequest = { confirmPurge = false },
        title = "清理过期文章？",
        message = "将立即删除超过当前留存天数且未加星标的旧文章，星标文章不受影响。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmPurge = false
            },
            MochiDialogAction("清理", MochiDialogActionRole.Destructive) {
                confirmPurge = false
                purging = true
                scope.launch {
                    store.purgeExpired()
                        .onSuccess { res ->
                            toast.show("已清理 ${res.deleted} 篇旧文章", subtitle = "剩余 ${res.remaining} 篇")
                            store.loadRetention().onSuccess { retention = it }
                        }
                        .onFailure { toast.show("清理失败", subtitle = it.message) }
                    purging = false
                }
            },
        ),
    )
}
