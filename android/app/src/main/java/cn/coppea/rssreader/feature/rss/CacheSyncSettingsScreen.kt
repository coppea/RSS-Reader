package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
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

@Composable
fun CacheSyncSettingsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    var syncingNow by remember { mutableStateOf(false) }
    var confirmClearLocal by remember { mutableStateOf(false) }

    LaunchedEffect(state.config.isReady) {
        store.refreshCacheStats()
    }

    val cacheStats = state.localCacheStats
    val syncLabels = remember { ReaderPrefs.BG_SYNC_LABELS.toImmutableList() }
    val selectedSyncIdx = ReaderPrefs.BG_SYNC_INTERVALS.indexOf(state.prefs.bgSyncIntervalHours).coerceAtLeast(0)
    val maxLabels = remember { ReaderPrefs.OFFLINE_MAX_LABELS.toImmutableList() }
    val selectedMaxIdx = ReaderPrefs.OFFLINE_MAX_OPTIONS.indexOf(state.prefs.offlineMaxArticles).coerceAtLeast(1)

    FeatureSettingsScaffold(
        title = "离线缓存与同步",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(
            header = "离线缓存与同步",
            footer = "弱网或离线时自动读取本地 SQLite 缓存，操作队列会在联网后自动回传服务端。",
        ) {
            MochiListRow(
                title = "已缓存正文",
                value = "${cacheStats.cachedContents} 篇",
            )
            MochiListRow(
                title = "已缓存摘要",
                value = "${cacheStats.cachedEntries} 篇",
            )
            MochiListRow(
                title = "已缓存 AI 结果",
                value = "${cacheStats.cachedAi} 条",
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
        }

        MochiListSection {
            MochiListButton(
                text = "清空本地正文缓存",
                destructive = true,
                centered = true,
                onClick = { confirmClearLocal = true },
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
}
