package cn.coppea.rssreader.feature.rss

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.network.HttpClientFactory
import cn.coppea.rssreader.core.security.AndroidKeystoreSecretStore
import kotlinx.serialization.json.Json
import java.io.IOException

class BackgroundSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val json = Json { ignoreUnknownKeys = true }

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
        val storage = SqliteLocalRssStorage(applicationContext)

        // 1. Flush queued offline mutations first
        val pending = storage.listPendingMutations()
        for (m in pending) {
            val res = when (m.kind) {
                PendingMutationKind.SET_STATE -> {
                    val p = runCatching { json.decodeFromString<SetStateMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    client.updateEntryState(base, token, p.entryId, p.read, p.starred).map { Unit }
                }
                PendingMutationKind.BATCH_STATE -> {
                    val p = runCatching { json.decodeFromString<BatchStateMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    client.batchEntryState(base, token, p.ids, p.read, p.starred).map { Unit }
                }
                PendingMutationKind.MARK_ALL_READ -> {
                    val p = runCatching { json.decodeFromString<MarkAllReadMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    client.markAllRead(base, token, p.feedId, p.group).map { Unit }
                }
                PendingMutationKind.SAVE_URL -> {
                    val p = runCatching { json.decodeFromString<SaveUrlMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    client.saveUrl(base, token, p.url, p.title, p.useProxy, p.star).map { Unit }
                }
            }
            if (res.isSuccess) {
                storage.deleteMutation(m.id)
            } else {
                val err = res.exceptionOrNull()
                if (err is HttpStatusException && err.statusCode in 400..499) {
                    storage.deleteMutation(m.id)
                } else {
                    storage.incrementRetry(m.id)
                    if (err is IOException) {
                        return Result.retry()
                    }
                }
            }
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
            return Result.retry()
        }
        timelineRes.onSuccess { storage.upsertEntries(it.items) }

        // 3. Prefetch up to 15 uncached unread article bodies
        val uncachedIds = storage.getUncachedUnreadEntryIds(15)
        for (id in uncachedIds) {
            client.getEntry(base, token, id)
                .onSuccess { storage.upsertEntryDetail(it) }
        }
        storage.pruneContents(maxArticles)
        return Result.success()
    }
}
