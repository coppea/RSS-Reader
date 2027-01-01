package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.feature.update.AppUpdater
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListStatusChip

@Composable
private fun SettingsNavRow(
    title: String,
    icon: String,
    tone: Color,
    onClick: () -> Unit,
    value: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    // 带副标题的行不能走 value（会贴标题基线），改由 trailing 整行居中。
    val trailingValue = if (subtitle != null && trailing == null) value else null
    val resolvedTrailing: (@Composable () -> Unit)? = when {
        trailing != null -> trailing
        trailingValue != null -> {
            { MochiListTrailingValue(trailingValue) }
        }
        else -> null
    }
    MochiListRow(
        title = title,
        subtitle = subtitle,
        value = if (trailingValue != null) null else value,
        trailing = resolvedTrailing,
        leadingStyle = MochiListLeadingStyle.Tile,
        leadingSize = 36.dp,
        leading = {
            MochiListIconTile(containerColor = tone, size = 36.dp) {
                MochiLucideIcon(icon, size = 16.dp)
            }
        },
        chevron = true,
        onClick = onClick,
    )
}

@Composable
fun SettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: MochiToastState,
    onOpenServerSettings: () -> Unit,
    onOpenReadingSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenCacheSyncSettings: () -> Unit,
    onOpenRetentionSettings: () -> Unit,
    onOpenOpmlSettings: () -> Unit,
    onOpenUpdateSettings: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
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
    val pink = appTone(AppTone.Pink)
    val slate = appTone(AppTone.Slate)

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

    val syncValue = remember(state.prefs.bgSyncIntervalHours) {
        when (state.prefs.bgSyncIntervalHours) {
            0 -> "已关闭"
            1 -> "每 1 小时"
            2 -> "每 2 小时"
            6 -> "每 6 小时"
            else -> "每 ${state.prefs.bgSyncIntervalHours} 小时"
        }
    }

    FeatureSettingsScaffold(title = "设置") {
        MochiListSection(header = "连接") {
            SettingsNavRow(
                title = "服务器连接",
                icon = "server",
                tone = green,
                subtitle = when {
                    state.config.isReady -> null
                    state.initialConfigLoading -> "正在读取服务器配置…"
                    else -> "填写地址与 Token 后可开始阅读"
                },
                trailing = when {
                    state.config.isReady -> {
                        {
                            MochiListStatusChip(
                                text = "已连接",
                                containerColor = softTint(green),
                                contentColor = green,
                            )
                        }
                    }
                    state.initialConfigLoading -> null
                    else -> {
                        {
                            MochiListStatusChip(
                                text = "未连接",
                                containerColor = softTint(orange),
                                contentColor = orange,
                            )
                        }
                    }
                },
                onClick = onOpenServerSettings,
            )

            if (state.config.isReady && !state.settingsSummaryError.isNullOrBlank()) {
                MochiListRow(
                    title = "部分设置摘要读取失败，点此重试",
                    subtitle = state.settingsSummaryError,
                    loading = refreshingSummary,
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leadingSize = 36.dp,
                    leading = {
                        MochiListIconTile(containerColor = orange, size = 36.dp) {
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
            SettingsNavRow(
                title = "阅读与交互",
                icon = "sliders-horizontal",
                tone = blue,
                onClick = onOpenReadingSettings,
            )
            if (state.config.isReady) {
                SettingsNavRow(
                    title = "AI 总结与翻译",
                    icon = "sparkles",
                    tone = purple,
                    value = aiSummaryValue,
                    onClick = onOpenAiSettings,
                )
                SettingsNavRow(
                    title = "内容规则",
                    icon = "filter",
                    tone = indigo,
                    value = state.enabledRulesCount?.let { "$it 条启用" },
                    onClick = onOpenRules,
                )
            }
        }

        if (state.config.isReady) {
            MochiListSection(header = "数据") {
                SettingsNavRow(
                    title = "离线缓存与同步",
                    icon = "database",
                    tone = teal,
                    value = syncValue,
                    onClick = onOpenCacheSyncSettings,
                )
                SettingsNavRow(
                    title = "文章留存与清理",
                    icon = "trash-2",
                    tone = orange,
                    value = retentionValue,
                    onClick = onOpenRetentionSettings,
                )
                SettingsNavRow(
                    title = "OPML 订阅迁移",
                    icon = "folder",
                    tone = pink,
                    onClick = onOpenOpmlSettings,
                )
            }
        }

        MochiListSection(header = "关于") {
            SettingsNavRow(
                title = "版本与更新",
                icon = "info",
                tone = slate,
                value = updater.localTag,
                onClick = onOpenUpdateSettings,
            )
        }
    }
}
