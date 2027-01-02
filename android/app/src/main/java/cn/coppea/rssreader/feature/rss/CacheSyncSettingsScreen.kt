package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.MiuixPickerRow
import cn.coppea.rssreader.core.ui.MiuixSwitchRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Immutable
private data class CacheSyncSlice(
    val isReady: Boolean,
    val stats: LocalCacheStats,
    val bgSyncIntervalHours: Int,
    val offlineMaxArticles: Int,
    val offlineWifiOnly: Boolean,
)

@Composable
fun CacheSyncSettingsScreen(
    store: RssStore,
    toast: AppToastState,
) {
    val initialSlice = remember(store) {
        val s = store.state.value
        CacheSyncSlice(
            isReady = s.config.isReady,
            stats = s.localCacheStats,
            bgSyncIntervalHours = s.prefs.bgSyncIntervalHours,
            offlineMaxArticles = s.prefs.offlineMaxArticles,
            offlineWifiOnly = s.prefs.offlineWifiOnly,
        )
    }
    val slice by remember(store) {
        store.state
            .map { s ->
                CacheSyncSlice(
                    isReady = s.config.isReady,
                    stats = s.localCacheStats,
                    bgSyncIntervalHours = s.prefs.bgSyncIntervalHours,
                    offlineMaxArticles = s.prefs.offlineMaxArticles,
                    offlineWifiOnly = s.prefs.offlineWifiOnly,
                )
            }
            .distinctUntilChanged()
    }.collectAsState(initial = initialSlice)

    val scope = rememberCoroutineScope()
    var syncingNow by remember { mutableStateOf(false) }
    var confirmClearLocal by remember { mutableStateOf(false) }

    LaunchedEffect(slice.isReady) {
        store.refreshCacheStats()
    }

    val cacheStats = slice.stats
    val syncLabels = remember { ReaderPrefs.BG_SYNC_LABELS.toImmutableList() }
    val selectedSyncIdx = ReaderPrefs.BG_SYNC_INTERVALS.indexOf(slice.bgSyncIntervalHours).coerceAtLeast(0)
    val maxLabels = remember { ReaderPrefs.OFFLINE_MAX_LABELS.toImmutableList() }
    val selectedMaxIdx = ReaderPrefs.OFFLINE_MAX_OPTIONS.indexOf(slice.offlineMaxArticles).coerceAtLeast(1)

    FeatureSettingsScaffold(
        title = "离线缓存与同步",
        navigationIcon = { MiuixBackButton() },
    ) {
        MiuixListSection(header = "本地缓存") {
            MiuixListRow(
                title = "已缓存正文",
                subtitle = "摘要 ${cacheStats.cachedEntries} 篇，AI 结果 ${cacheStats.cachedAi} 条",
                trailing = {
                    MiuixListTrailingValue("${cacheStats.cachedContents} 篇")
                },
            )
            MiuixListRow(
                title = "待同步离线操作",
                value = if (cacheStats.pendingMutations > 0) "${cacheStats.pendingMutations} 条" else "已同步",
            )
            MiuixListRow(
                title = "本地数据库大小",
                value = RssFormatters.formatBytes(cacheStats.dbSizeBytes),
            )
        }

        MiuixListSection(
            header = "同步策略",
            footer = "弱网或离线时自动读取本地 SQLite 缓存，操作队列会在联网后自动回传服务端。",
        ) {
            MiuixPickerRow(
                title = "后台同步频率",
                options = syncLabels,
                selectedIndex = selectedSyncIdx,
                onSelect = { idx ->
                    val hours = ReaderPrefs.BG_SYNC_INTERVALS.getOrElse(idx) { 2 }
                    store.updatePrefs { it.copy(bgSyncIntervalHours = hours) }
                },
            )
            MiuixPickerRow(
                title = "正文缓存上限",
                options = maxLabels,
                selectedIndex = selectedMaxIdx,
                onSelect = { idx ->
                    val max = ReaderPrefs.OFFLINE_MAX_OPTIONS.getOrElse(idx) { 200 }
                    store.updatePrefs { it.copy(offlineMaxArticles = max) }
                },
            )
            MiuixSwitchRow(
                title = "仅 Wi-Fi 后台预缓存",
                checked = slice.offlineWifiOnly,
                onCheckedChange = { checked ->
                    store.updatePrefs { it.copy(offlineWifiOnly = checked) }
                },
            )
            MiuixListButton(
                text = if (syncingNow) "正在同步并预缓存…" else "立即同步并预缓存未读",
                onClick = {
                    if (syncingNow) return@MiuixListButton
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

        MiuixListSection {
            MiuixListButton(
                text = "清空本地正文缓存",
                destructive = true,
                centered = true,
                onClick = { confirmClearLocal = true },
            )
        }
    }

    MiuixDialog(
        visible = confirmClearLocal,
        onDismissRequest = { confirmClearLocal = false },
        title = "清空本地正文缓存？",
        message = "将清除已下载到本地的文章正文与 AI 缓存，不会影响服务端数据及待同步操作队列。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                confirmClearLocal = false
            },
            MiuixDialogAction("清空", MiuixDialogActionRole.Destructive) {
                confirmClearLocal = false
                scope.launch {
                    store.clearLocalCache()
                    toast.show("已清空本地正文缓存")
                }
            },
        ),
    )
}
