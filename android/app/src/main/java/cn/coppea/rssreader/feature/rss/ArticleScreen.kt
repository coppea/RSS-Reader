package cn.coppea.rssreader.feature.rss

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.ClipboardHelper
import coil.ImageLoader
import coil.compose.AsyncImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

private data class LightboxState(
    val urls: List<String>,
    val index: Int,
)

private data class VideoModalState(
    val url: String,
    val isDirect: Boolean,
)

private class RssWebBridge(
    private val onImageClickCb: (urlsJson: String, index: Int) -> Unit,
    private val onImageFallbackCb: (host: String) -> Unit,
    private val onVideoClickCb: (url: String, isDirect: Boolean) -> Unit,
    private val onScrollCb: (progress: Float, hideBar: Boolean) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onImageClick(urlsJson: String, index: Int) {
        mainHandler.post { onImageClickCb(urlsJson, index) }
    }

    @JavascriptInterface
    fun onImageFallback(host: String) {
        mainHandler.post { onImageFallbackCb(host) }
    }

    @JavascriptInterface
    fun onVideoClick(url: String, isDirect: Boolean) {
        mainHandler.post { onVideoClickCb(url, isDirect) }
    }

    @JavascriptInterface
    fun onScroll(progress: Float, hideBar: Boolean) {
        mainHandler.post { onScrollCb(progress.coerceIn(0f, 1f), hideBar) }
    }
}

private fun attachRssBridge(webView: WebView, bridge: RssWebBridge) {
    webView.addJavascriptInterface(bridge, "RssBridge")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArticleScreen(
    initialEntryId: Long,
    store: RssStore,
    imageLoader: ImageLoader,
    clipboardHelper: ClipboardHelper,
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MochiTheme.colorScheme
    val isDark = cs.isDark
    val orange = appTone(AppTone.Orange)
    val amber = appTone(AppTone.Amber)

    var activeEntryId by remember(initialEntryId) { mutableStateOf(initialEntryId) }
    var detail by remember(activeEntryId) { mutableStateOf(state.entryCache[activeEntryId]) }
    var loadingEntry by remember(activeEntryId) { mutableStateOf(detail == null) }
    var extracting by remember(activeEntryId) { mutableStateOf(false) }
    var loadError by remember(activeEntryId) { mutableStateOf<String?>(null) }

    // 0 = Feed, 1 = 全文, 2 = 原页
    var mode by remember(activeEntryId) { mutableIntStateOf(0) }
    var readProgress by remember(activeEntryId) { mutableFloatStateOf(0f) }
    var hideChrome by remember(activeEntryId) { mutableStateOf(false) }
    var lastLoadedKey by remember { mutableStateOf("") }

    var lightbox by remember { mutableStateOf<LightboxState?>(null) }
    var videoModal by remember { mutableStateOf<VideoModalState?>(null) }
    val appearanceSheet = rememberSaveableMochiSheetState()

    val openExternal: (String) -> Unit = { rawUrl ->
        if (rawUrl.isNotBlank()) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            } catch (_: ActivityNotFoundException) {
                clipboardHelper.copy("rss_url", rawUrl)
                toast.show("未能打开浏览器，已复制链接")
            }
        }
    }

    val navIds = state.navigableIds
    val activeIdx = navIds.indexOf(activeEntryId)
    val prevId = if (activeIdx > 0) navIds[activeIdx - 1] else null
    val nextId = if (activeIdx >= 0 && activeIdx < navIds.lastIndex) navIds[activeIdx + 1] else null

    // Sync cached detail updates (star/read/extract)
    LaunchedEffect(activeEntryId, state.entryCache[activeEntryId]) {
        val cached = state.entryCache[activeEntryId]
        if (cached != null) detail = cached
    }

    // Load entry from API when activeEntryId changes
    LaunchedEffect(activeEntryId) {
        loadError = null
        val cached = state.entryCache[activeEntryId]
        if (cached == null) {
            loadingEntry = true
        } else {
            detail = cached
            loadingEntry = false
        }
        store.loadEntry(activeEntryId)
            .onSuccess { d ->
                detail = d
                loadingEntry = false
                mode = when {
                    d.preferIframe && d.url.isNotBlank() -> 2
                    d.extractionStatus == "ok" && !d.extractedHtml.isNullOrBlank() -> 1
                    else -> 0
                }
                if (!d.read) {
                    store.setEntryState(d.id, read = true)
                }
            }
            .onFailure { err ->
                loadingEntry = false
                loadError = err.message ?: "加载文章失败"
            }
    }

    // Single remembered WebView instance for smooth prev/next switching
    val bgInt = if (isDark) AndroidColor.BLACK else AndroidColor.WHITE
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val bridge: RssWebBridge = remember(store) {
        RssWebBridge(
            onImageClickCb = { urlsJson, idx ->
                val list = runCatching {
                    Json.decodeFromString<List<String>>(urlsJson)
                }.getOrDefault(emptyList()).filter { it.isNotBlank() }
                if (list.isNotEmpty()) {
                    lightbox = LightboxState(urls = list, index = idx.coerceIn(0, list.lastIndex))
                }
            },
            onImageFallbackCb = { host -> store.reportImgHost(host) },
            onVideoClickCb = { url, isDirect ->
                if (url.isNotBlank()) videoModal = VideoModalState(url = url, isDirect = isDirect)
            },
            onScrollCb = { progress, hidden ->
                readProgress = progress
                hideChrome = hidden
            },
        )
    }

    val currentModeRef = remember { mutableIntStateOf(mode) }
    currentModeRef.intValue = mode

    // Render HTML or load original URL when entry/mode changes
    LaunchedEffect(detail?.id, detail?.extractedHtml, mode, state.config.normalizedBase) {
        val d = detail ?: return@LaunchedEffect
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (mode == 1 && d.extractedHtml.isNullOrBlank() && !extracting) {
            extracting = true
            store.extractEntry(d.id)
                .onSuccess { res ->
                    if (res.status != "ok" || res.extractedHtml.isNullOrBlank()) {
                        toast.show("正文抽取失败", subtitle = res.error ?: "可尝试切换「原页」")
                        mode = 0
                    }
                }
                .onFailure { err ->
                    toast.show("正文抽取失败", subtitle = err.message)
                    mode = 0
                }
            extracting = false
            return@LaunchedEffect
        }

        val renderKey = when (mode) {
            2 -> "orig:${d.id}:${d.url}"
            1 -> "ext:${d.id}:${d.extractedHtml.hashCode()}"
            else -> "feed:${d.id}:${d.feedHtml.hashCode()}"
        }
        if (renderKey == lastLoadedKey) return@LaunchedEffect
        lastLoadedKey = renderKey

        if (mode == 2) {
            if (d.url.isNotBlank()) {
                wv.loadUrl(d.url)
            } else {
                toast.show("该文章缺少原文链接")
                mode = 0
            }
        } else {
            val htmlBody = if (mode == 1) d.extractedHtml.orEmpty() else d.feedHtml
            val doc = ArticleHtmlBuilder.buildDocument(
                entry = d,
                bodyHtml = htmlBody,
                serverBase = state.config.normalizedBase,
                isDark = isDark,
                fontSizeSp = state.prefs.fontSizeSp,
                lineHeight = state.prefs.lineHeight,
            )
            wv.loadDataWithBaseURL(
                d.url.ifBlank { state.config.normalizedBase.ifBlank { "https://localhost/" } },
                doc,
                "text/html",
                "UTF-8",
                null,
            )
        }
    }

    // Live CSS variable update when font size, line height, or dark mode changes (no reload)
    LaunchedEffect(isDark, state.prefs.fontSizeSp, state.prefs.lineHeight, mode) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        wv.setBackgroundColor(bgInt)
        if (mode != 2) {
            wv.evaluateJavascript(
                ArticleHtmlBuilder.buildStyleUpdateJs(
                    isDark = isDark,
                    fontSizeSp = state.prefs.fontSizeSp,
                    lineHeight = state.prefs.lineHeight,
                ),
                null,
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface("RssBridge")
                wv.destroy()
            }
            webViewRef.value = null
        }
    }

    val isStarred = detail?.starred ?: state.entries.firstOrNull { it.id == activeEntryId }?.starred ?: false
    val headerBg = if (isDark) Color(0xE6000000) else Color(0xEBF7F7FA)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isDark) Color.Black else Color.White),
    ) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(bgInt)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = false
                    settings.displayZoomControls = false
                    settings.setSupportZoom(false)
                    attachRssBridge(this, bridge)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            if (target.isEmpty()) return false
                            if (currentModeRef.intValue == 2) return false
                            if (target.startsWith("http://") || target.startsWith("https://")) {
                                openExternal(target)
                                return true
                            }
                            return false
                        }
                    }
                    webViewRef.value = this
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (loadingEntry || extracting) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (isDark) Color(0x88000000) else Color(0x88FFFFFF)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MochiActivityIndicator(size = 24.dp, color = orange)
                    Text(
                        text = if (extracting) "正在抽取全文…" else "加载中…",
                        style = MochiTheme.textStyles.footnote,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else if (!loadError.isNullOrBlank() && detail == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = loadError.orEmpty(),
                    style = MochiTheme.textStyles.body,
                    color = cs.error,
                )
            }
        }

        // Auto-hiding immersive top bar + 2dp progress indicator
        AnimatedVisibility(
            visible = !hideChrome || mode == 2,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MochiBackButton(history = backTitle)

                    MochiSegmentedControl(
                        selectedIndex = mode,
                        onSelect = { mode = it },
                        items = persistentListOf("Feed", "全文", "原页"),
                        behavior = MochiSegmentedDefaults.behavior(height = 32.dp),
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )

                    MochiBarGroup(navId = "article.actions") {
                        MochiBarGroupItem(
                            onClick = {
                                scope.launch {
                                    store.setEntryState(activeEntryId, starred = !isStarred)
                                        .onSuccess {
                                            toast.show(if (!isStarred) "已加入星标" else "已取消星标")
                                        }
                                        .onFailure { toast.show("操作失败", subtitle = it.message) }
                                }
                            },
                            navId = "article.star",
                            contentKey = "star",
                            modifier = Modifier.semantics { contentDescription = if (isStarred) "取消星标" else "星标" },
                        ) {
                            MochiLucideIcon(
                                name = "star",
                                size = 19.dp,
                                tint = if (isStarred) amber else cs.onSurface,
                            )
                        }
                        MochiBarGroupItem(
                            onClick = { appearanceSheet.show() },
                            navId = "article.aa",
                            contentKey = "aa",
                            modifier = Modifier.semantics { contentDescription = "排版设置" },
                        ) {
                            MochiLucideIcon("type", size = 19.dp)
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(if (isDark) Color(0x33FFFFFF) else Color(0x14000000)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(readProgress.coerceIn(0f, 1f))
                            .background(orange),
                    )
                }
            }
        }

        // Bottom prev/next pills
        AnimatedVisibility(
            visible = !hideChrome && (prevId != null || nextId != null),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (prevId != null) {
                    MochiSurface(
                        shape = MochiCapsule,
                        color = if (isDark) Color(0xCC1C1C1E) else Color(0xE6FFFFFF),
                        contentColor = cs.onSurface,
                        onClick = {
                            hideChrome = false
                            readProgress = 0f
                            activeEntryId = prevId
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MochiLucideIcon("chevron-left", size = 16.dp)
                            Text("上一篇", style = MochiTheme.textStyles.footnote)
                        }
                    }
                }
                if (nextId != null) {
                    MochiSurface(
                        shape = MochiCapsule,
                        color = if (isDark) Color(0xCC1C1C1E) else Color(0xE6FFFFFF),
                        contentColor = cs.onSurface,
                        onClick = {
                            hideChrome = false
                            readProgress = 0f
                            activeEntryId = nextId
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("下一篇", style = MochiTheme.textStyles.footnote)
                            MochiLucideIcon("chevron-right", size = 16.dp)
                        }
                    }
                }
            }
        }
    }

    // Typography & actions sheet
    MochiSheet(state = appearanceSheet) {
        MochiSheetHeader(
            title = "排版与操作",
            actions = {
                MochiBarIconButton(
                    onClick = { appearanceSheet.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            val fontLabels = remember { ReaderPrefs.FONT_SIZES.map { "$it" }.toImmutableList() }
            val fontIdx = ReaderPrefs.FONT_SIZES.indexOf(state.prefs.fontSizeSp).coerceAtLeast(0)
            val lhLabels = remember { ReaderPrefs.LINE_HEIGHT_LABELS.toImmutableList() }
            val lhIdx = ReaderPrefs.LINE_HEIGHTS.indices
                .minByOrNull { kotlin.math.abs(ReaderPrefs.LINE_HEIGHTS[it] - state.prefs.lineHeight) }
                ?: 1

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 16.dp),
            ) {
                MochiListSection(header = "阅读排版") {
                    MochiListRow(
                        title = "字号",
                        trailing = {
                            MochiSegmentedControl(
                                selectedIndex = fontIdx,
                                onSelect = { idx ->
                                    val sp = ReaderPrefs.FONT_SIZES.getOrElse(idx) { 16 }
                                    store.updatePrefs { it.copy(fontSizeSp = sp) }
                                },
                                items = fontLabels,
                                behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                            )
                        },
                    )
                    MochiListRow(
                        title = "行距",
                        trailing = {
                            MochiSegmentedControl(
                                selectedIndex = lhIdx,
                                onSelect = { idx ->
                                    val lh = ReaderPrefs.LINE_HEIGHTS.getOrElse(idx) { 1.75f }
                                    store.updatePrefs { it.copy(lineHeight = lh) }
                                },
                                items = lhLabels,
                                behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                            )
                        },
                    )
                }

                MochiListSection(header = "文章操作") {
                    MochiListButton(
                        text = "重新抽取全文",
                        onClick = {
                            appearanceSheet.hide()
                            val d = detail ?: return@MochiListButton
                            extracting = true
                            scope.launch {
                                store.extractEntry(d.id)
                                    .onSuccess { res ->
                                        if (res.status == "ok") {
                                            lastLoadedKey = ""
                                            mode = 1
                                            toast.show("已更新全文")
                                        } else {
                                            toast.show("抽取失败", subtitle = res.error)
                                        }
                                    }
                                    .onFailure { toast.show("抽取失败", subtitle = it.message) }
                                extracting = false
                            }
                        },
                    )
                    MochiListButton(
                        text = "在浏览器打开原文",
                        onClick = {
                            appearanceSheet.hide()
                            detail?.url?.let(openExternal)
                        },
                    )
                    MochiListButton(
                        text = "复制原文链接",
                        onClick = {
                            appearanceSheet.hide()
                            val url = detail?.url.orEmpty()
                            if (url.isNotBlank()) {
                                clipboardHelper.copy("rss_url", url)
                                toast.show("已复制原文链接")
                            }
                        },
                    )
                }
            }
        }
    }

    // Native fullscreen image lightbox with pinch & double-tap zoom
    lightbox?.let { lb ->
        BackHandler { lightbox = null }
        ImageLightboxOverlay(
            urls = lb.urls,
            initialIndex = lb.index,
            imageLoader = imageLoader,
            onDismiss = { lightbox = null },
        )
    }

    // Frameless modal video player (zero header/close buttons; tap outside or back to dismiss)
    videoModal?.let { vm ->
        BackHandler { videoModal = null }
        FramelessVideoOverlay(
            url = vm.url,
            isDirect = vm.isDirect,
            onDismiss = { videoModal = null },
        )
    }
}

@Composable
private fun ImageLightboxOverlay(
    urls: List<String>,
    initialIndex: Int,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
) {
    var currentIdx by remember(urls, initialIndex) { mutableIntStateOf(initialIndex) }
    var scale by remember(currentIdx) { mutableFloatStateOf(1f) }
    var offsetX by remember(currentIdx) { mutableFloatStateOf(0f) }
    var offsetY by remember(currentIdx) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(currentIdx) {
                detectTapGestures(
                    onTap = { onDismiss() },
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        } else {
                            scale = 2f
                        }
                    },
                )
            }
            .pointerInput(currentIdx) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = nextScale
                    if (nextScale > 1.02f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = urls.getOrNull(currentIdx).orEmpty(),
            imageLoader = imageLoader,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY,
                ),
        )

        if (urls.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MochiSurface(
                    shape = MochiCapsule,
                    color = Color(0x991C1C1E),
                    contentColor = Color.White,
                    onClick = { if (currentIdx > 0) currentIdx -= 1 },
                ) {
                    Box(modifier = Modifier.padding(10.dp)) {
                        MochiLucideIcon("chevron-left", size = 18.dp, tint = Color.White)
                    }
                }
                Text(
                    text = "${currentIdx + 1} / ${urls.size}",
                    style = MochiTheme.textStyles.footnote,
                    color = Color.White,
                )
                MochiSurface(
                    shape = MochiCapsule,
                    color = Color(0x991C1C1E),
                    contentColor = Color.White,
                    onClick = { if (currentIdx < urls.lastIndex) currentIdx += 1 },
                ) {
                    Box(modifier = Modifier.padding(10.dp)) {
                        MochiLucideIcon("chevron-right", size = 18.dp, tint = Color.White)
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FramelessVideoOverlay(
    url: String,
    isDirect: Boolean,
    onDismiss: () -> Unit,
) {
    val playerHtml = remember(url, isDirect) {
        ArticleHtmlBuilder.buildVideoModalHtml(url, isDirect)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .aspectRatio(16f / 9f)
                .clip(MochiRoundedRectangle(14.dp))
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.BLACK)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        loadDataWithBaseURL(url, playerHtml, "text/html", "UTF-8", null)
                    }
                },
                onRelease = { wv ->
                    wv.stopLoading()
                    wv.destroy()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
