package cn.coppea.rssreader.feature.rss

import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.ui.LoadMoreState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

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
data class SyncResponseDto(
    val feeds: List<FeedDto> = emptyList(),
    val entries: List<EntrySummaryDto> = emptyList(),
    val nextSinceTs: Long = 0L,
    val nextSinceId: Long = 0L,
    val hasMore: Boolean = false,
    val unreadTotal: Int = 0,
    val serverTime: Long = 0L,
)

@Serializable
data class BatchEntryContentsResponseDto(
    val items: List<EntryDetailDto> = emptyList(),
    val missingIds: List<Long> = emptyList(),
)

data class SyncCursor(
    val sinceTs: Long = 0L,
    val sinceId: Long = 0L,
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
    val ids: List<Long> = emptyList(),
)

@Serializable
data class GroupRenameApiResponseDto(
    val feedsUpdated: Int = 0,
    val rulesUpdated: Int = 0,
    val feeds: List<FeedDto> = emptyList(),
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
data class RuleActionsDto(
    val hide: Boolean = false,
    val collapse: Boolean = false,
    @SerialName("mark_read") val markRead: Boolean = false,
    val star: Boolean = false,
    val label: String? = null,
    @SerialName("auto_extract") val autoExtract: Boolean = false,
    @SerialName("skip_ai") val skipAi: Boolean = false,
    @SerialName("auto_summary") val autoSummary: Boolean = false,
    @SerialName("auto_translate") val autoTranslate: Boolean = false,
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
    val asyncReplay: Boolean = false,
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
    val durationMs: Long = 0L,
)

@Serializable
data class RuleMutateResponseDto(
    val rule: RuleDto? = null,
    val replay: RuleReplayResultDto? = null,
    val ok: Boolean = true,
    val replayQueued: Boolean = false,
)

// M3 AI DTOs
@Serializable
data class AiSettingsPublicDto(
    val summaryBaseUrl: String = "",
    val summaryHasApiKey: Boolean = false,
    val summaryApiKeyPreview: String = "",
    val summaryModels: String = "",
    val summaryPromptExtra: String = "",
    val summaryBackground: Boolean = false,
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
    val summaryBackground: Boolean? = null,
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
}

@Serializable
data class BatchEntryStateResponseDto(
    val updated: Int = 0,
    val ids: List<Long> = emptyList(),
)

@Serializable
data class ErrorResponseDto(
    val error: String? = null,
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

data class ReaderPrefs(
    val showThumbnails: Boolean = true,
    val defaultFilter: EntryFilter = EntryFilter.UNREAD,
    val volumeKeySwitch: Boolean = false,
    val articleFontSizeSp: Int = DEFAULT_ARTICLE_FONT_SIZE_SP,
    val articleLineHeight: Float = DEFAULT_ARTICLE_LINE_HEIGHT,
    val bgSyncIntervalHours: Int = 2,
    val offlineWifiOnly: Boolean = true,
    val offlineMaxArticles: Int = 200,
    val updateProxyCustomUrl: String = "",
) {
    companion object {
        const val DEFAULT_ARTICLE_FONT_SIZE_SP = 16
        const val MIN_ARTICLE_FONT_SIZE_SP = 14
        const val MAX_ARTICLE_FONT_SIZE_SP = 22
        val FONT_SIZE_OPTIONS = (MIN_ARTICLE_FONT_SIZE_SP..MAX_ARTICLE_FONT_SIZE_SP).toList()
        val FONT_SIZE_LABELS = FONT_SIZE_OPTIONS.map { "${it}sp" }

        const val DEFAULT_ARTICLE_LINE_HEIGHT = 1.75f
        val LINE_HEIGHT_OPTIONS = listOf(1.55f, 1.75f, 1.95f)
        val LINE_HEIGHT_LABELS = listOf("紧凑", "舒适", "宽松")

        fun lineHeightIndex(value: Float): Int =
            LINE_HEIGHT_OPTIONS.indices.minByOrNull { idx -> abs(LINE_HEIGHT_OPTIONS[idx] - value) } ?: 1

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
    private val MONTH_DAY_FMT = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd", Locale.CHINA)
    }

    fun relativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "刚刚"
            diffSec < 3600L -> "${diffSec / 60L} 分钟前"
            diffSec < 86_400L -> "${diffSec / 3600L} 小时前"
            diffSec < 7L * 86_400L -> "${diffSec / 86_400L} 天前"
            else -> MONTH_DAY_FMT.get()?.format(Date(timestampMs)).orEmpty()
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
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }
}

/**
 * Single-view reader: the extracted body wins whenever it exists (kept even if a later
 * re-extract failed), otherwise the feed-provided content is shown.
 */
fun articleHasExtractedBody(entry: EntryDetailDto?): Boolean =
    !entry?.extractedHtml.isNullOrBlank()

fun resolveArticleBodySource(entry: EntryDetailDto?): String =
    if (articleHasExtractedBody(entry)) "extracted" else "feed"

fun resolveArticleBody(entry: EntryDetailDto?): String =
    if (articleHasExtractedBody(entry)) entry?.extractedHtml.orEmpty() else entry?.feedHtml.orEmpty()

fun canEditArticleFeed(feed: FeedDto?): Boolean = feed != null

fun formatFindMatchCounter(activeMatchOrdinal: Int, totalMatches: Int): String =
    if (totalMatches <= 0) {
        "0/0"
    } else {
        "${(activeMatchOrdinal + 1).coerceIn(1, totalMatches)}/$totalMatches"
    }

/** Maps timeline/list loading flags to the shared [cn.coppea.rssreader.core.ui.LoadMoreState]. */
fun resolveLoadMoreState(
    loadingFirstPage: Boolean,
    loadingMore: Boolean,
    loadMoreError: String?,
    hasMore: Boolean,
): LoadMoreState = when {
    loadingFirstPage || loadingMore -> LoadMoreState.Loading
    !loadMoreError.isNullOrBlank() -> LoadMoreState.Failed(loadMoreError.orEmpty())
    hasMore -> LoadMoreState.Idle
    else -> LoadMoreState.End
}

/** 未分组 / 空分组名的订阅源统一归到这个虚拟分组，排序时固定放在最后。 */
const val DEFAULT_FEED_GROUP = "默认"

fun feedGroupKey(feed: FeedDto): String = feed.groupName.trim().ifEmpty { DEFAULT_FEED_GROUP }

/** 订阅源涉及的分组名：按中文排序，「默认」固定最后。 */
fun groupFeedNames(feeds: List<FeedDto>): List<String> {
    val names = feeds.map(::feedGroupKey).distinct()
    val collator = Collator.getInstance(Locale.CHINA)
    val sorted = names
        .filter { it != DEFAULT_FEED_GROUP }
        .sortedWith(Comparator { a, b -> collator.compare(a, b) })
    return if (DEFAULT_FEED_GROUP in names) sorted + DEFAULT_FEED_GROUP else sorted
}

/** 把订阅源按分组归并，分组顺序同 [groupFeedNames]（中文排序，「默认」固定最后）。 */
fun groupFeedsForDisplay(feeds: List<FeedDto>): Map<String, List<FeedDto>> {
    val grouped = feeds.groupBy(::feedGroupKey)
    val ordered = LinkedHashMap<String, List<FeedDto>>()
    for (name in groupFeedNames(feeds)) {
        grouped[name]?.let { ordered[name] = it }
    }
    return ordered
}

/**
 * 阅读页顶部「分组筛选」胶囊的一颗：`group == null` 表示最前面的「全部」。
 * 未读数是该分组下各订阅源 `unreadCount` 之和（离线也算得出来），所以「全部」正好等于各组之和。
 */
data class GroupFilterChip(
    val group: String?,
    val title: String,
    val unreadCount: Int,
)

/**
 * 生成阅读页胶囊行：至少有两个分组才返回（只有「默认」一组时「全部」和「默认」完全等价，胶囊没有意义）；
 * 顺序固定为「全部」+ [groupFeedNames]（中文排序，「默认」固定最后）。
 */
fun groupFilterChips(feeds: List<FeedDto>): List<GroupFilterChip> {
    val names = groupFeedNames(feeds)
    if (names.size < 2) return emptyList()
    val unreadByGroup = feeds.groupBy(::feedGroupKey).mapValues { (_, list) -> list.sumOf { it.unreadCount } }
    return buildList {
        add(GroupFilterChip(group = null, title = "全部分组", unreadCount = unreadByGroup.values.sum()))
        for (name in names) {
            add(GroupFilterChip(group = name, title = name, unreadCount = unreadByGroup[name] ?: 0))
        }
    }
}

/** [RssStore.renameGroup] 的结果：搬动的订阅源数、同步更新的分组规则数、未更新成功的规则数。 */
data class GroupRenameResult(
    val feedsUpdated: Int,
    val rulesUpdated: Int,
    val rulesFailed: Int,
)
