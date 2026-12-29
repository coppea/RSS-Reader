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
            AppRoute.Timeline,
            AppRoute.Feeds,
            AppRoute.Article(42L),
            AppRoute.Settings,
            AppRoute.AiSettings,
            AppRoute.Rules,
        )
        for (route in routes) {
            val encoded = json.encodeToString<AppRoute>(route)
            val decoded = json.decodeFromString<AppRoute>(encoded)
            assertEquals(route, decoded)
        }
    }
}
