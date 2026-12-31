package cn.coppea.rssreader.feature.update

import android.content.Context
import cn.coppea.rssreader.core.network.BaseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class UpdateProxyPreset(
    val id: String,
    val label: String,
    val prefix: String,
)

data class UpdateLine(
    val label: String,
    val prefix: String,
) {
    val key: String get() = if (prefix.isEmpty()) "direct" else prefix
}

data class UpdateMeta(
    val versionCode: Int? = null,
    val tag: String? = null,
    val size: Long? = null,
    val sha256: String? = null,
)

data class RemoteRelease(
    val tag: String,
    val size: Long? = null,
    val sha256: String? = null,
    val source: String = "",
)

sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data class Latest(val tag: String, val line: String) : UpdatePhase
    data class Dev(val remoteTag: String, val line: String) : UpdatePhase
    data class Downloading(
        val tag: String,
        val line: String,
        val bytes: Long,
        val totalBytes: Long?,
        val speedBytesPerSec: Long,
    ) : UpdatePhase
    data class Verifying(val tag: String, val line: String) : UpdatePhase
    data class ReadyToInstall(val tag: String, val line: String, val apkPath: String) : UpdatePhase
    data class Failed(val message: String, val details: List<String> = emptyList()) : UpdatePhase
}

private class UpdateFailure(message: String, val details: List<String> = emptyList()) : Exception(message)

private class VerifyFailure(message: String) : Exception(message)

private data class CheckCandidate(
    val label: String,
    val url: String,
    val isApi: Boolean,
)

private data class FetchResult(
    val release: RemoteRelease?,
    val failures: List<String>,
)

/**
 * In-app updater for `coppea/RSS-Reader`.
 *
 * Check: races the GitHub REST API (direct) against the releases page (direct + proxy presets),
 * taking the first valid response.
 * Download: tries candidate lines (last good line / pinned line / direct / presets / custom)
 * with in-app OkHttp streaming, HTTP Range resume, low-speed detection and automatic failover,
 * then verifies size, SHA-256 and APK signer before offering install.
 */
class AppUpdater(
    private val context: Context,
    baseClient: OkHttpClient,
    val localTag: String,
    private val localVersionCode: Int,
    private val apiUrl: String = API_LATEST_URL,
    private val latestUrl: String = LATEST_RELEASE_URL,
    private val readLastGoodKey: () -> String = { "" },
    private val saveLastGoodKey: (String) -> Unit = {},
) {
    private val checkClient: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val downloadClient: OkHttpClient = baseClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _phase = MutableStateFlow<UpdatePhase>(UpdatePhase.Idle)
    val phase: StateFlow<UpdatePhase> = _phase.asStateFlow()
    private var updateJob: Job? = null
    private val running = AtomicBoolean(false)

    @Volatile
    private var apiEtag: String? = null

    @Volatile
    private var apiCachedJson: String? = null

    fun startUpdate(presetId: String, customUrl: String) {
        val customRaw = customUrl.trim()
        val normalizedCustom = if (customRaw.isEmpty()) {
            ""
        } else {
            normalizeProxyPrefix(customRaw).getOrElse { err ->
                if (presetId == PRESET_CUSTOM) {
                    _phase.value = UpdatePhase.Failed(err.message ?: "代理前缀地址格式无效")
                    return
                }
                ""
            }
        }
        val pinnedPrefix: String? = when (presetId) {
            PRESET_AUTO -> null
            PRESET_DIRECT -> ""
            PRESET_CUSTOM -> normalizedCustom.ifEmpty {
                _phase.value = UpdatePhase.Failed("请填写自定义代理前缀，例如 https://gh-proxy.com/")
                return
            }
            else -> PROXY_PRESETS.firstOrNull { it.id == presetId }?.prefix ?: ""
        }
        if (!running.compareAndSet(false, true)) return
        _phase.value = UpdatePhase.Checking
        updateJob = scope.launch {
            try {
                runUpdate(presetId, pinnedPrefix, normalizedCustom)
            } catch (e: CancellationException) {
                _phase.value = UpdatePhase.Idle
                throw e
            } catch (e: UpdateFailure) {
                _phase.value = UpdatePhase.Failed(e.message ?: "更新失败", e.details)
            } catch (e: Throwable) {
                _phase.value = UpdatePhase.Failed(friendlyError(e))
            } finally {
                running.set(false)
            }
        }
    }

    fun cancelUpdate() {
        updateJob?.cancel()
    }

    private suspend fun runUpdate(presetId: String, pinnedPrefix: String?, customPrefix: String) {
        val fetched = fetchRelease(customPrefix)
        val release = fetched.release ?: throw UpdateFailure(
            message = "检查更新失败，所有线路均不可用",
            details = fetched.failures,
        )
        val remoteTag = release.tag
        val remoteBuild = tagToBuild(remoteTag) ?: error("暂无法识别远端版本：$remoteTag")
        val currentBuild = localBuild(localVersionCode, localTag)
        if (currentBuild == null) {
            _phase.value = UpdatePhase.Dev(remoteTag, release.source)
            return
        }
        if (remoteBuild <= currentBuild) {
            _phase.value = UpdatePhase.Latest(remoteTag, release.source)
            return
        }
        val lines = buildLines(
            presetId = presetId,
            pinnedPrefix = pinnedPrefix,
            customPrefix = customPrefix,
            lastGoodKey = readLastGoodKey(),
        )
        downloadAndVerify(release, lines)
    }

    // ---------- version check ----------

    private suspend fun fetchRelease(customPrefix: String): FetchResult {
        val candidates = checkCandidates(customPrefix)
        val outcomes = Channel<Pair<CheckCandidate, Result<RemoteRelease>>>(Channel.UNLIMITED)
        val jobs = candidates.map { cand ->
            scope.launch {
                val result = runCatching { fetchReleaseFromCandidate(cand) }
                outcomes.trySend(cand to result)
            }
        }
        val failures = mutableListOf<String>()
        var finalResult: FetchResult? = null
        try {
            for (i in candidates.indices) {
                val (cand, result) = outcomes.receive()
                val release = result.getOrNull()
                if (release != null) {
                    finalResult = FetchResult(release.copy(source = cand.label), emptyList())
                    break
                }
                val msg = result.exceptionOrNull()?.let { friendlyError(it) } ?: "未知错误"
                failures += "${cand.label}：$msg"
            }
        } finally {
            jobs.forEach { it.cancel() }
            outcomes.close()
        }
        return finalResult ?: FetchResult(null, failures)
    }

    private fun checkCandidates(customPrefix: String): List<CheckCandidate> {
        val list = mutableListOf(
            CheckCandidate("GitHub API", apiUrl, isApi = true),
            CheckCandidate("直连 GitHub", latestUrl, isApi = false),
        )
        PROXY_PRESETS.filter { it.prefix.isNotEmpty() }.forEach { preset ->
            list += CheckCandidate(preset.label, applyProxyPrefix(latestUrl, preset.prefix), isApi = false)
        }
        if (customPrefix.isNotEmpty()) {
            list += CheckCandidate(labelForPrefix(customPrefix), applyProxyPrefix(latestUrl, customPrefix), isApi = false)
        }
        return list.distinctBy { it.url }
    }

    private suspend fun fetchReleaseFromCandidate(cand: CheckCandidate): RemoteRelease =
        if (cand.isApi) fetchFromApi() else fetchFromPage(cand.url)

    private suspend fun fetchFromApi(): RemoteRelease {
        val cached = apiCachedJson
        val builder = Request.Builder()
            .url(apiUrl)
            .get()
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        if (cached != null && !apiEtag.isNullOrBlank()) {
            builder.header("If-None-Match", apiEtag!!)
        }
        return withCall(builder.build(), checkClient) { res ->
            when {
                res.code == 304 && cached != null ->
                    parseReleaseFromApiJson(cached) ?: error("缓存解析失败")
                res.code == 200 -> {
                    val body = res.body?.string().orEmpty()
                    val release = parseReleaseFromApiJson(body) ?: error("API 返回无法解析")
                    apiEtag = res.header("ETag")
                    apiCachedJson = body
                    release
                }
                res.code == 403 || res.code == 429 -> {
                    if (res.header("X-RateLimit-Remaining") == "0") error("API 限流，稍后再试")
                    else error("API 拒绝访问（${res.code}）")
                }
                res.code == 404 -> error("未找到已发布的 Release")
                else -> error("API 返回状态码 ${res.code}")
            }
        }
    }

    private suspend fun fetchFromPage(startUrl: String): RemoteRelease {
        var currentUrl = startUrl
        repeat(4) {
            val request = Request.Builder().url(currentUrl).get().build()
            var nextUrl: String? = null
            val outcome: RemoteRelease? = withCall(request, checkClient) { res ->
                when {
                    res.code in 300..399 -> {
                        val loc = res.header("Location")?.trim().orEmpty()
                        val tag = parseTagFromLocation(loc)
                        if (tag != null) {
                            RemoteRelease(tag = tag)
                        } else {
                            if (loc.isEmpty()) error("未找到已发布的 Release")
                            nextUrl = res.request.url.resolve(loc)?.toString()
                                ?: error("未找到已发布的 Release")
                            null
                        }
                    }
                    res.code == 200 -> {
                        val bodySnippet = res.body?.let { body ->
                            val source = body.source()
                            source.request(BODY_SNIPPET_BYTES)
                            val buffer = source.buffer.clone()
                            val count = minOf(buffer.size, BODY_SNIPPET_BYTES)
                            buffer.readUtf8(count)
                        }
                        val meta = parseUpdateMeta(bodySnippet)
                        val tag = parseTagFromBody(bodySnippet) ?: meta?.tag
                            ?: error("未找到已发布的 Release")
                        RemoteRelease(
                            tag = tag,
                            size = meta?.size,
                            sha256 = meta?.sha256,
                        )
                    }
                    res.code == 404 -> error("未找到已发布的 Release")
                    else -> error("更新服务返回状态码 ${res.code}")
                }
            }
            if (outcome != null) return outcome
            val next = nextUrl ?: error("未找到已发布的 Release")
            currentUrl = next
        }
        error("未找到已发布的 Release")
    }

    // ---------- download + verify ----------

    private suspend fun downloadAndVerify(release: RemoteRelease, lines: List<UpdateLine>) {
        val tag = release.tag
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val partFile = File(dir, "rss-reader-$tag.apk.part")
        val finalFile = File(dir, "rss-reader-$tag.apk")
        val failures = mutableListOf<String>()
        for (line in lines) {
            currentCoroutineContext().ensureActive()
            try {
                downloadWithLine(release, line, partFile)
                _phase.value = UpdatePhase.Verifying(tag, line.label)
                verifyDownloadedFile(release, partFile)
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) error("无法保存安装包")
                cleanupOldFiles(dir, finalFile.name)
                runCatching { saveLastGoodKey(line.key) }
                _phase.value = UpdatePhase.ReadyToInstall(tag, line.label, finalFile.absolutePath)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: VerifyFailure) {
                partFile.delete()
                failures += "${line.label}：校验失败（${friendlyError(e)}）"
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                currentCoroutineContext().ensureActive()
                failures += "${line.label}：${friendlyError(e)}"
            }
        }
        throw UpdateFailure("所有下载线路均失败", failures)
    }

    private suspend fun downloadWithLine(release: RemoteRelease, line: UpdateLine, partFile: File) {
        val tag = release.tag
        val url = downloadUrlFor(tag, line.prefix)
        val existing = if (partFile.exists()) partFile.length() else 0L
        val reqBuilder = Request.Builder().url(url).get()
        if (existing > 0L) reqBuilder.header("Range", "bytes=$existing-")
        val call = downloadClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { call.cancel() }
        }
        try {
            val response = try {
                call.awaitResponse()
            } catch (e: IOException) {
                throw IOException(BaseUrl.classifyNetworkError(e), e)
            }
            response.use { res ->
                val expectedTotal: Long?
                val append: Boolean
                when (res.code) {
                    206 -> {
                        val range = res.header("Content-Range")?.let { parseContentRange(it) }
                            ?: throw IOException("续传响应缺少 Content-Range")
                        if (range.start != existing) throw IOException("续传位置不一致")
                        expectedTotal = range.total
                        append = true
                    }
                    200 -> {
                        if (existing > 0L) partFile.delete()
                        expectedTotal = res.body?.contentLength()?.takeIf { it > 0L }
                        append = false
                    }
                    416 -> {
                        partFile.delete()
                        throw IOException("续传位置无效，已重置")
                    }
                    else -> throw IOException("HTTP ${res.code}")
                }
                val contentType = res.header("Content-Type").orEmpty().lowercase()
                if (contentType.startsWith("text/html")) {
                    throw VerifyFailure("线路返回了网页而非安装包")
                }
                val body = res.body ?: throw IOException("空响应")
                val expectedSize = release.size?.takeIf { it > 0L }
                if (expectedSize != null && expectedTotal != null && expectedTotal != expectedSize) {
                    throw IOException("大小不一致（线路 $expectedTotal / 预期 $expectedSize）")
                }
                val startBytes = if (append) existing else 0L
                val bodyLength = body.contentLength()
                val knownTotal: Long? = expectedSize ?: expectedTotal
                    ?: (startBytes + bodyLength).takeIf { bodyLength > 0L }
                if (knownTotal != null && startBytes > knownTotal) {
                    partFile.delete()
                    throw IOException("续传大小异常")
                }
                writeBody(body, partFile, append, startBytes, knownTotal, tag, line.label)
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun writeBody(
        body: ResponseBody,
        partFile: File,
        append: Boolean,
        startBytes: Long,
        totalBytes: Long?,
        tag: String,
        lineLabel: String,
    ) {
        val out = FileOutputStream(partFile, append)
        try {
            val input = body.byteStream()
            val buf = ByteArray(BUFFER_BYTES)
            var written = startBytes
            var windowStartNs = System.nanoTime()
            var windowBytes = 0L
            var lastEmitBytes = -1L
            var lastEmitMs = 0L
            _phase.value = UpdatePhase.Downloading(tag, lineLabel, written, totalBytes, 0L)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buf)
                if (read < 0) break
                if (read == 0) continue
                out.write(buf, 0, read)
                written += read
                windowBytes += read
                val nowNs = System.nanoTime()
                val elapsedMs = (nowNs - windowStartNs) / 1_000_000L
                if (elapsedMs >= LOW_SPEED_WINDOW_MS) {
                    val speed = windowBytes * 1000L / elapsedMs
                    if (speed < MIN_SPEED_BYTES_PER_SEC) {
                        throw IOException("下载速度过慢（约 ${speed / 1024} KB/s）")
                    }
                    windowStartNs = nowNs
                    windowBytes = 0L
                }
                if (totalBytes != null && written > totalBytes) {
                    throw IOException("下载内容超出预期大小")
                }
                val nowMs = System.currentTimeMillis()
                val shouldEmit = written == totalBytes ||
                    lastEmitBytes < 0L ||
                    written - lastEmitBytes >= EMIT_BYTES ||
                    nowMs - lastEmitMs >= 300L
                if (shouldEmit) {
                    val speed = if (elapsedMs > 0L) windowBytes * 1000L / elapsedMs else 0L
                    _phase.value = UpdatePhase.Downloading(tag, lineLabel, written, totalBytes, speed)
                    lastEmitBytes = written
                    lastEmitMs = nowMs
                }
            }
            out.flush()
            if (totalBytes != null && written != totalBytes) {
                throw IOException("下载不完整（$written / $totalBytes）")
            }
        } finally {
            runCatching { out.close() }
            runCatching { body.close() }
        }
    }

    private fun verifyDownloadedFile(release: RemoteRelease, file: File) {
        val length = file.length()
        if (length <= 0L) throw VerifyFailure("安装包为空")
        val expectedSize = release.size?.takeIf { it > 0L }
        if (expectedSize != null && length != expectedSize) {
            throw VerifyFailure("大小不一致（$length / $expectedSize）")
        }
        val expectedSha = release.sha256?.trim()?.lowercase()?.takeIf { SHA256_RE.matches(it) }
        if (expectedSha != null) {
            val actual = sha256Hex(file)
            if (!actual.equals(expectedSha, ignoreCase = true)) {
                throw VerifyFailure("SHA-256 不匹配")
            }
        }
        val expectedBuild = tagToBuild(release.tag) ?: 0
        val apkError = UpdateInstaller.verifyApk(
            context = context,
            apkFile = file,
            expectedPackage = context.packageName,
            expectedVersionCode = expectedBuild,
        )
        if (apkError != null) throw VerifyFailure(apkError)
    }

    private fun cleanupOldFiles(dir: File, keepName: String) {
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name != keepName && (f.name.endsWith(".apk") || f.name.endsWith(".part"))) {
                    f.delete()
                }
            }
        }
    }

    companion object {
        const val API_LATEST_URL = "https://api.github.com/repos/coppea/RSS-Reader/releases/latest"
        const val LATEST_RELEASE_URL = "https://github.com/coppea/RSS-Reader/releases/latest"
        const val DOWNLOAD_PREFIX = "https://github.com/coppea/RSS-Reader/releases/download/"
        const val PRESET_AUTO = "auto"
        const val PRESET_DIRECT = "direct"
        const val PRESET_CUSTOM = "custom"

        private const val BODY_SNIPPET_BYTES = 131_072L
        private const val BUFFER_BYTES = 64 * 1024
        private const val LOW_SPEED_WINDOW_MS = 10_000L
        private const val MIN_SPEED_BYTES_PER_SEC = 20L * 1024L
        private const val EMIT_BYTES = 64L * 1024L

        val PROXY_PRESETS: List<UpdateProxyPreset> = listOf(
            UpdateProxyPreset(PRESET_AUTO, "自动（推荐）", ""),
            UpdateProxyPreset(PRESET_DIRECT, "直连 GitHub", ""),
            UpdateProxyPreset("gh_proxy_com", "gh-proxy.com", "https://gh-proxy.com/"),
            UpdateProxyPreset("gh_proxy_org", "gh-proxy.org", "https://gh-proxy.org/"),
            UpdateProxyPreset("ghfast_top", "ghfast.top", "https://ghfast.top/"),
            UpdateProxyPreset("ghproxy_net", "ghproxy.net", "https://ghproxy.net/"),
            UpdateProxyPreset(PRESET_CUSTOM, "自定义", ""),
        )

        private val json = Json { ignoreUnknownKeys = true }
        private val TAG_RE = Regex("^V(\\d+)\\.(\\d{2})$")
        private val SHA256_RE = Regex("^[0-9a-fA-F]{64}$")
        private val LOCATION_TAG_RE = Regex(
            "(?:^|/)coppea/RSS-Reader/releases/tag/(V\\d+\\.\\d{2})(?:[?#].*)?$",
        )
        private val BODY_LINK_TAG_RE = Regex(
            "/coppea/RSS-Reader/releases/tag/(V\\d+\\.\\d{2})(?=[\"'?#\\s<])",
        )
        private val BODY_JSON_TAG_RE = Regex(
            "\"tag_name\"\\s*:\\s*\"(V\\d+\\.\\d{2})\"",
        )
        private val UPDATE_META_RE = Regex(
            "<!--\\s*update-meta:(\\{.*?\\})\\s*-->",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val CONTENT_RANGE_RE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)")

        data class ContentRange(val start: Long, val end: Long, val total: Long?)

        fun parseContentRange(header: String): ContentRange? {
            val m = CONTENT_RANGE_RE.find(header.trim()) ?: return null
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull() ?: return null
            val total = m.groupValues[3].toLongOrNull()
            return ContentRange(start, end, total)
        }

        fun parseReleaseFromApiJson(raw: String): RemoteRelease? {
            val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val tag = root.str("tag_name")?.trim()?.takeIf { TAG_RE.matches(it) } ?: return null
            val body = root.str("body")
            val meta = parseUpdateMeta(body)
            var size: Long? = null
            var sha: String? = null
            val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val asset = assets.firstOrNull { it.str("name") == "rss-reader-$tag.apk" }
                ?: assets.firstOrNull { it.str("name")?.endsWith(".apk", ignoreCase = true) == true }
            if (asset != null) {
                size = asset.long("size")?.takeIf { it > 0L }
                val digest = asset.str("digest")?.trim()
                if (digest != null && digest.startsWith("sha256:", ignoreCase = true)) {
                    sha = digest.substringAfter(':').trim().lowercase().takeIf { SHA256_RE.matches(it) }
                }
            }
            if (size == null) size = meta?.size?.takeIf { it > 0L }
            if (sha.isNullOrBlank()) sha = meta?.sha256?.takeIf { SHA256_RE.matches(it) }
            return RemoteRelease(tag = tag, size = size, sha256 = sha)
        }

        fun parseUpdateMeta(text: String?): UpdateMeta? {
            val raw = text.orEmpty()
            if (raw.isEmpty()) return null
            val jsonText = UPDATE_META_RE.find(raw)?.groupValues?.get(1) ?: return null
            val obj = runCatching { json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return null
            return UpdateMeta(
                versionCode = obj.str("versionCode")?.toIntOrNull(),
                tag = obj.str("tag")?.trim()?.takeIf { TAG_RE.matches(it) },
                size = obj.long("size")?.takeIf { it > 0L },
                sha256 = obj.str("sha256")?.trim()?.lowercase()?.takeIf { SHA256_RE.matches(it) },
            )
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

        fun normalizeProxyPrefix(raw: String): Result<String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return Result.success("")
            if (trimmed.any { it.isWhitespace() }) {
                return Result.failure(IllegalArgumentException("代理前缀不能包含空格"))
            }
            val lower = trimmed.lowercase()
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
                return Result.failure(IllegalArgumentException("代理前缀需以 https:// 或 http:// 开头"))
            }
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("代理前缀地址格式无效"))
            if (uri.host.isNullOrBlank() || uri.query != null || uri.fragment != null) {
                return Result.failure(IllegalArgumentException("代理前缀地址格式无效"))
            }
            val normalized = if (trimmed.endsWith("/")) trimmed else "$trimmed/"
            return Result.success(normalized)
        }

        fun resolveProxyPrefix(presetId: String, customUrl: String): Result<String> {
            if (presetId == PRESET_AUTO || presetId == PRESET_DIRECT) return Result.success("")
            if (presetId == PRESET_CUSTOM) {
                if (customUrl.isBlank()) {
                    return Result.failure(
                        IllegalArgumentException("请填写自定义代理前缀，例如 https://gh-proxy.com/"),
                    )
                }
                return normalizeProxyPrefix(customUrl)
            }
            val preset = PROXY_PRESETS.firstOrNull { it.id == presetId }
            return Result.success(preset?.prefix.orEmpty())
        }

        fun displayLabelFor(presetId: String, customUrl: String): String {
            if (presetId == PRESET_AUTO) return "自动（推荐）"
            if (presetId == PRESET_CUSTOM) {
                val normalized = normalizeProxyPrefix(customUrl).getOrNull().orEmpty()
                if (normalized.isEmpty()) return "自定义（未配置）"
                val host = runCatching { URI(normalized).host }.getOrNull().orEmpty()
                return "自定义（${host.ifBlank { "自定义" }}）"
            }
            return PROXY_PRESETS.firstOrNull { it.id == presetId }?.label ?: "自动（推荐）"
        }

        fun labelForPrefix(prefix: String): String {
            val clean = prefix.trim()
            if (clean.isEmpty()) return "直连 GitHub"
            val normalized = if (clean.endsWith("/")) clean else "$clean/"
            return PROXY_PRESETS.firstOrNull { it.prefix.isNotEmpty() && it.prefix == normalized }?.label
                ?: displayLabelFor(PRESET_CUSTOM, normalized)
        }

        fun buildLines(
            presetId: String,
            pinnedPrefix: String?,
            customPrefix: String,
            lastGoodKey: String,
        ): List<UpdateLine> {
            val normalizedCustom = customPrefix.trim().let {
                if (it.isEmpty() || it.endsWith("/")) it else "$it/"
            }
            val direct = UpdateLine("直连 GitHub", "")
            val presetLines = PROXY_PRESETS
                .filter { it.id != PRESET_AUTO && it.id != PRESET_DIRECT && it.id != PRESET_CUSTOM && it.prefix.isNotEmpty() }
                .map { UpdateLine(it.label, it.prefix) }
            val customLine = if (normalizedCustom.isNotEmpty()) {
                UpdateLine(labelForPrefix(normalizedCustom), normalizedCustom)
            } else {
                null
            }
            val pinnedLine = if (pinnedPrefix != null) {
                UpdateLine(labelForPrefix(pinnedPrefix), pinnedPrefix)
            } else {
                null
            }
            val lastGoodLine = lastGoodKey.trim().takeIf { it.isNotEmpty() }?.let { key ->
                if (key == "direct") direct else UpdateLine(labelForPrefix(key), key)
            }
            val ordered = buildList {
                if (pinnedLine != null) add(pinnedLine)
                if (lastGoodLine != null) add(lastGoodLine)
                if (pinnedLine == null || pinnedLine.prefix.isNotEmpty()) add(direct)
                addAll(presetLines)
                if (customLine != null) add(customLine)
            }
            return ordered.distinctBy { it.key }
        }

        fun applyProxyPrefix(targetUrl: String, proxyPrefix: String): String {
            val clean = proxyPrefix.trim()
            if (clean.isEmpty()) return targetUrl
            val prefix = if (clean.endsWith("/")) clean else "$clean/"
            return "$prefix$targetUrl"
        }

        fun tagToBuild(tag: String): Int? {
            val m = TAG_RE.matchEntire(tag.trim()) ?: return null
            val major = m.groupValues[1].toIntOrNull() ?: return null
            val minor = m.groupValues[2].toIntOrNull() ?: return null
            if (major < 1) return null
            return (major - 1) * 100 + minor
        }

        fun localBuild(versionCode: Int, versionTag: String): Int? {
            if (versionCode <= 0) return null
            val expected = tagToBuild(versionTag) ?: return null
            if (expected != versionCode) return null
            if (versionCode == 1 && versionTag.trim() == "V1.00") return null
            return versionCode
        }

        fun parseTagFromLocation(location: String?): String? {
            val clean = location?.trim().orEmpty()
            return LOCATION_TAG_RE.find(clean)?.groupValues?.get(1)
        }

        fun parseTagFromBody(body: String?): String? {
            val clean = body.orEmpty()
            if (clean.isEmpty()) return null
            return BODY_LINK_TAG_RE.find(clean)?.groupValues?.get(1)
                ?: BODY_JSON_TAG_RE.find(clean)?.groupValues?.get(1)
        }

        fun downloadUrlFor(tag: String, proxyPrefix: String = ""): String {
            val clean = tag.trim()
            require(TAG_RE.matches(clean)) { "非法版本标签：$tag" }
            val rawUrl = "$DOWNLOAD_PREFIX$clean/rss-reader-$clean.apk"
            return applyProxyPrefix(rawUrl, proxyPrefix)
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { String.format(Locale.US, "%02x", it) }

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    if (read > 0) md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        }

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    private suspend fun <T> withCall(
        request: Request,
        client: OkHttpClient,
        block: suspend (Response) -> T,
    ): T {
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { call.cancel() }
        }
        try {
            val response = try {
                call.awaitResponse()
            } catch (e: IOException) {
                throw IOException(BaseUrl.classifyNetworkError(e), e)
            }
            return response.use { res -> block(res) }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else runCatching { response.close() }
            }
        })
    }

    private fun friendlyError(e: Throwable): String {
        if (e is VerifyFailure) return e.message ?: "校验失败"
        if (e is IOException) {
            val m = e.message?.trim().orEmpty()
            if (m.isNotEmpty()) return m.take(80)
            return BaseUrl.classifyNetworkError(e)
        }
        val m = e.message?.trim().orEmpty()
        return if (m.isNotEmpty()) m.take(80) else "未知错误"
    }
}
