package cn.coppea.rssreader.feature.update

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import cn.coppea.rssreader.core.network.BaseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LatestRelease(
    val tag: String,
    val size: Long?,
    val downloadUrl: String,
)

sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data class Latest(val tag: String) : UpdatePhase
    data class Dev(val remoteTag: String) : UpdatePhase
    data class Available(val tag: String, val size: Long?, val downloadUrl: String) : UpdatePhase
    data class Started(val tag: String) : UpdatePhase
    data class Failed(val message: String) : UpdatePhase
}

/**
 * 手动触发的极简更新器：一次 GitHub API 检查 → DownloadManager 入队下载到系统「下载」目录。
 * 进度、断点续传、失败重试由系统下载器负责；完成后由通知栏或文件管理交给系统安装器，
 * 签名与版本一致性由系统安装器校验。
 */
class AppUpdater(
    private val context: Context,
    baseClient: OkHttpClient,
    val localTag: String,
    private val localVersionCode: Int,
    private val apiUrl: String = API_LATEST_URL,
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _phase = MutableStateFlow<UpdatePhase>(UpdatePhase.Idle)
    val phase: StateFlow<UpdatePhase> = _phase.asStateFlow()

    @Volatile
    private var startedTag: String? = null

    fun check() {
        if (_phase.value == UpdatePhase.Checking) return
        _phase.value = UpdatePhase.Checking
        scope.launch {
            try {
                val release = fetchLatest()
                val currentBuild = localBuild(localVersionCode, localTag)
                val remoteBuild = tagToBuild(release.tag)
                _phase.value = when {
                    currentBuild == null -> UpdatePhase.Dev(release.tag)
                    remoteBuild == null || remoteBuild <= currentBuild -> UpdatePhase.Latest(release.tag)
                    release.tag == startedTag -> UpdatePhase.Started(release.tag)
                    else -> UpdatePhase.Available(release.tag, release.size, release.downloadUrl)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _phase.value = UpdatePhase.Failed(friendlyError(e))
            }
        }
    }

    fun startDownload(available: UpdatePhase.Available, proxyPrefix: String) {
        try {
            val url = applyProxyPrefix(available.downloadUrl, proxyPrefix)
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("rss-reader ${available.tag}")
                .setDescription("RSS Reader 新版本安装包")
                .setMimeType(APK_MIME)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverRoaming(false)
                // 落到公共「下载」目录：系统下载管理器/文件管理可见；同名文件系统会自动加 -1 后缀，不会失败。
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, apkFileName(available.tag))
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: throw IOException("系统下载服务不可用")
            dm.enqueue(request)
            startedTag = available.tag
            _phase.value = UpdatePhase.Started(available.tag)
        } catch (e: Throwable) {
            _phase.value = UpdatePhase.Failed(friendlyError(e))
        }
    }

    private suspend fun fetchLatest(): LatestRelease {
        val request = Request.Builder()
            .url(apiUrl)
            .get()
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!res.isSuccessful) {
                            val message = when (res.code) {
                                403, 429 -> "GitHub API 限流（${res.code}），稍后再试"
                                404 -> "未找到已发布的 Release"
                                else -> "GitHub API 返回 ${res.code}"
                            }
                            if (cont.isActive) cont.resumeWithException(IOException(message))
                            return
                        }
                        val release = runCatching { parseLatestRelease(res.body?.string().orEmpty()) }.getOrNull()
                        if (release == null) {
                            if (cont.isActive) cont.resumeWithException(IOException("发布信息无法解析"))
                        } else if (cont.isActive) {
                            cont.resume(release)
                        }
                    }
                }
            })
        }
    }

    private fun friendlyError(e: Throwable): String {
        val m = e.message?.trim().orEmpty()
        if (m.isNotEmpty()) return m.take(80)
        return if (e is IOException) BaseUrl.classifyNetworkError(e) else "未知错误"
    }

    companion object {
        const val API_LATEST_URL = "https://api.github.com/repos/coppea/RSS-Reader/releases/latest"
        const val LATEST_RELEASE_URL = "https://github.com/coppea/RSS-Reader/releases/latest"
        const val DOWNLOAD_PREFIX = "https://github.com/coppea/RSS-Reader/releases/download/"
        const val APK_MIME = "application/vnd.android.package-archive"

        private val json = Json { ignoreUnknownKeys = true }
        private val TAG_RE = Regex("^V(\\d+)\\.(\\d{2})$")

        fun parseLatestRelease(raw: String): LatestRelease? {
            val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val tag = root.str("tag_name")?.trim()?.takeIf { TAG_RE.matches(it) } ?: return null
            val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val asset = assets.firstOrNull { it.str("name") == "rss-reader-$tag.apk" }
                ?: assets.firstOrNull { it.str("name")?.endsWith(".apk", ignoreCase = true) == true }
            val url = asset?.str("browser_download_url")?.trim()?.takeIf { it.startsWith("https://") }
                ?: downloadUrlFor(tag)
            val size = asset?.long("size")?.takeIf { it > 0L }
            return LatestRelease(tag = tag, size = size, downloadUrl = url)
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

        fun downloadUrlFor(tag: String): String {
            val clean = tag.trim()
            require(TAG_RE.matches(clean)) { "非法版本标签：$tag" }
            return "$DOWNLOAD_PREFIX$clean/rss-reader-$clean.apk"
        }

        /** 公共「下载」目录里的保存文件名；与 release 资产名一致，便于在文件管理里辨认。 */
        fun apkFileName(tag: String): String = "rss-reader-${tag.trim()}.apk"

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
            return Result.success(if (trimmed.endsWith("/")) trimmed else "$trimmed/")
        }

        fun applyProxyPrefix(targetUrl: String, proxyPrefix: String): String {
            val clean = proxyPrefix.trim()
            if (clean.isEmpty()) return targetUrl
            val prefix = if (clean.endsWith("/")) clean else "$clean/"
            return "$prefix$targetUrl"
        }
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
