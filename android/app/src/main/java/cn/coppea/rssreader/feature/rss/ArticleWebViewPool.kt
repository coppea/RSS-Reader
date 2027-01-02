package cn.coppea.rssreader.feature.rss

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import coil.ImageLoader
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

interface ArticleBridgeListener {
    fun onImageClick(urlsJson: String, index: Int)
    fun onImageFallback(host: String)
    fun onScroll(progress: Float, atBottom: Boolean)
    fun onBlocksReady(blocksJson: String)
    fun onRetryExtract()
    fun onSummaryAction(action: String)
    fun onTapBody()
    fun onFeedClick()
    fun onTitleClick()
    fun onNavigateAdjacent(direction: String)
}

interface ArticleWebClientDelegate {
    fun onShellReady()
    fun onOpenExternal(url: String)
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideCustomView()
}

internal class ArticleBridgeProxy {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var listener: ArticleBridgeListener? = null

    @JavascriptInterface
    fun onImageClick(urlsJson: String, index: Int) {
        mainHandler.post { listener?.onImageClick(urlsJson, index) }
    }

    @JavascriptInterface
    fun onImageFallback(host: String) {
        mainHandler.post { listener?.onImageFallback(host) }
    }

    @JavascriptInterface
    fun onScroll(progress: Float, atBottom: Boolean) {
        val safeProgress = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
        mainHandler.post { listener?.onScroll(safeProgress, atBottom) }
    }

    @JavascriptInterface
    fun onBlocksReady(blocksJson: String) {
        mainHandler.post { listener?.onBlocksReady(blocksJson) }
    }

    @JavascriptInterface
    fun onRetryExtract() {
        mainHandler.post { listener?.onRetryExtract() }
    }

    @JavascriptInterface
    fun onSummaryAction(action: String) {
        mainHandler.post { listener?.onSummaryAction(action) }
    }

    @JavascriptInterface
    fun onTapBody() {
        mainHandler.post { listener?.onTapBody() }
    }

    @JavascriptInterface
    fun onFeedClick() {
        mainHandler.post { listener?.onFeedClick() }
    }

    @JavascriptInterface
    fun onTitleClick() {
        mainHandler.post { listener?.onTitleClick() }
    }

    @JavascriptInterface
    fun onNavigateAdjacent(direction: String) {
        mainHandler.post { listener?.onNavigateAdjacent(direction) }
    }
}

internal class ArticleWebClientProxy {
    @Volatile
    var delegate: ArticleWebClientDelegate? = null
}

internal class PooledArticleWebView(
    val webView: WebView,
    val contextWrapper: MutableContextWrapper,
    val bridgeProxy: ArticleBridgeProxy,
    val clientProxy: ArticleWebClientProxy,
) {
    @Volatile
    var shellReady: Boolean = false

    @Volatile
    var prerenderedEntryId: Long? = null

    @Volatile
    var prerenderedKey: String = ""

    @Volatile
    var prerenderedStyleVarsJson: String = ""

    @Volatile
    var prerenderedNavJs: String = ""

    @Volatile
    var prerenderedSummaryPayloadJson: String = ""

    @Volatile
    var pendingPrerenderJs: String? = null

    fun clearPrerenderMetadata() {
        prerenderedEntryId = null
        prerenderedKey = ""
        prerenderedStyleVarsJson = ""
        prerenderedNavJs = ""
        prerenderedSummaryPayloadJson = ""
        pendingPrerenderJs = null
    }
}

/**
 * Dual-slot pre-warmed WebView pool for instant article open & 0ms next-article swap.
 *
 * Maintains an `idle` slot for Touch-Down / entry-open prerendering and an optional `standby`
 * slot for pre-rendering the next article while reading. Image sub-requests are intercepted
 * through [ArticleImageInterceptor] to share Coil's disk cache and OkHttp's connection pool.
 */
class ArticleWebViewPool(
    private val appContext: Context,
    private val imageLoader: ImageLoader? = null,
    private val imageHttpClient: OkHttpClient? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val jsonCodec = Json { ignoreUnknownKeys = true }
    private var idle: PooledArticleWebView? = null
    private var standby: PooledArticleWebView? = null
    private var warmUpScheduled = false
    private var standbyWarmScheduled = false
    private var lastDark: Boolean = false

    fun scheduleWarmUp(isDark: Boolean) {
        lastDark = isDark
        if (warmUpScheduled) return
        warmUpScheduled = true
        mainHandler.postDelayed({
            Looper.myQueue().addIdleHandler {
                if (idle == null) {
                    runCatching { idle = createAndLoadShell(appContext, lastDark) }
                }
                false
            }
        }, 650L)
    }

    fun warmStandby(isDark: Boolean) {
        lastDark = isDark
        if (standby != null || standbyWarmScheduled) return
        standbyWarmScheduled = true
        mainHandler.post {
            Looper.myQueue().addIdleHandler {
                standbyWarmScheduled = false
                if (standby == null) {
                    runCatching { standby = createAndLoadShell(appContext, lastDark) }
                }
                false
            }
        }
    }

    fun updateTheme(isDark: Boolean) {
        lastDark = isDark
        val applyTo: (PooledArticleWebView?) -> Unit = { pooled ->
            if (pooled != null) {
                pooled.webView.setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
                if (pooled.shellReady) {
                    val theme = if (isDark) "dark" else "light"
                    pooled.webView.evaluateJavascript("document.documentElement.dataset.theme='$theme';", null)
                }
            }
        }
        applyTo(idle)
        applyTo(standby)
    }

    fun prerender(
        entryId: Long,
        renderKey: String,
        applyJs: String,
        isDark: Boolean,
        styleVarsJson: String = "",
        navJs: String = "",
        summaryPayloadJson: String = "",
    ) {
        lastDark = isDark
        mainHandler.post {
            val target = idle ?: standby ?: return@post
            if (target.prerenderedEntryId == entryId && target.prerenderedKey == renderKey) {
                return@post
            }
            target.prerenderedEntryId = entryId
            target.prerenderedKey = renderKey
            target.prerenderedStyleVarsJson = styleVarsJson
            target.prerenderedNavJs = navJs
            target.prerenderedSummaryPayloadJson = summaryPayloadJson
            target.webView.setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
            if (target.shellReady) {
                target.pendingPrerenderJs = null
                target.webView.scrollTo(0, 0)
                target.webView.evaluateJavascript(applyJs, null)
            } else {
                target.pendingPrerenderJs = applyJs
            }
        }
    }

    internal fun tryAcquirePrerendered(
        activityContext: Context,
        isDark: Boolean,
        entryId: Long,
    ): PooledArticleWebView? {
        val fromStandby = standby
        if (fromStandby != null && fromStandby.shellReady &&
            fromStandby.prerenderedEntryId == entryId &&
            fromStandby.prerenderedKey.isNotEmpty()
        ) {
            standby = null
            return attachForUse(fromStandby, activityContext, isDark)
        }
        val fromIdle = idle
        if (fromIdle != null && fromIdle.shellReady &&
            fromIdle.prerenderedEntryId == entryId &&
            fromIdle.prerenderedKey.isNotEmpty()
        ) {
            idle = null
            return attachForUse(fromIdle, activityContext, isDark)
        }
        return null
    }

    internal fun acquire(
        activityContext: Context,
        isDark: Boolean,
        preferredEntryId: Long? = null,
    ): PooledArticleWebView {
        if (preferredEntryId != null) {
            tryAcquirePrerendered(activityContext, isDark, preferredEntryId)?.let { return it }
            val idleSlot = idle
            if (idleSlot != null && idleSlot.prerenderedEntryId == preferredEntryId) {
                idle = null
                return attachForUse(idleSlot, activityContext, isDark)
            }
            val standbySlot = standby
            if (standbySlot != null && standbySlot.prerenderedEntryId == preferredEntryId) {
                standby = null
                return attachForUse(standbySlot, activityContext, isDark)
            }
        }
        val existingIdle = idle
        if (existingIdle != null) {
            idle = null
            return attachForUse(existingIdle, activityContext, isDark)
        }
        val existingStandby = standby
        if (existingStandby != null) {
            standby = null
            return attachForUse(existingStandby, activityContext, isDark)
        }
        return createAndLoadShell(activityContext, isDark)
    }

    private fun attachForUse(
        pooled: PooledArticleWebView,
        activityContext: Context,
        isDark: Boolean,
    ): PooledArticleWebView {
        (pooled.webView.parent as? ViewGroup)?.removeView(pooled.webView)
        pooled.contextWrapper.baseContext = activityContext
        pooled.webView.setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
        return pooled
    }

    internal fun release(instance: PooledArticleWebView, keepStandby: Boolean = false) {
        (instance.webView.parent as? ViewGroup)?.removeView(instance.webView)
        instance.bridgeProxy.listener = null
        instance.clientProxy.delegate = null
        instance.webView.setOnScrollChangeListener(null)
        instance.webView.setFindListener(null)
        instance.webView.clearMatches()
        instance.webView.scrollTo(0, 0)
        instance.clearPrerenderMetadata()
        if (instance.shellReady) {
            instance.webView.evaluateJavascript("window.__resetArticle && window.__resetArticle();", null)
        }
        instance.contextWrapper.baseContext = appContext
        when {
            idle == null -> idle = instance
            keepStandby && standby == null -> standby = instance
            else -> destroyWebView(instance.webView)
        }
    }

    internal fun releaseStandbyIfUnused() {
        val extra = standby ?: return
        if (idle != null) {
            standby = null
            destroyWebView(extra.webView)
        }
    }

    private fun destroyWebView(webView: WebView) {
        runCatching {
            webView.stopLoading()
            webView.removeJavascriptInterface("RssBridge")
            webView.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createAndLoadShell(initialContext: Context, isDark: Boolean): PooledArticleWebView {
        val contextWrapper = MutableContextWrapper(initialContext)
        val bridgeProxy = ArticleBridgeProxy()
        val clientProxy = ArticleWebClientProxy()
        val webView = WebView(contextWrapper)
        val pooled = PooledArticleWebView(
            webView = webView,
            contextWrapper = contextWrapper,
            bridgeProxy = bridgeProxy,
            clientProxy = clientProxy,
        )

        webView.apply {
            setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = false
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
            isScrollbarFadingEnabled = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.setSupportZoom(false)
            addJavascriptInterface(bridgeProxy, "RssBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    val active = clientProxy.delegate
                    if (active != null && callback != null) {
                        active.onShowCustomView(view, callback)
                    } else {
                        callback?.onCustomViewHidden()
                    }
                }

                override fun onHideCustomView() {
                    clientProxy.delegate?.onHideCustomView()
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val loader = imageLoader
                    val client = imageHttpClient
                    if (request != null && loader != null && client != null) {
                        ArticleImageInterceptor.intercept(request, loader, client)?.let { return it }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val target = view ?: return
                    target.evaluateJavascript(
                        "(document.documentElement&&document.documentElement.getAttribute('data-render-key'))||''",
                    ) { raw ->
                        val key = runCatching {
                            jsonCodec.decodeFromString<String>(raw.orEmpty())
                        }.getOrNull().orEmpty()
                        if (key == SHELL_RENDER_KEY) {
                            pooled.shellReady = true
                            val pendingJs = pooled.pendingPrerenderJs
                            if (pendingJs != null) {
                                pooled.pendingPrerenderJs = null
                                target.scrollTo(0, 0)
                                target.evaluateJavascript(pendingJs, null)
                            }
                            clientProxy.delegate?.onShellReady()
                        }
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    if (target.isEmpty()) return false
                    val isHttp = target.startsWith("http://") || target.startsWith("https://")
                    if (request?.isForMainFrame == false) {
                        return !isHttp
                    }
                    if (isHttp) {
                        clientProxy.delegate?.onOpenExternal(target)
                    }
                    return true
                }
            }
        }

        val shellHtml = ArticleHtmlBuilder.buildShellDocument(isDark = isDark)
        webView.loadDataWithBaseURL(
            "https://localhost/",
            shellHtml,
            "text/html",
            "UTF-8",
            null,
        )
        return pooled
    }

    private companion object {
        const val SHELL_RENDER_KEY = "shell"
    }
}
