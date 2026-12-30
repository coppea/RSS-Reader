package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.coppea.rssreader.RssApplication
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

            // 2. Incremental composite-cursor sync into local SQLite
            var cursor = storage.getSyncCursor(base)
            var syncedAnyPage = false
            for (pageIdx in 0 until 10) {
                val res = client.sync(
                    base = base,
                    token = token,
                    sinceTs = cursor.sinceTs,
                    sinceId = cursor.sinceId,
                    limit = 300,
                )
                val body = res.getOrNull() ?: break
                syncedAnyPage = true
                storage.replaceFeeds(body.feeds)
                if (body.entries.isNotEmpty()) {
                    storage.upsertEntries(body.entries)
                }
                val nextCursor = SyncCursor(body.nextSinceTs, body.nextSinceId)
                storage.setSyncCursor(base, nextCursor)
                val advanced = nextCursor.sinceTs > cursor.sinceTs ||
                    (nextCursor.sinceTs == cursor.sinceTs && nextCursor.sinceId > cursor.sinceId)
                cursor = nextCursor
                if (!body.hasMore || body.entries.isEmpty() || !advanced) {
                    break
                }
            }
            if (!syncedAnyPage) {
                return@use Result.retry()
            }

            // 3. Batch prefetch up to 20 uncached unread article bodies in a single request
            val uncachedIds = storage.getUncachedUnreadEntryIds(20)
            if (uncachedIds.isNotEmpty()) {
                client.getEntriesContents(base, token, uncachedIds)
                    .onSuccess { batch ->
                        if (batch.items.isNotEmpty()) {
                            storage.upsertEntryDetails(batch.items)
                        }
                    }
            }
            storage.pruneContents(maxArticles)
            storage.pruneEntries()
            Result.success()
        }
    }
}
