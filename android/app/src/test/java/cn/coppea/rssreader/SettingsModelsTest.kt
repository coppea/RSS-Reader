package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.AiSettingsPublicDto
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.LocalCacheStats
import cn.coppea.rssreader.feature.rss.ReaderPrefs
import cn.coppea.rssreader.feature.rss.RetentionStatusDto
import cn.coppea.rssreader.feature.rss.RssServerConfig
import cn.coppea.rssreader.feature.rss.RssUiState
import cn.coppea.rssreader.feature.rss.RuleDto
import cn.coppea.rssreader.feature.rss.buildSettingsSummaryModel
import cn.coppea.rssreader.feature.rss.isAiSummaryConfigured
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsModelsTest {
    @Test
    fun buildsSettingsSummaryModelWhenConnectedWithHostAndCounts() {
        val state = RssUiState(
            config = RssServerConfig(base = "https://rss.example.com/api", apiToken = "secret"),
            prefs = ReaderPrefs(defaultFilter = EntryFilter.ALL),
            feeds = listOf(
                FeedDto(id = 1L, url = "https://a.example/feed.xml", title = "A"),
                FeedDto(id = 2L, url = "https://b.example/feed.xml", title = "B"),
            ),
            rules = listOf(RuleDto(id = 1L, name = "r1"), RuleDto(id = 2L, name = "r2")),
            enabledRulesCount = 1,
            retentionSummary = RetentionStatusDto(retentionDays = 90, expirableEntries = 12),
            aiSettingsSummary = AiSettingsPublicDto(
                summaryBaseUrl = "https://api.openai.com/v1",
                summaryModels = "gpt-4o-mini",
            ),
            localCacheStats = LocalCacheStats(dbSizeBytes = 2048L),
            settingsSummaryError = "timeout",
        )

        val model = buildSettingsSummaryModel(state)
        assertTrue(model.isReady)
        assertEquals("rss.example.com", model.serverHost)
        assertEquals("timeout", model.summaryError)
        assertEquals(true, model.aiSummaryConfigured)
        assertEquals("1/2 启用", model.rulesValue)
        assertEquals("可清理 12 篇", model.retentionValue)
        assertEquals("2.0 KB", model.cacheSizeValue)
        assertEquals("默认全部", model.readingValue)
        assertEquals("2 个订阅源", model.opmlValue)
    }

    @Test
    fun buildsSettingsSummaryModelWhenDisconnectedOrLoading() {
        val disconnected = buildSettingsSummaryModel(
            RssUiState(
                config = RssServerConfig(base = "", apiToken = ""),
                initialConfigLoading = true,
                enabledRulesCount = 0,
                rules = emptyList(),
                retentionSummary = RetentionStatusDto(retentionDays = 0, expirableEntries = 0),
                settingsSummaryError = "   ",
            ),
        )
        assertFalse(disconnected.isReady)
        assertTrue(disconnected.initialConfigLoading)
        assertNull(disconnected.serverHost)
        assertNull(disconnected.summaryError)
        assertNull(disconnected.aiSummaryConfigured)
        assertEquals("未设置", disconnected.rulesValue)
        assertEquals("不自动清理", disconnected.retentionValue)
        assertEquals("默认未读", disconnected.readingValue)
        assertEquals("暂无订阅源", disconnected.opmlValue)
    }

    @Test
    fun checksAiSummaryConfiguredWithMultipleDelimitersAndOptionalKey() {
        assertNull(isAiSummaryConfigured(null))
        assertEquals(
            false,
            isAiSummaryConfigured(
                AiSettingsPublicDto(summaryBaseUrl = "https://api.openai.com/v1", summaryModels = " , \n "),
            ),
        )
        assertEquals(
            false,
            isAiSummaryConfigured(
                AiSettingsPublicDto(summaryBaseUrl = "  ", summaryModels = "gpt-4o-mini"),
            ),
        )
        assertEquals(
            true,
            isAiSummaryConfigured(
                AiSettingsPublicDto(
                    summaryBaseUrl = "http://localhost:11434/v1",
                    summaryHasApiKey = false,
                    summaryModels = ", qwen2.5:7b\n",
                ),
            ),
        )
    }
}
