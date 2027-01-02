package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Immutable

@Immutable
internal data class SettingsSummaryModel(
    val isReady: Boolean,
    val initialConfigLoading: Boolean,
    val serverHost: String?,
    val summaryError: String?,
    val aiSummaryConfigured: Boolean?,
    val rulesValue: String?,
    val retentionValue: String?,
    val cacheSizeValue: String,
    val readingValue: String,
    val opmlValue: String,
)

/**
 * 与服务端 resolveSummaryEndpoint 同口径：BaseUrl 非空且至少一个模型；Key 可为空。
 * null = 摘要尚未加载，true = 已配置，false = 未配置。
 */
internal fun isAiSummaryConfigured(summary: AiSettingsPublicDto?): Boolean? =
    summary?.let { s ->
        val hasModel = s.summaryModels.split(',', '\n', '\r').any { it.isNotBlank() }
        s.summaryBaseUrl.isNotBlank() && hasModel
    }

internal fun buildSettingsSummaryModel(state: RssUiState): SettingsSummaryModel {
    val isReady = state.config.isReady
    val serverHost = if (isReady) {
        RssFormatters.hostOf(state.config.normalizedBase).ifEmpty { state.config.normalizedBase }
    } else {
        null
    }
    val enabledRules = state.enabledRulesCount
    val rulesValue = if (enabledRules == null) {
        null
    } else {
        val total = state.rules.size
        when {
            total == 0 -> "未设置"
            enabledRules >= total -> "$enabledRules 条启用"
            else -> "$enabledRules/$total 启用"
        }
    }
    val retentionValue = state.retentionSummary?.let { r ->
        when {
            r.expirableEntries > 0 -> "可清理 ${r.expirableEntries} 篇"
            r.retentionDays <= 0 -> "不自动清理"
            else -> "保留 ${r.retentionDays} 天"
        }
    }
    val readingValue = if (state.prefs.defaultFilter == EntryFilter.ALL) "默认全部" else "默认未读"
    val opmlValue = if (state.feeds.isEmpty()) "暂无订阅源" else "${state.feeds.size} 个订阅源"

    return SettingsSummaryModel(
        isReady = isReady,
        initialConfigLoading = state.initialConfigLoading,
        serverHost = serverHost,
        summaryError = state.settingsSummaryError?.takeIf { it.isNotBlank() },
        aiSummaryConfigured = isAiSummaryConfigured(state.aiSettingsSummary),
        rulesValue = rulesValue,
        retentionValue = retentionValue,
        cacheSizeValue = RssFormatters.formatBytes(state.localCacheStats.dbSizeBytes),
        readingValue = readingValue,
        opmlValue = opmlValue,
    )
}
