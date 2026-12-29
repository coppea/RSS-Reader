package cn.coppea.rssreader.feature.rss

import cn.coppea.rssreader.core.network.BaseUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class RssClient(
    private val httpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun checkConnection(base: String, token: String): Result<ConnectionCheckResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val health = executeJson<HealthResponseDto>(
                    Request.Builder().url("$base/api/health").get().build(),
                )
                val session = executeJson<SessionResponseDto>(
                    authRequest("$base/api/session", token).get().build(),
                )
                ConnectionCheckResult(health = health, authenticated = session.authenticated)
            }
        }

    suspend fun getFeeds(base: String, token: String): Result<List<FeedDto>> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/feeds", token).get().build())
            }
        }

    suspend fun refreshFeed(base: String, token: String, feedId: Long): Result<RefreshFeedResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(
                    authRequest("$base/api/feeds/$feedId/refresh", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun refreshAllFeeds(base: String, token: String): Result<RefreshAllResponseDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(
                    authRequest("$base/api/feeds/refresh-all", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun getTimeline(
        base: String,
        token: String,
        filter: EntryFilter,
        feedId: Long? = null,
        group: String? = null,
        query: String = "",
        cursor: String? = null,
        limit: Int = 30,
    ): Result<TimelineResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = "$base/api/timeline".toHttpUrlOrNull()
                ?: error("服务器地址无效")
            val urlBuilder = baseUrl.newBuilder()
                .addQueryParameter("filter", filter.wire)
                .addQueryParameter("limit", limit.toString())
            if (feedId != null) urlBuilder.addQueryParameter("feedId", feedId.toString())
            if (!group.isNullOrBlank()) urlBuilder.addQueryParameter("group", group.trim())
            if (query.isNotBlank()) urlBuilder.addQueryParameter("q", query.trim())
            if (!cursor.isNullOrBlank()) urlBuilder.addQueryParameter("cursor", cursor)

            executeJson(authRequest(urlBuilder.build().toString(), token).get().build())
        }
    }

    suspend fun getEntry(base: String, token: String, entryId: Long): Result<EntryDetailDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/entries/$entryId", token).get().build())
            }
        }

    suspend fun extractEntry(base: String, token: String, entryId: Long): Result<ExtractResponseDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(
                    authRequest("$base/api/entries/$entryId/extract", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun updateEntryState(
        base: String,
        token: String,
        entryId: Long,
        read: Boolean? = null,
        starred: Boolean? = null,
    ): Result<EntryStateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                if (read != null) put("read", read)
                if (starred != null) put("starred", starred)
            }
            executeJson(
                authRequest("$base/api/entries/$entryId/state", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun markAllRead(
        base: String,
        token: String,
        feedId: Long? = null,
        group: String? = null,
    ): Result<MarkAllReadResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                if (feedId != null) put("feedId", feedId)
                if (!group.isNullOrBlank()) put("group", group.trim())
            }
            executeJson(
                authRequest("$base/api/entries/mark-all-read", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun reportImgHost(base: String, token: String, host: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject { put("host", host.trim().lowercase()) }
                val req = authRequest("$base/api/img-hosts/report", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(req).execute().use { /* fire-and-forget */ }
                Unit
            }
        }

    private fun authRequest(url: String, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${token.trim()}")
            .header("Accept", "application/json")

    private inline fun <reified T> executeJson(request: Request): T {
        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw IOException(BaseUrl.classifyNetworkError(e), e)
        }
        response.use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val apiMsg = runCatching {
                    json.decodeFromString<ErrorResponseDto>(raw).error
                }.getOrNull()?.takeIf { it.isNotBlank() }
                val fallback = when (res.code) {
                    401 -> "Token 无效或已过期"
                    403 -> "无权限访问"
                    404 -> "资源不存在"
                    429 -> "请求过于频繁，请稍后重试"
                    in 500..599 -> "服务端错误 (${res.code})"
                    else -> "请求失败 (${res.code})"
                }
                error(apiMsg ?: fallback)
            }
            return json.decodeFromString(raw)
        }
    }
}
