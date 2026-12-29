package cn.coppea.rssreader.feature.rss

import cn.coppea.rssreader.core.network.BaseUrl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class FeedDto(
    val id: Long,
    val url: String,
    @SerialName("site_url") val siteUrl: String = "",
    val title: String,
    @SerialName("group_name") val groupName: String = "",
    @SerialName("icon_url") val iconUrl: String? = null,
    val enabled: Boolean = true,
    @SerialName("poll_interval_sec") val pollIntervalSec: Int = 1800,
    @SerialName("fetch_fulltext_on_ingest") val fetchFulltextOnIngest: Boolean = false,
    @SerialName("use_proxy") val useProxy: Boolean = false,
    @SerialName("last_fetched_at") val lastFetchedAt: Long? = null,
    @SerialName("next_fetch_at") val nextFetchAt: Long = 0L,
    @SerialName("consecutive_failures") val consecutiveFailures: Int = 0,
    @SerialName("last_error") val lastError: String? = null,
    @SerialName("unread_count") val unreadCount: Int = 0,
    @SerialName("total_count") val totalCount: Int = 0,
    @SerialName("created_at") val createdAt: Long = 0L,
)

@Serializable
data class RuleHitDto(
    val ruleId: Long = 0L,
    val ruleName: String = "",
    val summary: List<String> = emptyList(),
)

@Serializable
data class EntrySummaryDto(
    val id: Long,
    @SerialName("feed_id") val feedId: Long,
    @SerialName("feed_title") val feedTitle: String = "",
    @SerialName("feed_site_url") val feedSiteUrl: String = "",
    val url: String = "",
    val title: String = "",
    val author: String? = null,
    val snippet: String = "",
    @SerialName("published_at") val publishedAt: Long = 0L,
    @SerialName("fetched_at") val fetchedAt: Long = 0L,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val read: Boolean = false,
    val starred: Boolean = false,
    @SerialName("rule_state") val ruleState: String = "normal",
    val labels: List<String> = emptyList(),
    @SerialName("rule_hits") val ruleHits: List<RuleHitDto> = emptyList(),
    @SerialName("prefer_iframe") val preferIframe: Boolean = false,
    @SerialName("skip_ai") val skipAi: Boolean = false,
    @SerialName("auto_summary") val autoSummary: Boolean = false,
    @SerialName("auto_translate") val autoTranslate: Boolean = false,
    @SerialName("has_video") val hasVideo: Boolean = false,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("thumbnail_proxy_url") val thumbnailProxyUrl: String? = null,
    @SerialName("thumbnail_host") val thumbnailHost: String? = null,
    @SerialName("extraction_status") val extractionStatus: String = "none",
)

@Serializable
data class EntryDetailDto(
    val id: Long,
    @SerialName("feed_id") val feedId: Long,
    @SerialName("feed_title") val feedTitle: String = "",
    @SerialName("feed_site_url") val feedSiteUrl: String = "",
    val url: String = "",
    val title: String = "",
    val author: String? = null,
    val snippet: String = "",
    @SerialName("published_at") val publishedAt: Long = 0L,
    @SerialName("fetched_at") val fetchedAt: Long = 0L,
    @SerialName("updated_at") val updatedAt: Long = 0L,
    val read: Boolean = false,
    val starred: Boolean = false,
    @SerialName("rule_state") val ruleState: String = "normal",
    val labels: List<String> = emptyList(),
    @SerialName("rule_hits") val ruleHits: List<RuleHitDto> = emptyList(),
    @SerialName("prefer_iframe") val preferIframe: Boolean = false,
    @SerialName("skip_ai") val skipAi: Boolean = false,
    @SerialName("auto_summary") val autoSummary: Boolean = false,
    @SerialName("auto_translate") val autoTranslate: Boolean = false,
    @SerialName("has_video") val hasVideo: Boolean = false,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("thumbnail_proxy_url") val thumbnailProxyUrl: String? = null,
    @SerialName("thumbnail_host") val thumbnailHost: String? = null,
    @SerialName("extraction_status") val extractionStatus: String = "none",
    @SerialName("feed_html") val feedHtml: String = "",
    @SerialName("extracted_html") val extractedHtml: String? = null,
    @SerialName("plain_text") val plainText: String = "",
    @SerialName("extraction_error") val extractionError: String? = null,
)

@Serializable
data class TimelineResponseDto(
    val items: List<EntrySummaryDto> = emptyList(),
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val unreadTotal: Int = 0,
)

@Serializable
data class ExtractResponseDto(
    val status: String = "failed",
    val method: String = "none",
    val error: String? = null,
    @SerialName("extracted_html") val extractedHtml: String? = null,
    @SerialName("plain_text") val plainText: String = "",
)

@Serializable
data class EntryStateResponseDto(
    val id: Long,
    val read: Boolean,
    val starred: Boolean,
    @SerialName("updated_at") val updatedAt: Long = 0L,
)

@Serializable
data class MarkAllReadResponseDto(
    val updated: Int = 0,
)

@Serializable
data class RefreshFeedResultDto(
    val feedId: Long,
    val status: String = "ok",
    val added: Int = 0,
    val skipped: Int = 0,
    val error: String? = null,
)

@Serializable
data class RefreshAllResponseDto(
    val results: List<RefreshFeedResultDto> = emptyList(),
)

@Serializable
data class HealthResponseDto(
    val ok: Boolean = false,
    val uptimeSec: Long = 0L,
    val feedCount: Int = 0,
    val entryCount: Int = 0,
    val unreadCount: Int = 0,
    val dueFeedCount: Int = 0,
    val timestamp: Long = 0L,
)

@Serializable
data class SessionResponseDto(
    val authenticated: Boolean = false,
)

@Serializable
data class CreateFeedResponseDto(
    val feed: FeedDto,
    val refresh: RefreshFeedResultDto? = null,
)

@Serializable
data class OpmlImportResultDto(
    val added: Int = 0,
    val skipped: Int = 0,
    val total: Int = 0,
    val errors: List<String> = emptyList(),
)

@Serializable
data class SeedDefaultsResultDto(
    val added: Int = 0,
    val skipped: Int = 0,
)

@Serializable
data class RetentionStatusDto(
    val retentionDays: Int = 90,
    val lastPurgeAt: Long? = null,
    val totalEntries: Int = 0,
    val starredEntries: Int = 0,
    val expirableEntries: Int = 0,
)

@Serializable
data class PurgeResultDto(
    val deleted: Int = 0,
    val remaining: Int = 0,
    val retentionDays: Int = 90,
    val ranAt: Long = 0L,
)

@Serializable
data class RuleConditionDto(
    val field: String = "title",
    val op: String = "contains",
    val value: String = "",
    val caseSensitive: Boolean = false,
)

@Serializable
data class RuleMatchDto(
    val mode: String = "all",
    val conditions: List<RuleConditionDto> = emptyList(),
)

@Serializable
data class RuleRewriteDto(
    val target: String = "title",
    val pattern: String = "",
    val replacement: String = "",
    val isRegex: Boolean = false,
)

@Serializable
data class RuleActionsDto(
    val hide: Boolean = false,
    val collapse: Boolean = false,
    @SerialName("mark_read") val markRead: Boolean = false,
    val star: Boolean = false,
    val label: String? = null,
    @SerialName("prefer_iframe") val preferIframe: Boolean = false,
    @SerialName("auto_extract") val autoExtract: Boolean = false,
    @SerialName("skip_ai") val skipAi: Boolean = false,
    @SerialName("auto_summary") val autoSummary: Boolean = false,
    @SerialName("auto_translate") val autoTranslate: Boolean = false,
    val rewrites: List<RuleRewriteDto> = emptyList(),
)

@Serializable
data class RuleInputDto(
    val name: String,
    val scope: String = "global",
    val feedId: Long? = null,
    val groupName: String? = null,
    val priority: Int = 100,
    val enabled: Boolean = true,
    val match: RuleMatchDto = RuleMatchDto(mode = "any", conditions = emptyList()),
    val actions: RuleActionsDto = RuleActionsDto(),
    val replayAfter: Boolean = true,
)

@Serializable
data class RulePreviewSampleDto(
    val id: Long = 0L,
    @SerialName("feed_title") val feedTitle: String = "",
    val title: String = "",
    @SerialName("published_at") val publishedAt: Long = 0L,
)

@Serializable
data class RulePreviewResultDto(
    val checked: Int = 0,
    val matched: Int = 0,
    val samples: List<RulePreviewSampleDto> = emptyList(),
)

@Serializable
data class RuleDto(
    val id: Long,
    val name: String = "",
    val scope: String = "global",
    @SerialName("feed_id") val feedId: Long? = null,
    @SerialName("group_name") val groupName: String? = null,
    val priority: Int = 0,
    val enabled: Boolean = true,
    val match: RuleMatchDto = RuleMatchDto(),
    val actions: RuleActionsDto = RuleActionsDto(),
    @SerialName("updated_at") val updatedAt: Long = 0L,
)

@Serializable
data class RuleReplayResultDto(
    val processed: Int = 0,
    val hidden: Int = 0,
    val collapsed: Int = 0,
    val labeled: Int = 0,
    val preferIframe: Int = 0,
    val durationMs: Long = 0L,
)

@Serializable
data class RuleMutateResponseDto(
    val rule: RuleDto? = null,
    val replay: RuleReplayResultDto? = null,
    val ok: Boolean = true,
)

// M3 AI DTOs
@Serializable
data class AiSettingsPublicDto(
    val summaryBaseUrl: String = "",
    val summaryHasApiKey: Boolean = false,
    val summaryApiKeyPreview: String = "",
    val summaryModels: String = "",
    val summaryPromptExtra: String = "",
    val translateProvider: String = "bilibili",
    val translateBaseUrl: String = "https://index-translate.bilibili.com/v1",
    val translateHasApiKey: Boolean = false,
    val translateApiKeyPreview: String = "",
    val translateModel: String = "Index-Translate-9B",
    val targetLang: String = "zh-CN",
    val defaultTranslateDisplay: String = "bilingual",
)

@Serializable
data class UpdateAiSettingsInput(
    val summaryBaseUrl: String? = null,
    val summaryApiKey: String? = null,
    val clearSummaryApiKey: Boolean? = null,
    val summaryModels: String? = null,
    val summaryPromptExtra: String? = null,
    val translateProvider: String? = null,
    val translateBaseUrl: String? = null,
    val translateApiKey: String? = null,
    val clearTranslateApiKey: Boolean? = null,
    val translateModel: String? = null,
    val targetLang: String? = null,
    val defaultTranslateDisplay: String? = null,
)

@Serializable
data class AiTestResultDto(
    val ok: Boolean = false,
    val channel: String = "summary",
    val model: String? = null,
    val latencyMs: Long = 0L,
    val sample: String? = null,
    val error: String? = null,
)

@Serializable
data class AiSummaryPayloadDto(
    val markdown: String = "",
    val provider: String = "",
    val model: String = "",
    val cached: Boolean = false,
    val createdAt: Long = 0L,
)

@Serializable
data class AiTranslationPayloadDto(
    val title: String? = null,
    val blocks: Map<String, String> = emptyMap(),
    val provider: String = "",
    val model: String = "",
    val lang: String = "zh-CN",
    val cached: Boolean = false,
    val skippedSameLang: Boolean = false,
    val createdAt: Long = 0L,
)

@Serializable
data class AiEntryCacheResponseDto(
    val summary: AiSummaryPayloadDto? = null,
    val translation: AiTranslationPayloadDto? = null,
)

@Serializable
data class TranslatableBlockDto(
    val id: String,
    val text: String,
)

@Serializable
data class SseMetaDto(
    val provider: String = "",
    val model: String = "",
    val lang: String = "",
)

@Serializable
data class SseDeltaDto(
    val text: String = "",
)

@Serializable
data class SseTranslateStartDto(
    val total: Int = 0,
    val skipped: Int = 0,
    val lang: String = "",
    val provider: String = "",
    val model: String = "",
)

@Serializable
data class SseTranslateTitleDto(
    val text: String = "",
    val done: Int = 0,
    val total: Int = 0,
)

@Serializable
data class SseTranslateBlockDto(
    val id: String = "",
    val text: String = "",
    val done: Int = 0,
    val total: Int = 0,
)

enum class AiTranslateMode(val wire: String, val label: String) {
    ORIGINAL("original", "原文"),
    BILINGUAL("bilingual", "双语"),
    TRANSLATED("translated", "译文"),
    ;

    companion object {
        fun fromWire(value: String?): AiTranslateMode =
            entries.firstOrNull { it.wire == value } ?: BILINGUAL
    }
}

const val READ_LATER_FEED_URL = "internal://read-later"

@Serializable
data class SaveUrlResponseDto(
    val entry: EntryDetailDto,
    val created: Boolean = true,
    val feedId: Long = 0L,
)

@Serializable
data class BatchEntryStateResponseDto(
    val updated: Int = 0,
    val ids: List<Long> = emptyList(),
)

sealed interface SaveUrlOutcome {
    data class Saved(val entry: EntryDetailDto, val created: Boolean) : SaveUrlOutcome
    data class QueuedOffline(val url: String) : SaveUrlOutcome
}

@Serializable
data class ErrorResponseDto(
    val error: String? = null,
)

@Serializable
data class RssCacheSnapshot(
    val feeds: List<FeedDto> = emptyList(),
    val entries: List<EntrySummaryDto> = emptyList(),
    val unreadTotal: Int = 0,
    val filterWire: String = "unread",
    val savedAt: Long = 0L,
)

enum class EntryFilter(val wire: String, val label: String) {
    UNREAD("unread", "未读"),
    ALL("all", "全部"),
    STARRED("starred", "星标"),
    HIDDEN("hidden", "隐藏"),
    ;

    companion object {
        fun fromWire(value: String?): EntryFilter =
            entries.firstOrNull { it.wire == value } ?: UNREAD
    }
}

enum class SwipeGestureAction(val wire: String, val label: String) {
    TOGGLE_READ("toggle_read", "切换已读/未读"),
    TOGGLE_STAR("toggle_star", "切换星标"),
    OPEN_BROWSER("open_browser", "内置浏览器打开"),
    NONE("none", "关闭"),
    ;

    companion object {
        fun fromWire(value: String?, default: SwipeGestureAction = TOGGLE_READ): SwipeGestureAction =
            entries.firstOrNull { it.wire == value } ?: default
    }
}

data class ReaderPrefs(
    val fontSizeSp: Int = 16,
    val lineHeight: Float = 1.75f,
    val showThumbnails: Boolean = true,
    val defaultFilter: EntryFilter = EntryFilter.UNREAD,
    val volumeKeyScroll: Boolean = false,
    val useCustomTabsForLinks: Boolean = true,
    val originalPageInCustomTabs: Boolean = false,
    val rightSwipeAction: SwipeGestureAction = SwipeGestureAction.TOGGLE_READ,
    val leftSwipeAction: SwipeGestureAction = SwipeGestureAction.TOGGLE_STAR,
    val markReadOnScroll: Boolean = false,
    val swipeArticleNav: Boolean = true,
    val bgSyncIntervalHours: Int = 2,
    val offlineWifiOnly: Boolean = true,
    val offlineMaxArticles: Int = 200,
) {
    companion object {
        val FONT_SIZES = listOf(14, 16, 18, 20)
        val LINE_HEIGHTS = listOf(1.55f, 1.75f, 1.95f)
        val LINE_HEIGHT_LABELS = listOf("紧凑", "舒适", "宽松")
        val BG_SYNC_INTERVALS = listOf(0, 1, 2, 6)
        val BG_SYNC_LABELS = listOf("关闭", "每 1 小时", "每 2 小时", "每 6 小时")
        val OFFLINE_MAX_OPTIONS = listOf(100, 200, 500)
        val OFFLINE_MAX_LABELS = listOf("100 篇", "200 篇", "500 篇")
    }
}

data class RssServerConfig(
    val base: String = "",
    val apiToken: String = "",
) {
    val normalizedBase: String = BaseUrl.normalize(base)
    val isReady: Boolean = normalizedBase.isNotEmpty() && apiToken.isNotBlank()
}

data class ConnectionCheckResult(
    val health: HealthResponseDto,
    val authenticated: Boolean,
)

object RssFormatters {
    fun relativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "刚刚"
            diffSec < 3600L -> "${diffSec / 60L} 分钟前"
            diffSec < 86_400L -> "${diffSec / 3600L} 小时前"
            diffSec < 7L * 86_400L -> "${diffSec / 86_400L} 天前"
            else -> {
                val fmt = SimpleDateFormat("MM-dd", Locale.CHINA)
                fmt.format(Date(timestampMs))
            }
        }
    }

    fun hostOf(rawUrl: String?): String {
        val s = rawUrl?.trim().orEmpty()
        if (s.isEmpty()) return ""
        return runCatching { URI(s).host.orEmpty() }.getOrDefault("")
    }

    fun resolveServerUrl(base: String, rawOrRelative: String?): String? {
        val s = rawOrRelative?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            return s
        }
        val cleanBase = base.trimEnd('/')
        if (cleanBase.isEmpty()) return null
        return if (s.startsWith("/")) "$cleanBase$s" else "$cleanBase/$s"
    }

    fun displayFeedName(feedTitle: String, feedSiteUrl: String): String {
        val clean = feedTitle.trim()
        if (clean.isNotEmpty()) return clean
        return hostOf(feedSiteUrl).ifEmpty { "订阅源" }
    }

    private val URL_RE = Regex("""https?://[^\s<>"'，。；！？、）)]+""", RegexOption.IGNORE_CASE)

    fun extractFirstUrl(text: String): String? =
        URL_RE.find(text)?.value?.trimEnd('.', ',', ';', ')', ']')

    private val FEED_PATH_RE = Regex("""(/feed/?$|/rss(\.xml)?/?$|/atom(\.xml)?/?$|\.(xml|rss|atom)(\?|$)|/feeds?/.*\.xml)""", RegexOption.IGNORE_CASE)

    fun looksLikeFeedUrl(rawUrl: String): Boolean {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return false
        return FEED_PATH_RE.containsMatchIn(clean)
    }

    fun extractSharedTitle(rawText: String, extractedUrl: String): String? {
        val clean = rawText.trim()
        if (clean.isEmpty() || clean == extractedUrl.trim()) return null
        val withoutUrl = clean.replace(extractedUrl, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('|', '-', '—', '·', ':', '：', '「', '」')
            .trim()
        return withoutUrl.takeIf { it.length in 2..120 }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.CHINA, "%.1f KB", safe / 1024.0)
            else -> String.format(Locale.CHINA, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }
}

/**
 * Resolves the initial reader view mode (0 = Feed, 1 = Extracted fulltext, 2 = Original iframe):
 * 1. Explicit per-entry mode chosen by the user (fallback to 0 if iframe has no URL)
 * 2. Per-feed default mode saved by the user (fallback to 0 if iframe has no URL)
 * 3. Rule-forced `preferIframe` (when URL exists)
 * 4. Feed configured with `fetch_fulltext_on_ingest` and extraction succeeded
 * 5. Default to Feed (0)
 */
fun resolveInitialArticleMode(
    entry: EntryDetailDto,
    feedFetchFulltext: Boolean,
    savedMode: Int?,
    feedDefaultMode: Int? = null,
): Int {
    if (savedMode != null && savedMode in 0..2) {
        return if (savedMode == 2 && entry.url.isBlank()) 0 else savedMode
    }
    if (feedDefaultMode != null && feedDefaultMode in 0..2) {
        return if (feedDefaultMode == 2 && entry.url.isBlank()) 0 else feedDefaultMode
    }
    if (entry.preferIframe && entry.url.isNotBlank()) return 2
    if (feedFetchFulltext && entry.extractionStatus == "ok" && !entry.extractedHtml.isNullOrBlank()) return 1
    return 0
}
