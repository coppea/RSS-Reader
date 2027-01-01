package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.DEFAULT_FEED_GROUP
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.feedGroupKey
import cn.coppea.rssreader.feature.rss.groupFeedNames
import cn.coppea.rssreader.feature.rss.groupFeedsForDisplay
import cn.coppea.rssreader.feature.rss.groupFilterChips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedGroupingTest {
    private fun feed(id: Long, title: String, group: String = ""): FeedDto =
        FeedDto(id = id, url = "https://example.com/$id.xml", title = title, groupName = group)

    @Test
    fun blankAndPaddedGroupNamesFallBackAndTrim() {
        assertEquals(DEFAULT_FEED_GROUP, feedGroupKey(feed(1, "a", "")))
        assertEquals(DEFAULT_FEED_GROUP, feedGroupKey(feed(2, "b", "   ")))
        assertEquals("科技", feedGroupKey(feed(3, "c", " 科技 ")))
    }

    @Test
    fun groupsAreSortedByChineseCollationAndDefaultStaysLast() {
        val feeds = listOf(
            feed(1, "源1", ""),
            feed(2, "源2", "生活"),
            feed(3, "源3", "科技"),
            feed(4, "源4", "默认"),
            feed(5, "源5", "科技"),
        )
        assertEquals(listOf("科技", "生活", "默认"), groupFeedNames(feeds))
        val grouped = groupFeedsForDisplay(feeds)
        assertEquals(listOf("科技", "生活", "默认"), grouped.keys.toList())
        assertEquals(listOf(3L, 5L), grouped.getValue("科技").map { it.id })
        assertEquals(listOf(1L, 4L), grouped.getValue("默认").map { it.id })
    }

    @Test
    fun onlyDefaultGroupKeepsItsPosition() {
        val feeds = listOf(feed(1, "a", "  "), feed(2, "b", "默认"))
        assertEquals(listOf("默认"), groupFeedNames(feeds))
        assertEquals(listOf("默认"), groupFeedsForDisplay(feeds).keys.toList())
    }

    @Test
    fun groupFilterChipsPutAllFirstInGroupOrderAndSumUnread() {
        val feeds = listOf(
            feed(1, "源1", "").copy(unreadCount = 96),
            feed(2, "源2", "新闻").copy(unreadCount = 20),
            feed(3, "源3", "新闻").copy(unreadCount = 3),
            feed(4, "源4", "博客").copy(unreadCount = 9),
        )
        val chips = groupFilterChips(feeds)
        assertEquals(listOf("全部分组", "博客", "新闻", "默认"), chips.map { it.title })
        assertEquals(listOf(null, "博客", "新闻", "默认"), chips.map { it.group })
        assertEquals(listOf(128, 9, 23, 96), chips.map { it.unreadCount })
        // 「全部分组」恒等于各分组之和（阅读页用这个保证胶囊数字对得上账）
        assertEquals(chips.first().unreadCount, chips.drop(1).sumOf { it.unreadCount })
    }

    @Test
    fun groupFilterChipsAppearOnlyWithAtLeastTwoGroups() {
        assertTrue(groupFilterChips(emptyList()).isEmpty())
        assertTrue(groupFilterChips(listOf(feed(1, "a", ""), feed(2, "b", "默认"))).isEmpty())
        assertTrue(groupFilterChips(listOf(feed(1, "a", "博客"))).isEmpty())

        val twoGroups = groupFilterChips(listOf(feed(1, "a", ""), feed(2, "b", "博客").copy(unreadCount = 4)))
        assertEquals(listOf("全部分组", "博客", "默认"), twoGroups.map { it.title })
        assertEquals(listOf(4, 4, 0), twoGroups.map { it.unreadCount })
    }
}
