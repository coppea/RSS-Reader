package cn.coppea.rssreader

import cn.coppea.rssreader.core.security.SecretStore
import cn.coppea.rssreader.feature.rss.EntryFilter
import cn.coppea.rssreader.feature.rss.FeedDto
import cn.coppea.rssreader.feature.rss.RssClient
import cn.coppea.rssreader.feature.rss.RssServerConfig
import cn.coppea.rssreader.feature.rss.RssStore
import cn.coppea.rssreader.feature.rss.RssUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class StartupConfigTest {

    private fun newClient(): RssClient {
        val http = OkHttpClient.Builder().build()
        return RssClient(http, http)
    }

    @Test
    fun homeTabChromeOnlyDependsOnBadgeAndFeedErrors() {
        val notReady = RssUiState(unreadTotal = 8)
        assertNull(homeTabChromeFor(notReady).unreadBadge)
        assertFalse(homeTabChromeFor(notReady).hasFeedError)

        val ready = RssServerConfig(base = "https://rss.example.com", apiToken = "t")
        assertNull(homeTabChromeFor(RssUiState(config = ready, unreadTotal = 0)).unreadBadge)
        assertEquals("5", homeTabChromeFor(RssUiState(config = ready, unreadTotal = 5)).unreadBadge)
        assertEquals("99+", homeTabChromeFor(RssUiState(config = ready, unreadTotal = 120)).unreadBadge)

        val withError = RssUiState(
            config = ready,
            feeds = listOf(FeedDto(id = 1, url = "https://a.example/rss", title = "A", lastError = "timeout")),
        )
        assertTrue(homeTabChromeFor(withError).hasFeedError)
        val okFeed = RssUiState(
            config = ready,
            feeds = listOf(FeedDto(id = 1, url = "https://a.example/rss", title = "A")),
        )
        assertFalse(homeTabChromeFor(okFeed).hasFeedError)
    }

    @Test
    fun deferredSecretLoadResolvesSavedConfigOffConstructor() = runBlocking {
        val secrets = InMemorySecretStore()
        val base = "https://rss.example.com"
        secrets.set(RssStore.SECRET_SCOPE, RssStore.KEY_BASE, base)
        secrets.set(RssStore.SECRET_SCOPE, RssStore.KEY_TOKEN, "token-1")
        val store = RssStore(
            prefsStore = InMemoryRssPrefsStore(),
            secretStore = secrets,
            api = newClient(),
            storage = InMemoryLocalRssStorage(),
            legacyCacheFile = null,
            ioDispatcher = Dispatchers.IO,
            deferSecretLoad = true,
        )
        // 构造返回时 config 尚未解密完成（不阻塞主线程），但偏好已同步load
        assertEquals(EntryFilter.UNREAD, store.state.value.filter)

        val settled = withTimeout(5_000) {
            store.state.first { !it.initialConfigLoading }
        }
        assertEquals(base, settled.config.normalizedBase)
        assertEquals("token-1", settled.config.apiToken)
        assertTrue(settled.config.isReady)
        assertNull(settled.configError)
    }

    @Test
    fun saveConfigDuringDeferredSecretLoadIsNotOverwritten() = runBlocking {
        val getStarted = CountDownLatch(1)
        val releaseGet = CountDownLatch(1)
        val secrets = object : SecretStore {
            private val values = LinkedHashMap<String, String?>()
            override fun get(scope: String, key: String): String? {
                getStarted.countDown()
                releaseGet.await(5, TimeUnit.SECONDS)
                return values["$scope::$key"]
            }

            override fun set(scope: String, key: String, value: String) {
                values["$scope::$key"] = value
            }

            override fun remove(scope: String, key: String) {
                values.remove("$scope::$key")
            }

            override fun writeAtomic(scope: String, entries: Map<String, String?>) {
                for ((k, v) in entries) {
                    if (v == null) values.remove("$scope::$k") else values["$scope::$k"] = v
                }
            }

            override fun clearScope(scope: String) {
                values.keys.removeAll { it.startsWith("$scope::") }
            }
        }
        val store = RssStore(
            prefsStore = InMemoryRssPrefsStore(),
            secretStore = secrets,
            api = newClient(),
            storage = InMemoryLocalRssStorage(),
            legacyCacheFile = null,
            ioDispatcher = Dispatchers.IO,
            deferSecretLoad = true,
        )
        assertTrue(store.state.value.initialConfigLoading)
        assertTrue(getStarted.await(5, TimeUnit.SECONDS))

        assertTrue(store.saveConfig("http://127.0.0.1:9", "new-token").isSuccess)
        releaseGet.countDown()

        val settled = withTimeout(5_000) {
            store.state.first { !it.initialConfigLoading }
        }
        assertEquals("new-token", settled.config.apiToken)
        assertEquals("http://127.0.0.1:9", settled.config.normalizedBase)
        assertFalse(settled.initialConfigLoading)
    }
}
