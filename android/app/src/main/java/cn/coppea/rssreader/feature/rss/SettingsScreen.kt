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
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixListIconTile
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixListStatusChip
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.feature.update.AppUpdater
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
            { MiuixListTrailingValue(trailingValue) }
        }
        else -> null
    }
    MiuixListRow(
        title = title,
        subtitle = subtitle,
        value = if (trailingValue != null) null else value,
        trailing = resolvedTrailing,
        leading = {
            MiuixListIconTile(
                containerColor = softTint(tone),
                contentColor = tone,
                size = 32.dp,
                cornerRadius = 9.dp,
            ) {
                AppIcon(icon, size = 16.dp, tint = tone)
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
    toast: AppToastState,
    onOpenServerSettings: () -> Unit,
    onOpenReadingSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenRules: () -> Unit,
    onOpenCacheSyncSettings: () -> Unit,
    onOpenRetentionSettings: () -> Unit,
    onOpenOpmlSettings: () -> Unit,
    onOpenUpdateSettings: () -> Unit,
) {
    val initialSummary = remember(store) { buildSettingsSummaryModel(store.state.value) }
    val summary by remember(store) {
        store.state
            .map(::buildSettingsSummaryModel)
            .distinctUntilChanged()
    }.collectAsState(initial = initialSummary)

    val scope = rememberCoroutineScope()
    var refreshingSummary by remember { mutableStateOf(false) }

    LaunchedEffect(summary.isReady) {
        if (summary.isReady) {
            store.refreshSettingsSummaries()
        }
    }

    val orange = appTone(AppTone.Orange)
    val green = appTone(AppTone.Green)
    val blue = appTone(AppTone.Blue)
    val indigo = appTone(AppTone.Indigo)
    val teal = appTone(AppTone.Teal)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)

    FeatureSettingsScaffold(title = "设置", largeTitle = true) {
        MiuixListSection(header = "连接") {
            SettingsNavRow(
                title = "服务器连接",
                icon = "server",
                tone = green,
                subtitle = when {
                    summary.isReady -> summary.serverHost
                    summary.initialConfigLoading -> "正在读取服务器配置…"
                    else -> "填写地址与 Token 后可开始阅读"
                },
                trailing = when {
                    summary.isReady -> {
                        {
                            MiuixListStatusChip(
                                text = "已连接",
                                containerColor = softTint(green),
                                contentColor = green,
                            )
                        }
                    }
                    summary.initialConfigLoading -> null
                    else -> {
                        {
                            MiuixListStatusChip(
                                text = "未连接",
                                containerColor = softTint(orange),
                                contentColor = orange,
                            )
                        }
                    }
                },
                onClick = onOpenServerSettings,
            )

            if (summary.isReady && summary.summaryError != null) {
                MiuixListRow(
                    title = "部分设置摘要读取失败，点此重试",
                    subtitle = summary.summaryError,
                    loading = refreshingSummary,
                    leading = {
                        MiuixListIconTile(
                            containerColor = softTint(orange),
                            contentColor = orange,
                            size = 32.dp,
                            cornerRadius = 9.dp,
                        ) {
                            AppIcon("refresh-cw", size = 16.dp, tint = orange)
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

        MiuixListSection(header = "阅读与内容") {
            SettingsNavRow(
                title = "阅读与交互",
                icon = "sliders-horizontal",
                tone = blue,
                value = summary.readingValue,
                onClick = onOpenReadingSettings,
            )
            if (summary.isReady) {
                SettingsNavRow(
                    title = "AI 总结与翻译",
                    icon = "sparkles",
                    tone = indigo,
                    value = if (summary.aiSummaryConfigured == true) "已配置" else null,
                    trailing = if (summary.aiSummaryConfigured == false) {
                        {
                            MiuixListStatusChip(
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
                    tone = blue,
                    value = summary.rulesValue,
                    onClick = onOpenRules,
                )
            }
        }

        if (summary.isReady) {
            MiuixListSection(header = "数据") {
                SettingsNavRow(
                    title = "离线缓存与同步",
                    icon = "database",
                    tone = teal,
                    value = summary.cacheSizeValue,
                    onClick = onOpenCacheSyncSettings,
                )
                SettingsNavRow(
                    title = "文章留存与清理",
                    icon = "trash-2",
                    tone = orange,
                    value = summary.retentionValue,
                    onClick = onOpenRetentionSettings,
                )
                SettingsNavRow(
                    title = "OPML 订阅迁移",
                    icon = "folder",
                    tone = amber,
                    value = summary.opmlValue,
                    onClick = onOpenOpmlSettings,
                )
            }
        }

        MiuixListSection(header = "关于") {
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
