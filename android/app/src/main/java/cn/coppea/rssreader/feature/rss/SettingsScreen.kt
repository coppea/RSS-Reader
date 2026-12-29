package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdateResult
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListStatusChip

@Composable
fun SettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: MochiToastState,
    onOpenServerSettings: () -> Unit,
    onOpenReadingSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenDataSettings: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    var refreshingSummary by remember { mutableStateOf(false) }

    LaunchedEffect(state.config.isReady) {
        if (state.config.isReady) {
            store.refreshSettingsSummaries()
        }
    }

    val orange = appTone(AppTone.Orange)
    val green = appTone(AppTone.Green)
    val blue = appTone(AppTone.Blue)
    val purple = appTone(AppTone.Purple)
    val indigo = appTone(AppTone.Indigo)
    val teal = appTone(AppTone.Teal)
    val slate = appTone(AppTone.Slate)

    val lhIdx = remember(state.prefs.lineHeight) {
        ReaderPrefs.LINE_HEIGHTS.indices
            .minByOrNull { kotlin.math.abs(ReaderPrefs.LINE_HEIGHTS[it] - state.prefs.lineHeight) }
            ?: 1
    }
    val lhLabel = ReaderPrefs.LINE_HEIGHT_LABELS.getOrElse(lhIdx) { "舒适" }

    val aiSummaryValue = remember(state.aiSettingsSummary) {
        when (state.aiSettingsSummary?.translateProvider) {
            "bilibili" -> "B站免费"
            "shared" -> "复用总结"
            "custom" -> "自定义"
            else -> null
        }
    }

    val retentionValue = remember(state.retentionSummary) {
        state.retentionSummary?.let { r ->
            if (r.retentionDays == 0) "永久保留" else "保留 ${r.retentionDays} 天"
        }
    }

    FeatureSettingsScaffold(title = "设置") {
        MochiListSection {
            MochiListRow(
                title = if (state.config.isReady) {
                    RssFormatters.hostOf(state.config.normalizedBase).ifEmpty { "RSS 服务器" }
                } else {
                    "连接 RSS 服务"
                },
                subtitle = if (state.config.isReady) {
                    val regularFeedCount = state.feeds.count { it.url != READ_LATER_FEED_URL }
                    "$regularFeedCount 个订阅源，${state.unreadTotal} 篇未读"
                } else {
                    "配置服务器地址与 Token 开始阅读"
                },
                status = if (state.config.isReady) {
                    {
                        MochiListStatusChip(
                            text = "已连接",
                            containerColor = softTint(green),
                            contentColor = green,
                        )
                    }
                } else {
                    null
                },
                leadingStyle = MochiListLeadingStyle.Tile,
                leadingSize = 36.dp,
                leading = {
                    MochiListIconTile(
                        containerColor = if (state.config.isReady) green else orange,
                        size = 36.dp,
                    ) {
                        MochiLucideIcon("server", size = 20.dp)
                    }
                },
                chevron = true,
                onClick = onOpenServerSettings,
            )
        }

        if (state.config.isReady && !state.settingsSummaryError.isNullOrBlank()) {
            MochiListSection {
                MochiListRow(
                    title = "部分设置摘要读取失败，点此重试",
                    subtitle = state.settingsSummaryError,
                    loading = refreshingSummary,
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leading = {
                        MochiListIconTile(containerColor = orange) {
                            MochiLucideIcon("refresh-cw", size = 16.dp)
                        }
                    },
                    onClick = if (!refreshingSummary) {
                        {
                            refreshingSummary = true
                            scope.launch {
                                try {
                                    store.refreshSettingsSummaries()
                                        .onSuccess { toast.show("设置摘要已更新") }
                                        .onFailure { err ->
                                            toast.show("读取失败", subtitle = err.message)
                                        }
                                } finally {
                                    refreshingSummary = false
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }

        MochiListSection(header = "阅读与内容") {
            MochiListRow(
                title = "阅读与外观",
                value = "${state.prefs.fontSizeSp}pt / $lhLabel",
                leadingStyle = MochiListLeadingStyle.Tile,
                leading = {
                    MochiListIconTile(containerColor = blue) {
                        MochiLucideIcon("type", size = 16.dp)
                    }
                },
                chevron = true,
                onClick = onOpenReadingSettings,
            )
            if (state.config.isReady) {
                MochiListRow(
                    title = "AI 总结与翻译",
                    value = aiSummaryValue,
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leading = {
                        MochiListIconTile(containerColor = purple) {
                            MochiLucideIcon("sparkles", size = 16.dp)
                        }
                    },
                    chevron = true,
                    onClick = onOpenAiSettings,
                )
                MochiListRow(
                    title = "内容规则",
                    value = state.enabledRulesCount?.let { "$it 条启用" },
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leading = {
                        MochiListIconTile(containerColor = indigo) {
                            MochiLucideIcon("filter", size = 16.dp)
                        }
                    },
                    chevron = true,
                    onClick = onOpenRules,
                )
            }
        }

        if (state.config.isReady) {
            MochiListSection(header = "数据与订阅") {
                MochiListRow(
                    title = "数据与存储",
                    value = retentionValue,
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leading = {
                        MochiListIconTile(containerColor = teal) {
                            MochiLucideIcon("database", size = 16.dp)
                        }
                    },
                    chevron = true,
                    onClick = onOpenDataSettings,
                )
            }
        }

        MochiListSection(header = "关于") {
            MochiListRow(
                title = "版本与更新",
                value = if (checkingUpdate) "检查中…" else updater.localTag,
                loading = checkingUpdate,
                chevron = !checkingUpdate,
                leadingStyle = MochiListLeadingStyle.Tile,
                leading = {
                    MochiListIconTile(containerColor = slate) {
                        MochiLucideIcon("info", size = 16.dp)
                    }
                },
                onClick = if (!checkingUpdate) {
                    {
                        checkingUpdate = true
                        scope.launch {
                            try {
                                updater.checkAndDownload()
                                    .onSuccess { result ->
                                        when (result) {
                                            is UpdateResult.Downloading ->
                                                toast.show(
                                                    "发现新版本 ${result.tag}，已交由系统下载",
                                                    subtitle = "完成后点通知安装",
                                                )
                                            UpdateResult.Latest ->
                                                toast.show("已是最新版 ${updater.localTag}")
                                            is UpdateResult.Dev ->
                                                toast.show("当前为测试版，远端最新 ${result.remoteTag}")
                                        }
                                    }
                                    .onFailure { err ->
                                        toast.show("检查更新失败", subtitle = err.message)
                                    }
                            } finally {
                                checkingUpdate = false
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
}
