package cn.coppea.rssreader.feature.rss

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI

/**
 * Intercepts WebView image sub-requests so article images share Coil's DiskCache and
 * OkHttp's HTTP/2 connection pool + Brotli/disk cache instead of hitting Chromium's
 * isolated network stack.
 */
object ArticleImageInterceptor {
    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "ico", "svg",
    )

    fun isInterceptableImageRequest(
        url: String,
        method: String,
        isForMainFrame: Boolean,
        acceptHeader: String?,
        secFetchDest: String? = null,
    ): Boolean {
        if (isForMainFrame) return false
        if (!method.equals("GET", ignoreCase = true)) return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false

        val dest = secFetchDest?.trim()?.lowercase().orEmpty()
        if (dest.isNotEmpty() && dest != "image") return false

        val accept = acceptHeader?.trim()?.lowercase().orEmpty()
        if (accept.contains("text/html") || accept.contains("application/xhtml+xml")) {
            return false
        }

        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase().orEmpty()
        if (host.isEmpty() || host == "localhost" || host == "127.0.0.1") return false

        if (url.contains("/img?")) return true
        if (accept.startsWith("image/")) return true

        val path = parsed.path?.lowercase().orEmpty()
        val ext = path.substringAfterLast('.', missingDelimiterValue = "")
        return ext in IMAGE_EXTENSIONS
    }

    internal fun sniffImageMagicMimeType(bytes: ByteArray): String? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x47.toByte() &&
            bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x38.toByte()
        ) {
            return "image/gif"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }
        if (bytes.size >= 12 &&
            bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte() &&
            bytes[8] == 'a'.code.toByte() &&
            bytes[9] == 'v'.code.toByte() &&
            bytes[10] == 'i'.code.toByte() &&
            bytes[11] == 'f'.code.toByte()
        ) {
            return "image/avif"
        }
        if (bytes.isNotEmpty()) {
            val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8)
            if (head.contains("<svg", ignoreCase = true)) {
                return "image/svg+xml"
            }
        }
        return null
    }

    fun sniffImageMimeType(bytes: ByteArray, url: String): String {
        sniffImageMagicMimeType(bytes)?.let { return it }
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        return when (cleanPath.substringAfterLast('.', missingDelimiterValue = "")) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "avif" -> "image/avif"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            "ico" -> "image/x-icon"
            else -> "image/jpeg"
        }
    }

    internal fun resolveResponseMimeType(
        rawContentType: String?,
        bytes: ByteArray,
        url: String,
    ): String {
        val rawCt = rawContentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (rawCt.startsWith("image/")) {
            return rawCt
        }
        sniffImageMagicMimeType(bytes)?.let { return it }
        if (rawCt.isNotEmpty() && rawCt != "application/octet-stream" && rawCt != "binary/octet-stream") {
            return rawCt
        }
        return sniffImageMimeType(bytes, url)
    }

    internal fun extractCharset(rawContentType: String?): String? {
        if (rawContentType.isNullOrBlank()) return null
        val parts = rawContentType.split(';').drop(1)
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.startsWith("charset=", ignoreCase = true)) {
                return trimmed.substringAfter('=').trim().trim('"', '\'').takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    @OptIn(ExperimentalCoilApi::class)
    fun intercept(
        request: WebResourceRequest,
        imageLoader: ImageLoader,
        imageHttpClient: OkHttpClient,
    ): WebResourceResponse? {
        val url = request.url?.toString().orEmpty()
        val headers = request.requestHeaders ?: emptyMap()
        val acceptHeader = headers.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value
        val secFetchDest = headers.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }?.value
        if (!isInterceptableImageRequest(url, request.method.orEmpty(), request.isForMainFrame, acceptHeader, secFetchDest)) {
            return null
        }

        // 1. Reuse Coil's disk cache when the thumbnail was already fetched by the timeline
        val cachedBytes = runCatching {
            imageLoader.diskCache?.openSnapshot(url)?.use { snap ->
                snap.data.toFile().readBytes()
            }
        }.getOrNull()
        if (cachedBytes != null && cachedBytes.isNotEmpty()) {
            val mime = sniffImageMimeType(cachedBytes, url)
            return WebResourceResponse(
                mime,
                null,
                200,
                "OK",
                mapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "X-Image-Source" to "coil-disk",
                ),
                ByteArrayInputStream(cachedBytes),
            )
        }

        // 2. Fetch via shared OkHttp image client (HTTP/2 pool + disk cache)
        val reqBuilder = Request.Builder().url(url).get()
        if (!acceptHeader.isNullOrBlank()) {
            reqBuilder.header("Accept", acceptHeader)
        } else {
            reqBuilder.header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        }
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
        if (!referer.isNullOrBlank() && !referer.contains("://localhost")) {
            reqBuilder.header("Referer", referer)
        }

        return try {
            imageHttpClient.newCall(reqBuilder.build()).execute().use { res ->
                if (!res.isSuccessful) {
                    return@use emptyErrorResponse(res.code, res.message.ifBlank { "Error" })
                }
                val bytes = res.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) {
                    return@use emptyErrorResponse(502, "Empty Body")
                }
                val rawContentType = res.header("Content-Type")
                val mime = resolveResponseMimeType(rawContentType, bytes, url)
                val encoding = if (!mime.startsWith("image/")) extractCharset(rawContentType) else null
                WebResourceResponse(
                    mime,
                    encoding,
                    res.code,
                    res.message.ifBlank { "OK" },
                    mapOf("Access-Control-Allow-Origin" to "*"),
                    ByteArrayInputStream(bytes),
                )
            }
        } catch (_: IOException) {
            // Fail fast so article.js <img onerror> switches straight to data-proxy-src
            emptyErrorResponse(502, "Network Error")
        }
    }

    private fun emptyErrorResponse(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "UTF-8",
            code.coerceIn(400, 599),
            reason,
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0)),
        )
}
