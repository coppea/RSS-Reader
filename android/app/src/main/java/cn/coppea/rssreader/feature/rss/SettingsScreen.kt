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
import ui.feice.mochi.navigation.MochiBackButton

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
        leadingSize = 30.dp,
        leading = {
            MochiListIconTile(containerColor = tone, size = 30.dp) {
                MochiLucideIcon(icon, size = 14.dp)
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
    backTitle: (String) -> String,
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

    // 与服务端 resolveSummaryEndpoint 同口径：BaseUrl 非空且至少一个模型；Key 可为空。
    // null = 摘要尚未加载（不显示），true = 已配置，false = 未配置。
    val aiSummaryConfigured = remember(state.aiSettingsSummary) {
        state.aiSettingsSummary?.let { s ->
            val hasModel = s.summaryModels.split(',', '\n', '\r').any { it.isNotBlank() }
            s.summaryBaseUrl.isNotBlank() && hasModel
        }
    }

    val rulesValue = remember(state.enabledRulesCount, state.rules.size) {
        val enabled = state.enabledRulesCount
        if (enabled == null) null else {
            val total = state.rules.size
            when {
                total == 0 -> "未设置"
                enabled >= total -> "$enabled 条启用"
                else -> "$enabled/$total 启用"
            }
        }
    }

    val retentionValue = remember(state.retentionSummary) {
        state.retentionSummary?.let { r ->
            when {
                r.expirableEntries > 0 -> "可清理 ${r.expirableEntries} 篇"
                r.retentionDays <= 0 -> "不自动清理"
                else -> "保留 ${r.retentionDays} 天"
            }
        }
    }

    val cacheSizeValue = remember(state.localCacheStats.dbSizeBytes) {
        RssFormatters.formatBytes(state.localCacheStats.dbSizeBytes)
    }

    val readingValue = remember(state.prefs.defaultFilter) {
        if (state.prefs.defaultFilter == EntryFilter.ALL) "默认全部" else "默认未读"
    }

    val opmlValue = remember(state.feeds.size) {
        if (state.feeds.isEmpty()) "暂无订阅源" else "${state.feeds.size} 个订阅源"
    }

    FeatureSettingsScaffold(
        title = "设置",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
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
                    leadingSize = 30.dp,
                    leading = {
                        MochiListIconTile(containerColor = orange, size = 30.dp) {
                            MochiLucideIcon("refresh-cw", size = 14.dp)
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
                value = readingValue,
                onClick = onOpenReadingSettings,
            )
            if (state.config.isReady) {
                SettingsNavRow(
                    title = "AI 总结与翻译",
                    icon = "sparkles",
                    tone = purple,
                    value = if (aiSummaryConfigured == true) "已配置" else null,
                    trailing = if (aiSummaryConfigured == false) {
                        {
                            MochiListStatusChip(
                                text = "未配置",
                                containerColor = softTint(orange),
                                contentColor = orange,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = onOpenAiSettings,
                )
                SettingsNavRow(
                    title = "内容规则",
                    icon = "filter",
                    tone = indigo,
                    value = rulesValue,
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
                    value = cacheSizeValue,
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
                    value = opmlValue,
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
