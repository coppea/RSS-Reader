package cn.coppea.rssreader.feature.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import cn.coppea.rssreader.core.network.BaseUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class UpdateProxyPreset(
    val id: String,
    val label: String,
    val prefix: String,
)

sealed interface UpdateResult {
    data class Downloading(val tag: String) : UpdateResult
    data object Latest : UpdateResult
    data class Dev(val remoteTag: String) : UpdateResult
}

/**
 * Manual updater for `coppea/RSS-Reader`.
 * Resolves the latest release tag via `releases/latest` 302 `Location` header and delegates APK
 * download to Android's system [DownloadManager].
 */
class AppUpdater(
    private val context: Context,
    baseClient: OkHttpClient,
    val localTag: String,
    private val localVersionCode: Int,
    private val latestUrl: String = LATEST_RELEASE_URL,
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val lastDownloadId = AtomicLong(-1L)

    suspend fun checkAndDownload(proxyPrefix: String = ""): Result<UpdateResult> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedPrefix = normalizeProxyPrefix(proxyPrefix).getOrThrow()
            val remoteTag = fetchLatestTag(normalizedPrefix)
            val remoteBuild = tagToBuild(remoteTag)
                ?: error("暂无法识别远端版本：$remoteTag")
            val currentBuild = localBuild(localVersionCode, localTag)
                ?: return@runCatching UpdateResult.Dev(remoteTag)
            if (remoteBuild <= currentBuild) {
                return@runCatching UpdateResult.Latest
            }
            enqueueDownload(remoteTag, normalizedPrefix)
            UpdateResult.Downloading(remoteTag)
        }
    }

    private fun fetchLatestTag(proxyPrefix: String): String {
        val proxiedUrl = applyProxyPrefix(latestUrl, proxyPrefix)
        return try {
            fetchTagFromUrl(proxiedUrl)
        } catch (proxyErr: Throwable) {
            if (proxyPrefix.isBlank()) throw proxyErr
            try {
                fetchTagFromUrl(latestUrl)
            } catch (_: Throwable) {
                throw proxyErr
            }
        }
    }

    private fun fetchTagFromUrl(startUrl: String): String {
        var currentUrl = startUrl
        repeat(4) {
            val request = Request.Builder().url(currentUrl).get().build()
            val response = try {
                client.newCall(request).execute()
            } catch (e: IOException) {
                throw IOException(BaseUrl.classifyNetworkError(e), e)
            }
            val nextUrl: String? = response.use { res ->
                when {
                    res.code in 300..399 -> {
                        val loc = res.header("Location")?.trim().orEmpty()
                        val tag = parseTagFromLocation(loc)
                        if (tag != null) return tag
                        if (loc.isEmpty()) error("未找到已发布的 Release")
                        res.request.url.resolve(loc)?.toString()
                            ?: error("未找到已发布的 Release")
                    }
                    res.code == 200 -> {
                        val bodySnippet = res.body?.let { body ->
                            val source = body.source()
                            source.request(131_072L)
                            val buffer = source.buffer.clone()
                            val count = minOf(buffer.size, 131_072L)
                            buffer.readUtf8(count)
                        }
                        parseTagFromBody(bodySnippet)?.let { return it }
                        error("未找到已发布的 Release")
                    }
                    res.code == 404 -> error("未找到已发布的 Release")
                    else -> error("更新服务返回状态码 ${res.code}")
                }
            }
            if (nextUrl != null) {
                currentUrl = nextUrl
            }
        }
        error("未找到已发布的 Release")
    }

    private fun enqueueDownload(tag: String, proxyPrefix: String) {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: error("系统下载服务不可用")
        val prevId = lastDownloadId.get()
        if (prevId > 0L) {
            runCatching { dm.remove(prevId) }
        }
        val req = DownloadManager.Request(Uri.parse(downloadUrlFor(tag, proxyPrefix))).apply {
            setMimeType("application/vnd.android.package-archive")
            setTitle("RSS 阅读器 $tag")
            setDescription("下载完成后点通知安装")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "rss-reader-$tag.apk")
        }
        lastDownloadId.set(dm.enqueue(req))
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://github.com/coppea/RSS-Reader/releases/latest"
        const val DOWNLOAD_PREFIX = "https://github.com/coppea/RSS-Reader/releases/download/"
        const val PRESET_DIRECT = "direct"
        const val PRESET_CUSTOM = "custom"

        val PROXY_PRESETS: List<UpdateProxyPreset> = listOf(
            UpdateProxyPreset(PRESET_DIRECT, "直连 GitHub", ""),
            UpdateProxyPreset("gh_proxy_com", "gh-proxy.com", "https://gh-proxy.com/"),
            UpdateProxyPreset("gh_proxy_org", "gh-proxy.org", "https://gh-proxy.org/"),
            UpdateProxyPreset("ghfast_top", "ghfast.top", "https://ghfast.top/"),
            UpdateProxyPreset("ghproxy_net", "ghproxy.net", "https://ghproxy.net/"),
            UpdateProxyPreset(PRESET_CUSTOM, "自定义", ""),
        )

        private val TAG_RE = Regex("^V(\\d+)\\.(\\d{2})$")
        private val LOCATION_TAG_RE = Regex(
            "(?:^|/)coppea/RSS-Reader/releases/tag/(V\\d+\\.\\d{2})(?:[?#].*)?$",
        )
        private val BODY_LINK_TAG_RE = Regex(
            "/coppea/RSS-Reader/releases/tag/(V\\d+\\.\\d{2})(?=[\"'?#\\s<])",
        )
        private val BODY_JSON_TAG_RE = Regex(
            "\"tag_name\"\\s*:\\s*\"(V\\d+\\.\\d{2})\"",
        )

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
            if (presetId == PRESET_CUSTOM) {
                val normalized = normalizeProxyPrefix(customUrl).getOrNull().orEmpty()
                if (normalized.isEmpty()) return "自定义（未配置）"
                val host = runCatching { URI(normalized).host }.getOrNull().orEmpty()
                return "自定义（${host.ifBlank { "自定义" }}）"
            }
            return PROXY_PRESETS.firstOrNull { it.id == presetId }?.label ?: "直连 GitHub"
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
    }
}
