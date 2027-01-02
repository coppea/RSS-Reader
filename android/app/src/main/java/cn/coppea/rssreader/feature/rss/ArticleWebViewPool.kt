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
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.serialization.json.Json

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
}

/**
 * Single-instance pre-warmed WebView pool for instant article open & zero cold-start teardown.
 *
 * Schedules creation of one WebView during main-thread idle time with the static reader shell
 * (`article.css` / `article.js`) already parsed. On entry open, the view is reparented with the
 * current Activity context and articles swap in place via `window.__applyArticle`. On exit, media
 * and DOM are cleared and the context is swapped back to `applicationContext` to avoid leaks.
 */
class ArticleWebViewPool(private val appContext: Context) {
    private val jsonCodec = Json { ignoreUnknownKeys = true }
    private var idle: PooledArticleWebView? = null
    private var warmUpScheduled = false
    private var lastDark: Boolean = false

    fun scheduleWarmUp(isDark: Boolean) {
        lastDark = isDark
        if (warmUpScheduled) return
        warmUpScheduled = true
        Handler(Looper.getMainLooper()).post {
            Looper.myQueue().addIdleHandler {
                if (idle == null) {
                    runCatching { idle = createAndLoadShell(appContext, lastDark) }
                }
                false
            }
        }
    }

    fun updateTheme(isDark: Boolean) {
        lastDark = isDark
        val pooled = idle ?: return
        pooled.webView.setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
        if (pooled.shellReady) {
            val theme = if (isDark) "dark" else "light"
            pooled.webView.evaluateJavascript("document.documentElement.dataset.theme='$theme';", null)
        }
    }

    internal fun acquire(activityContext: Context, isDark: Boolean): PooledArticleWebView {
        val existing = idle
        idle = null
        if (existing != null) {
            (existing.webView.parent as? ViewGroup)?.removeView(existing.webView)
            existing.contextWrapper.baseContext = activityContext
            existing.webView.setBackgroundColor(if (isDark) AndroidColor.BLACK else AndroidColor.WHITE)
            return existing
        }
        return createAndLoadShell(activityContext, isDark)
    }

    internal fun release(instance: PooledArticleWebView) {
        (instance.webView.parent as? ViewGroup)?.removeView(instance.webView)
        instance.bridgeProxy.listener = null
        instance.clientProxy.delegate = null
        instance.webView.setOnScrollChangeListener(null)
        instance.webView.setFindListener(null)
        instance.webView.clearMatches()
        instance.webView.scrollTo(0, 0)
        if (instance.shellReady) {
            instance.webView.evaluateJavascript("window.__resetArticle && window.__resetArticle();", null)
        }
        instance.contextWrapper.baseContext = appContext
        if (idle == null) {
            idle = instance
        } else {
            destroyWebView(instance.webView)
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
