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
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val RETENTION_OPTIONS = listOf(30, 60, 90, 180, 365, 0)
private val RETENTION_LABELS = persistentListOf("保留 30 天", "保留 60 天", "保留 90 天", "保留 180 天", "保留 365 天", "永久保留")

@Immutable
private data class RetentionSlice(
    val isReady: Boolean,
    val summary: RetentionStatusDto?,
)

@Composable
fun RetentionSettingsScreen(
    store: RssStore,
    toast: AppToastState,
) {
    val initialSlice = remember(store) {
        val s = store.state.value
        RetentionSlice(isReady = s.config.isReady, summary = s.retentionSummary)
    }
    val slice by remember(store) {
        store.state
            .map { s -> RetentionSlice(isReady = s.config.isReady, summary = s.retentionSummary) }
            .distinctUntilChanged()
    }.collectAsState(initial = initialSlice)

    val scope = rememberCoroutineScope()
    var retention by remember(slice.summary) { mutableStateOf(slice.summary) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var purging by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf(false) }

    suspend fun loadRetention() {
        loading = true
        loadError = null
        try {
            store.loadRetention()
                .onSuccess { retention = it }
                .onFailure { err ->
                    val msg = err.message ?: "请检查网络或服务连接"
                    loadError = msg
                    toast.show("读取失败", subtitle = msg)
                }
        } finally {
            loading = false
        }
    }

    LaunchedEffect(slice.isReady) {
        if (slice.isReady) {
            loadRetention()
        }
    }

    val ret = retention
    val expirableText = ret?.let { "${it.expirableEntries} 篇" }
    val selectedRetIdx = ret?.let { r ->
        RETENTION_OPTIONS.indexOf(r.retentionDays).takeIf { it >= 0 } ?: 2
    } ?: 2

    FeatureSettingsScaffold(
        title = "文章留存与清理",
        navigationIcon = { MiuixBackButton() },
    ) {
        if (!loadError.isNullOrBlank()) {
            SettingsErrorRow(
                title = "读取留存状态失败",
                message = loadError.orEmpty(),
                onRetry = { scope.launch { loadRetention() } },
            )
        }

        MiuixListSection(
            header = "留存策略",
            footer = "自动清理仅删除超期且未加星标的旧文章，星标文章永久保留。",
        ) {
            MiuixListRow(
                title = "可清理旧文章",
                subtitle = ret?.lastPurgeAt?.let { "上次清理：${RssFormatters.relativeTime(it)}" },
                loading = loading && ret == null,
                trailing = if (expirableText != null) {
                    { MiuixListTrailingValue(expirableText) }
                } else {
                    null
                },
            )
            MiuixPickerRow(
                title = "文章保留天数",
                options = RETENTION_LABELS,
                selectedIndex = selectedRetIdx,
                onSelect = { idx ->
                    val days = RETENTION_OPTIONS.getOrElse(idx) { 90 }
                    scope.launch {
                        store.saveRetentionDays(days)
                            .onSuccess {
                                retention = it
                                loadError = null
                                toast.show(if (days == 0) "已设为永久保留" else "已设为保留 $days 天")
                            }
                            .onFailure { toast.show("保存失败", subtitle = it.message) }
                    }
                },
            )
        }

        MiuixListSection {
            MiuixListButton(
                text = if (purging) "正在清理…" else "立即清理过期未星标文章",
                destructive = true,
                centered = true,
                onClick = {
                    if (purging) return@MiuixListButton
                    if (ret == null || ret.retentionDays <= 0) {
                        toast.show("请先选择大于 0 的保留天数")
                        return@MiuixListButton
                    }
                    confirmPurge = true
                },
            )
        }
    }

    MiuixDialog(
        visible = confirmPurge,
        onDismissRequest = { confirmPurge = false },
        title = "清理过期文章？",
        message = "将立即删除超过当前留存天数且未加星标的旧文章，星标文章不受影响。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                confirmPurge = false
            },
            MiuixDialogAction("清理", MiuixDialogActionRole.Destructive) {
                confirmPurge = false
                purging = true
                scope.launch {
                    try {
                        store.purgeExpired()
                            .onSuccess { res ->
                                toast.show("已清理 ${res.deleted} 篇旧文章", subtitle = "剩余 ${res.remaining} 篇")
                                retention = store.state.value.retentionSummary
                            }
                            .onFailure { toast.show("清理失败", subtitle = it.message) }
                    } finally {
                        purging = false
                    }
                }
            },
        ),
    )
}
