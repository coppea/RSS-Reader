package cn.coppea.rssreader

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import cn.coppea.rssreader.core.network.HttpClientFactory
import cn.coppea.rssreader.core.security.AndroidKeystoreSecretStore
import cn.coppea.rssreader.core.security.SecretStore
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.feature.rss.RssClient
import cn.coppea.rssreader.feature.rss.RssFormatters
import cn.coppea.rssreader.feature.rss.RssStore
import cn.coppea.rssreader.feature.rss.SqliteLocalRssStorage
import cn.coppea.rssreader.feature.rss.SyncScheduler
import cn.coppea.rssreader.feature.update.AppUpdater
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicLong

data class SharedUrlEvent(
    val id: Long,
    val url: String,
    val rawText: String,
)

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nextSharedEventId = AtomicLong(1L)
    private val _sharedEvents = MutableStateFlow<SharedUrlEvent?>(null)
    val sharedEvents: StateFlow<SharedUrlEvent?> = _sharedEvents.asStateFlow()

    @Volatile
    var volumeScrollHandler: ((down: Boolean) -> Unit)? = null

    val secretStore: SecretStore = AndroidKeystoreSecretStore(appContext)
    val clipboardHelper: ClipboardHelper = ClipboardHelper(appContext)
    val httpClient: OkHttpClient = HttpClientFactory.createDefaultClient()
    val streamHttpClient: OkHttpClient = HttpClientFactory.createStreamClient(httpClient)
    val imageLoader: ImageLoader = ImageLoader.Builder(appContext)
        .okHttpClient { httpClient }
        .memoryCache {
            MemoryCache.Builder(appContext)
                .maxSizePercent(0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(appContext.cacheDir.resolve("image_cache"))
                .maxSizeBytes(64L * 1024L * 1024L)
                .build()
        }
        .crossfade(false)
        .build()

    val rssStore: RssStore = RssStore(
        context = appContext,
        secretStore = secretStore,
        api = RssClient(httpClient, streamHttpClient),
        storage = SqliteLocalRssStorage(appContext),
        onScheduleBackgroundSync = { intervalHours, wifiOnly ->
            SyncScheduler.schedule(appContext, intervalHours, wifiOnly)
        },
    )

    init {
        val prefs = rssStore.state.value.prefs
        syncScope.launch {
            SyncScheduler.schedule(appContext, prefs.bgSyncIntervalHours, prefs.offlineWifiOnly)
        }
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (rssStore.state.value.pendingSyncCount > 0 || rssStore.state.value.isOffline) {
                            syncScope.launch {
                                val flushed = rssStore.flushPendingMutations()
                                if (flushed > 0) {
                                    coroutineScope {
                                        val feedsDef = async { rssStore.reloadFeeds() }
                                        val tlDef = async { rssStore.reloadTimeline(showSpinner = false) }
                                        awaitAll(feedsDef, tlDef)
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    private val appVersion: Pair<String, Int> = readAppVersion(appContext)
    val appUpdater: AppUpdater = AppUpdater(
        context = appContext,
        baseClient = httpClient,
        localTag = appVersion.first,
        localVersionCode = appVersion.second,
    )

    fun publishSharedText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val extracted = RssFormatters.extractFirstUrl(clean) ?: clean
        _sharedEvents.value = SharedUrlEvent(
            id = nextSharedEventId.getAndIncrement(),
            url = extracted,
            rawText = clean,
        )
    }

    fun consumeSharedText(id: Long) {
        val cur = _sharedEvents.value ?: return
        if (cur.id == id) _sharedEvents.value = null
    }

    private fun readAppVersion(context: Context): Pair<String, Int> {
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()
        val rawName = pkgInfo?.versionName?.trim().orEmpty().ifEmpty { "1.00" }
        val tag = if (rawName.startsWith("V", ignoreCase = true)) rawName else "V$rawName"
        val code = pkgInfo?.let { PackageInfoCompat.getLongVersionCode(it).toInt() } ?: 1
        return tag to code
    }
}
