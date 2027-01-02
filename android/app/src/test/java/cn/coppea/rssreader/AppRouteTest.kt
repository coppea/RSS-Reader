package cn.coppea.rssreader

import cn.coppea.rssreader.core.navigation.AppNavEntry
import cn.coppea.rssreader.core.navigation.AppRoute
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AppRouteTest {
    private val json = Json { encodeDefaults = true }

    @Test
    fun roundTripsAllRoutesThroughSerialization() {
        val routes: List<AppRoute> = listOf(
            AppRoute.Home,
            AppRoute.ScopedTimeline(feedId = 7L, group = "科技", filterWire = "unread", title = "某源"),
            AppRoute.ScopedTimeline(group = "资讯", title = "资讯"),
            AppRoute.ScopedTimeline(filterWire = "hidden", title = "规则隐藏"),
            AppRoute.Article(42L),
            AppRoute.ServerSettings,
            AppRoute.ReadingSettings,
            AppRoute.CacheSyncSettings,
            AppRoute.RetentionSettings,
            AppRoute.OpmlSettings,
            AppRoute.AiSettings,
            AppRoute.Rules,
            AppRoute.RuleEditor(null),
            AppRoute.RuleEditor(7L),
            AppRoute.RuleEditor(presetFeedId = 3L),
            AppRoute.RuleEditor(presetGroup = "科技"),
        )
        for (route in routes) {
            val encoded = json.encodeToString<AppRoute>(route)
            val decoded = json.decodeFromString<AppRoute>(encoded)
            assertEquals(route, decoded)
        }
    }

    @Test
    fun navEntriesRoundTripWithDuplicateRoutes() {
        // 同一路由可以在栈里出现多次：uid 不同即两个独立条目（miuix-nav 要求 contentKey 唯一）
        val entries: List<AppNavEntry> = listOf(
            AppNavEntry(uid = 0L, route = AppRoute.Home),
            AppNavEntry(uid = 1L, route = AppRoute.ScopedTimeline(feedId = 5L, title = "某源")),
            AppNavEntry(uid = 2L, route = AppRoute.Article(42L)),
            AppNavEntry(uid = 3L, route = AppRoute.ScopedTimeline(feedId = 5L, title = "某源")),
        )
        val encoded = json.encodeToString(entries)
        val decoded = json.decodeFromString<List<AppNavEntry>>(encoded)
        assertEquals(entries, decoded)
    }
}
