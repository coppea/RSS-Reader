package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale

@Immutable
internal data class FeedRowModel(
    val feed: FeedDto,
    val displayTitle: String,
    val subtitle: String,
    val iconUrl: String?,
    val badgeText: String,
    val toneIndex: Int,
    val hasError: Boolean,
    val unreadCount: Int,
)

@Immutable
internal data class FeedGroupSectionModel(
    val name: String,
    val feeds: ImmutableList<FeedRowModel>,
    val unreadCount: Int,
    val feedCount: Int,
    val isDefault: Boolean,
)

@Immutable
internal data class FeedsDisplayModel(
    val groups: ImmutableList<FeedGroupSectionModel>,
    val errorFeeds: ImmutableList<FeedRowModel>,
    val totalUnread: Int,
    val totalFeedCount: Int,
)

internal fun feedBadgeInitial(displayTitle: String): String {
    val clean = displayTitle.trim()
    if (clean.isEmpty()) return "R"
    val ch = clean.firstOrNull { it.isLetterOrDigit() } ?: clean.first()
    return if (ch in 'a'..'z') ch.toString().uppercase(Locale.US) else ch.toString()
}

internal fun buildFeedRowModel(
    feed: FeedDto,
    serverBase: String,
    nowMs: Long = System.currentTimeMillis(),
): FeedRowModel {
    val displayTitle = RssFormatters.displayFeedName(feed.title, feed.siteUrl)
    val subtitle = when {
        !feed.lastError.isNullOrBlank() -> "错误：${feed.lastError}"
        !feed.enabled -> "已暂停定时更新"
        feed.lastFetchedAt != null -> "更新于 ${RssFormatters.relativeTime(feed.lastFetchedAt, nowMs)}"
        else -> feed.url
    }
    return FeedRowModel(
        feed = feed,
        displayTitle = displayTitle,
        subtitle = subtitle,
        iconUrl = RssFormatters.resolveServerUrl(serverBase, feed.iconUrl),
        badgeText = feedBadgeInitial(displayTitle),
        toneIndex = (feed.id.hashCode() and 0x7fffffff) % 6,
        hasError = !feed.lastError.isNullOrBlank(),
        unreadCount = feed.unreadCount,
    )
}

internal fun buildFeedsDisplayModel(
    feeds: List<FeedDto>,
    serverBase: String,
    nowMs: Long = System.currentTimeMillis(),
): FeedsDisplayModel {
    val grouped = groupFeedsForDisplay(feeds)
    val groups = ArrayList<FeedGroupSectionModel>(grouped.size)
    val errorFeeds = ArrayList<FeedRowModel>()
    var totalUnread = 0
    var totalFeedCount = 0

    for ((name, groupList) in grouped) {
        val rows = ArrayList<FeedRowModel>(groupList.size)
        var groupUnread = 0
        for (feed in groupList) {
            val row = buildFeedRowModel(feed, serverBase, nowMs)
            rows.add(row)
            groupUnread += row.unreadCount
            if (row.hasError) {
                errorFeeds.add(row)
            }
        }
        groups.add(
            FeedGroupSectionModel(
                name = name,
                feeds = rows.toImmutableList(),
                unreadCount = groupUnread,
                feedCount = rows.size,
                isDefault = name == DEFAULT_FEED_GROUP,
            ),
        )
        totalUnread += groupUnread
        totalFeedCount += rows.size
    }

    return FeedsDisplayModel(
        groups = groups.toImmutableList(),
        errorFeeds = errorFeeds.toImmutableList(),
        totalUnread = totalUnread,
        totalFeedCount = totalFeedCount,
    )
}

internal fun validateRenameGroupInput(
    target: String,
    rawInput: String,
    existingGroups: List<String>,
): String? {
    val next = rawInput.trim()
    return when {
        next.isEmpty() -> "分组名称不能为空"
        next == target -> "新名称与原分组相同"
        next == DEFAULT_FEED_GROUP -> "「默认」是保留分组名，请换一个名称"
        existingGroups.any { it == next } -> "已存在同名分组"
        else -> null
    }
}
