package cn.coppea.rssreader.feature.rss

import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.network.SseParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.coroutineContext

class HttpStatusException(val statusCode: Int, message: String) : RuntimeException(message)

class RssClient(
    private val httpClient: OkHttpClient,
    private val streamHttpClient: OkHttpClient = httpClient,
    private val refreshHttpClient: OkHttpClient = httpClient,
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
                coroutineScope {
                    val healthDef = async {
                        executeJson<HealthResponseDto>(
                            Request.Builder().url("$base/api/health").get().build(),
                        )
                    }
                    val sessionDef = async {
                        executeJson<SessionResponseDto>(
                            authRequest("$base/api/session", token).get().build(),
                        )
                    }
                    ConnectionCheckResult(health = healthDef.await(), authenticated = sessionDef.await().authenticated)
                }
            }
        }

    // Feeds & OPML
    suspend fun getFeeds(base: String, token: String): Result<List<FeedDto>> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/feeds", token).get().build())
            }
        }

    suspend fun createFeed(
        base: String,
        token: String,
        url: String,
        title: String? = null,
        groupName: String = "",
        useProxy: Boolean = false,
        fetchFulltext: Boolean = false,
        contentCleanupMode: String = ContentCleanupModes.MARK,
    ): Result<CreateFeedResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("url", url.trim())
                if (!title.isNullOrBlank()) put("title", title.trim())
                put("group_name", groupName.trim())
                put("use_proxy", useProxy)
                put("fetch_fulltext_on_ingest", fetchFulltext)
                put("content_cleanup_mode", ContentCleanupModes.normalize(contentCleanupMode))
            }
            executeJson(
                authRequest("$base/api/feeds", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun updateFeed(
        base: String,
        token: String,
        feedId: Long,
        title: String? = null,
        groupName: String? = null,
        enabled: Boolean? = null,
        useProxy: Boolean? = null,
        fetchFulltext: Boolean? = null,
        contentCleanupMode: String? = null,
    ): Result<FeedDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                if (title != null) put("title", title.trim())
                if (groupName != null) put("group_name", groupName.trim())
                if (enabled != null) put("enabled", enabled)
                if (useProxy != null) put("use_proxy", useProxy)
                if (fetchFulltext != null) put("fetch_fulltext_on_ingest", fetchFulltext)
                if (contentCleanupMode != null) {
                    put("content_cleanup_mode", ContentCleanupModes.normalize(contentCleanupMode))
                }
            }
            executeJson(
                authRequest("$base/api/feeds/$feedId", token)
                    .patch(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun deleteFeed(base: String, token: String, feedId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeRaw(authRequest("$base/api/feeds/$feedId", token).delete().build())
                Unit
            }
        }

    suspend fun refreshFeed(base: String, token: String, feedId: Long): Result<RefreshFeedResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson<RefreshFeedResultDto>(
                    authRequest("$base/api/feeds/$feedId/refresh", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                    refreshHttpClient,
                )
            }
        }

    suspend fun refreshAllFeeds(base: String, token: String): Result<RefreshAllResponseDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson<RefreshAllResponseDto>(
                    authRequest("$base/api/feeds/refresh-all", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                    refreshHttpClient,
                )
            }
        }

    suspend fun seedDefaultFeeds(base: String, token: String): Result<SeedDefaultsResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(
                    authRequest("$base/api/feeds/seed-defaults", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun importOpml(base: String, token: String, xml: String): Result<OpmlImportResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject { put("xml", xml) }
                executeJson(
                    authRequest("$base/api/feeds/import-opml", token)
                        .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun exportOpml(base: String, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeRaw(
                    authRequest("$base/api/feeds/export-opml", token)
                        .header("Accept", "application/xml,text/xml,*/*")
                        .get()
                        .build(),
                )
            }
        }

    // Maintenance / Retention
    suspend fun getRetention(base: String, token: String): Result<RetentionStatusDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/maintenance/retention", token).get().build())
            }
        }

    suspend fun saveRetentionDays(base: String, token: String, days: Int): Result<RetentionStatusDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject { put("retentionDays", days) }
                executeJson(
                    authRequest("$base/api/maintenance/retention", token)
                        .put(json.encodeToString(payload).toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    suspend fun purgeExpired(base: String, token: String, days: Int? = null): Result<PurgeResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    if (days != null) put("retentionDays", days)
                }
                executeJson(
                    authRequest("$base/api/maintenance/purge", token)
                        .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    // Rules
    private fun buildRulePayload(input: RuleInputDto): JsonObject = buildJsonObject {
        put("name", input.name.trim())
        put("scope", input.scope)
        if (input.scope == "feed" && input.feedId != null) {
            put("feed_id", input.feedId)
        } else {
            put("feed_id", JsonNull)
        }
        if (input.scope == "group" && !input.groupName.isNullOrBlank()) {
            put("group_name", input.groupName.trim())
        } else {
            put("group_name", JsonNull)
        }
        put("priority", input.priority)
        put("enabled", input.enabled)
        put(
            "match",
            buildJsonObject {
                put("mode", input.match.mode)
                put(
                    "conditions",
                    buildJsonArray {
                        input.match.conditions
                            .filter { it.value.trim().isNotEmpty() }
                            .forEach { c ->
                                add(
                                    buildJsonObject {
                                        put("field", c.field)
                                        put("op", c.op)
                                        put("value", c.value.trim())
                                        put("caseSensitive", c.caseSensitive)
                                    },
                                )
                            }
                    },
                )
            },
        )
        put(
            "actions",
            buildJsonObject {
                val a = input.actions
                put("hide", a.hide)
                put("collapse", a.collapse)
                put("mark_read", a.markRead)
                put("star", a.star)
                put("auto_extract", a.autoExtract)
                put("skip_ai", a.skipAi)
                put("auto_summary", a.autoSummary)
                put("auto_translate", a.autoTranslate)
                val cleanLabel = a.label?.trim().orEmpty()
                if (cleanLabel.isNotEmpty()) {
                    put("label", cleanLabel)
                }
                val cleanRewrites = a.rewrites.filter { it.pattern.isNotEmpty() }
                if (cleanRewrites.isNotEmpty()) {
                    put(
                        "rewrites",
                        buildJsonArray {
                            cleanRewrites.forEach { rw ->
                                add(
                                    buildJsonObject {
                                        put("target", rw.target)
                                        put("pattern", rw.pattern)
                                        put("replacement", rw.replacement)
                                        put("isRegex", rw.isRegex)
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
        put("replayAfter", input.replayAfter)
    }

    suspend fun getRules(base: String, token: String): Result<List<RuleDto>> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/rules", token).get().build())
            }
        }

    suspend fun createRule(
        base: String,
        token: String,
        input: RuleInputDto,
    ): Result<RuleMutateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildRulePayload(input)
            executeJson(
                authRequest("$base/api/rules", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun updateRule(
        base: String,
        token: String,
        ruleId: Long,
        input: RuleInputDto,
    ): Result<RuleMutateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildRulePayload(input)
            executeJson(
                authRequest("$base/api/rules/$ruleId", token)
                    .patch(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun previewRule(
        base: String,
        token: String,
        input: RuleInputDto,
    ): Result<RulePreviewResultDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildRulePayload(input)
            executeJson(
                authRequest("$base/api/rules/preview", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun setRuleEnabled(
        base: String,
        token: String,
        ruleId: Long,
        enabled: Boolean,
        replayAfter: Boolean = true,
    ): Result<RuleMutateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("enabled", enabled)
                put("replayAfter", replayAfter)
            }
            executeJson(
                authRequest("$base/api/rules/$ruleId", token)
                    .patch(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun deleteRule(
        base: String,
        token: String,
        ruleId: Long,
        replay: Boolean = true,
    ): Result<RuleMutateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val suffix = if (replay) "?replay=1" else ""
            executeJson(
                authRequest("$base/api/rules/$ruleId$suffix", token)
                    .delete()
                    .build(),
            )
        }
    }

    suspend fun replayRules(base: String, token: String): Result<RuleReplayResultDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(
                    authRequest("$base/api/rules/replay", token)
                        .post("{}".toRequestBody(jsonMediaType))
                        .build(),
                )
            }
        }

    // Timeline & Entries
    suspend fun getTimeline(
        base: String,
        token: String,
        filter: EntryFilter,
        feedId: Long? = null,
        group: String? = null,
        label: String? = null,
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
            if (!label.isNullOrBlank()) urlBuilder.addQueryParameter("label", label.trim())
            if (query.isNotBlank()) urlBuilder.addQueryParameter("q", query.trim())
            if (!cursor.isNullOrBlank()) urlBuilder.addQueryParameter("cursor", cursor)

            executeJson(authRequest(urlBuilder.build().toString(), token).get().build())
        }
    }

    suspend fun sync(
        base: String,
        token: String,
        sinceTs: Long = 0L,
        sinceId: Long = 0L,
        limit: Int = 300,
    ): Result<SyncResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = "$base/api/sync".toHttpUrlOrNull()
                ?: error("服务器地址无效")
            val url = baseUrl.newBuilder()
                .addQueryParameter("since_ts", sinceTs.coerceAtLeast(0L).toString())
                .addQueryParameter("since_id", sinceId.coerceAtLeast(0L).toString())
                .addQueryParameter("limit", limit.coerceIn(1, 300).toString())
                .build()
                .toString()
            executeJson(authRequest(url, token).get().build())
        }
    }

    suspend fun getEntriesContents(
        base: String,
        token: String,
        ids: List<Long>,
    ): Result<BatchEntryContentsResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanIds = ids.distinct().filter { it > 0L }.take(30)
            require(cleanIds.isNotEmpty()) { "缺少有效的文章 ID" }
            val payload = buildJsonObject {
                put(
                    "ids",
                    buildJsonArray {
                        cleanIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                    },
                )
            }
            executeJson(
                authRequest("$base/api/entries/contents", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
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

    suspend fun batchEntryState(
        base: String,
        token: String,
        ids: List<Long>,
        read: Boolean? = null,
        starred: Boolean? = null,
    ): Result<BatchEntryStateResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put(
                    "ids",
                    buildJsonArray {
                        ids.distinct().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                    },
                )
                if (read != null) put("read", read)
                if (starred != null) put("starred", starred)
            }
            executeJson(
                authRequest("$base/api/entries/batch-state", token)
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

    // M3 AI Settings, Cache & SSE Streaming
    suspend fun getAiSettings(base: String, token: String): Result<AiSettingsPublicDto> =
        withContext(Dispatchers.IO) {
            runCatching {
                executeJson(authRequest("$base/api/ai/settings", token).get().build())
            }
        }

    suspend fun saveAiSettings(
        base: String,
        token: String,
        input: UpdateAiSettingsInput,
    ): Result<AiSettingsPublicDto> = withContext(Dispatchers.IO) {
        runCatching {
            executeJson(
                authRequest("$base/api/ai/settings", token)
                    .put(json.encodeToString(input).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun testAiChannel(
        base: String,
        token: String,
        channel: String,
    ): Result<AiTestResultDto> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject { put("channel", channel) }
            executeJson(
                authRequest("$base/api/ai/test", token)
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build(),
            )
        }
    }

    suspend fun getEntryAiCache(
        base: String,
        token: String,
        entryId: Long,
        sourceMode: String,
    ): Result<AiEntryCacheResponseDto> = withContext(Dispatchers.IO) {
        runCatching {
            val mode = if (sourceMode == "extracted") "extracted" else "feed"
            executeJson(authRequest("$base/api/entries/$entryId/ai/cache?sourceMode=$mode", token).get().build())
        }
    }

    suspend fun streamEntrySummary(
        base: String,
        token: String,
        entryId: Long,
        sourceMode: String,
        force: Boolean,
        onMeta: (SseMetaDto) -> Unit,
        onDelta: (String) -> Unit,
        onDone: (AiSummaryPayloadDto) -> Unit,
    ): Result<AiSummaryPayloadDto> {
        val parentJob = coroutineContext[Job]
        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    put("sourceMode", if (sourceMode == "extracted") "extracted" else "feed")
                    put("force", force)
                }
                val request = authRequest("$base/api/entries/$entryId/ai/summary", token)
                    .header("Accept", "text/event-stream")
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build()

                val call = streamHttpClient.newCall(request)
                val cancelHandle = parentJob?.invokeOnCompletion { if (it != null) call.cancel() }
                try {
                    val response = try {
                        call.execute()
                    } catch (e: IOException) {
                        throw IOException(BaseUrl.classifyNetworkError(e), e)
                    }
                    response.use { res ->
                        if (!res.isSuccessful) {
                            val raw = res.body?.string().orEmpty()
                            throw IllegalStateException(parseErrorMessage(res.code, raw))
                        }
                        val reader = res.body?.byteStream()?.bufferedReader(Charsets.UTF_8)
                            ?: error("AI 响应为空")
                        var finalPayload: AiSummaryPayloadDto? = null
                        var streamError: String? = null
                        reader.useLines { lines ->
                            SseParser.parseSseSequence(lines) { ev ->
                                when (ev.event) {
                                    "meta" -> runCatching {
                                        json.decodeFromString<SseMetaDto>(ev.data)
                                    }.onSuccess(onMeta)
                                    "delta" -> runCatching {
                                        json.decodeFromString<SseDeltaDto>(ev.data).text
                                    }.onSuccess(onDelta)
                                    "done" -> {
                                        val done = json.decodeFromString<AiSummaryPayloadDto>(ev.data)
                                        finalPayload = done
                                        onDone(done)
                                    }
                                    "error" -> {
                                        streamError = runCatching {
                                            json.decodeFromString<ErrorResponseDto>(ev.data).error
                                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: ev.data
                                    }
                                }
                            }
                        }
                        streamError?.let { error(it) }
                        finalPayload ?: error("AI 总结流意外结束")
                    }
                } finally {
                    cancelHandle?.dispose()
                }
            }
        }
    }

    suspend fun streamEntryTranslate(
        base: String,
        token: String,
        entryId: Long,
        sourceMode: String,
        title: String,
        blocks: List<TranslatableBlockDto>,
        force: Boolean,
        onStart: (SseTranslateStartDto) -> Unit,
        onTitle: (SseTranslateTitleDto) -> Unit,
        onBlock: (SseTranslateBlockDto) -> Unit,
        onDone: (AiTranslationPayloadDto) -> Unit,
    ): Result<AiTranslationPayloadDto> {
        val parentJob = coroutineContext[Job]
        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    put("sourceMode", if (sourceMode == "extracted") "extracted" else "feed")
                    put("force", force)
                    put("title", title)
                    put(
                        "blocks",
                        buildJsonArray {
                            blocks.forEach { b ->
                                add(
                                    buildJsonObject {
                                        put("id", b.id)
                                        put("text", b.text)
                                    },
                                )
                            }
                        },
                    )
                }
                val request = authRequest("$base/api/entries/$entryId/ai/translate", token)
                    .header("Accept", "text/event-stream")
                    .post(json.encodeToString(payload).toRequestBody(jsonMediaType))
                    .build()

                val call = streamHttpClient.newCall(request)
                val cancelHandle = parentJob?.invokeOnCompletion { if (it != null) call.cancel() }
                try {
                    val response = try {
                        call.execute()
                    } catch (e: IOException) {
                        throw IOException(BaseUrl.classifyNetworkError(e), e)
                    }
                    response.use { res ->
                        if (!res.isSuccessful) {
                            val raw = res.body?.string().orEmpty()
                            throw IllegalStateException(parseErrorMessage(res.code, raw))
                        }
                        val reader = res.body?.byteStream()?.bufferedReader(Charsets.UTF_8)
                            ?: error("翻译响应为空")
                        var finalPayload: AiTranslationPayloadDto? = null
                        var streamError: String? = null
                        reader.useLines { lines ->
                            SseParser.parseSseSequence(lines) { ev ->
                                when (ev.event) {
                                    "start" -> runCatching {
                                        json.decodeFromString<SseTranslateStartDto>(ev.data)
                                    }.onSuccess(onStart)
                                    "title" -> runCatching {
                                        json.decodeFromString<SseTranslateTitleDto>(ev.data)
                                    }.onSuccess(onTitle)
                                    "block" -> runCatching {
                                        json.decodeFromString<SseTranslateBlockDto>(ev.data)
                                    }.onSuccess(onBlock)
                                    "done" -> {
                                        val done = json.decodeFromString<AiTranslationPayloadDto>(ev.data)
                                        finalPayload = done
                                        onDone(done)
                                    }
                                    "error" -> {
                                        streamError = runCatching {
                                            json.decodeFromString<ErrorResponseDto>(ev.data).error
                                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: ev.data
                                    }
                                }
                            }
                        }
                        streamError?.let { error(it) }
                        finalPayload ?: error("翻译流意外结束")
                    }
                } finally {
                    cancelHandle?.dispose()
                }
            }
        }
    }

    private fun authRequest(url: String, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${token.trim()}")
            .header("Accept", "application/json")

    private fun parseErrorMessage(code: Int, raw: String): String {
        val apiMsg = runCatching {
            json.decodeFromString<ErrorResponseDto>(raw).error
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val fallback = when (code) {
            401 -> "Token 无效或已过期"
            403 -> "无权限访问"
            404 -> "资源不存在"
            429 -> "请求过于频繁，请稍后重试"
            in 500..599 -> "服务端错误 ($code)"
            else -> "请求失败 ($code)"
        }
        return apiMsg ?: fallback
    }

    private suspend fun executeRaw(request: Request, client: OkHttpClient = httpClient): String {
        val parentJob = coroutineContext[Job]
        val call = client.newCall(request)
        val cancelHandle = parentJob?.invokeOnCompletion { if (it != null) call.cancel() }
        return try {
            val response = try {
                call.execute()
            } catch (e: IOException) {
                throw IOException(BaseUrl.classifyNetworkError(e), e)
            }
            response.use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw HttpStatusException(res.code, parseErrorMessage(res.code, raw))
                }
                raw
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend inline fun <reified T> executeJson(
        request: Request,
        client: OkHttpClient = httpClient,
    ): T {
        val raw = executeRaw(request, client)
        return json.decodeFromString(raw)
    }
}
