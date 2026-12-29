package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.network.HttpClientFactory
import cn.coppea.rssreader.core.security.AndroidKeystoreSecretStore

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

        val client = RssClient(HttpClientFactory.createDefaultClient())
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

            // 2. Refresh feeds & latest unread timeline into local SQLite
            client.getFeeds(base, token).onSuccess { storage.replaceFeeds(it) }
            val timelineRes = client.getTimeline(
                base = base,
                token = token,
                filter = EntryFilter.UNREAD,
                limit = 40,
            )
            if (timelineRes.isFailure) {
                return@use Result.retry()
            }
            timelineRes.onSuccess { storage.upsertEntries(it.items) }

            // 3. Prefetch up to 15 uncached unread article bodies and prune old caches
            val uncachedIds = storage.getUncachedUnreadEntryIds(15)
            for (id in uncachedIds) {
                client.getEntry(base, token, id)
                    .onSuccess { storage.upsertEntryDetail(it) }
            }
            storage.pruneContents(maxArticles)
            storage.pruneEntries()
            Result.success()
        }
    }
}
