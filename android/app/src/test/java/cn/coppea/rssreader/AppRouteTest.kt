package cn.coppea.rssreader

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
}
