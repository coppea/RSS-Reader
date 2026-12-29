package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.coppea.rssreader.RssApplication
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.network.HttpClientFactory
import cn.coppea.rssreader.core.security.AndroidKeystoreSecretStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class BackgroundSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val secretStore = AndroidKeystoreSecretStore(applicationContext).scoped("rss_server")
        val base = runCatching { BaseUrl.normalize(secretStore.get("base_url").orEmpty()) }.getOrDefault("")
        val token = runCatching { secretStore.get("app_token").orEmpty().trim() }.getOrDefault("")
        if (base.isEmpty() || token.isEmpty()) {
            return Result.success()
        }

        val prefs = applicationContext.getSharedPreferences("rss_reader_prefs_v1", Context.MODE_PRIVATE)
        val maxArticles = prefs.getInt("offline_max_articles", 200).coerceIn(50, 1000)

        val sharedHttp = (applicationContext as? RssApplication)?.container?.httpClient
            ?: HttpClientFactory.createDefaultClient()
        val client = RssClient(sharedHttp)
        return SqliteLocalRssStorage(applicationContext).use { storage ->
            // 1. Flush queued offline mutations first
            val replay = OfflineMutationReplayer.replayPending(
                storage = storage,
                api = client,
                base = base,
                token = token,
            )
            if (replay.hitOfflineError) {
                return@use Result.retry()
            }

            // 2. Refresh feeds & latest unread timeline concurrently into local SQLite
            val timelineRes = coroutineScope {
                val feedsJob = async { client.getFeeds(base, token) }
                val tlJob = async {
                    client.getTimeline(
                        base = base,
                        token = token,
                        filter = EntryFilter.UNREAD,
                        limit = 40,
                    )
                }
                feedsJob.await().onSuccess { storage.replaceFeeds(it) }
                tlJob.await()
            }
            if (timelineRes.isFailure) {
                return@use Result.retry()
            }
            timelineRes.onSuccess { storage.upsertEntries(it.items) }

            // 3. Prefetch up to 15 uncached unread article bodies with bounded concurrency (4)
            val uncachedIds = storage.getUncachedUnreadEntryIds(15)
            if (uncachedIds.isNotEmpty()) {
                val sem = Semaphore(4)
                val details = coroutineScope {
                    uncachedIds.map { id ->
                        async {
                            sem.withPermit {
                                client.getEntry(base, token, id).getOrNull()
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                for (detail in details) {
                    storage.upsertEntryDetail(detail)
                }
            }
            storage.pruneContents(maxArticles)
            storage.pruneEntries()
            Result.success()
        }
    }
}
