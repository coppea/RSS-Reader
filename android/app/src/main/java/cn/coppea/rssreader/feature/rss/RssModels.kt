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
    ;

    companion object {
        fun fromWire(value: String?): EntryFilter =
            entries.firstOrNull { it.wire == value } ?: UNREAD
    }
}

data class ReaderPrefs(
    val fontSizeSp: Int = 16,
    val lineHeight: Float = 1.75f,
    val showThumbnails: Boolean = true,
    val defaultFilter: EntryFilter = EntryFilter.UNREAD,
) {
    companion object {
        val FONT_SIZES = listOf(14, 16, 18, 20)
        val LINE_HEIGHTS = listOf(1.55f, 1.75f, 1.95f)
        val LINE_HEIGHT_LABELS = listOf("紧凑", "舒适", "宽松")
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
}
