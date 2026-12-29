package cn.coppea.rssreader.feature.rss

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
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
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softNeutralTint
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.core.ui.CustomTabsHelper
import cn.coppea.rssreader.core.ui.MochiCompactSurface
import cn.coppea.rssreader.core.ui.MochiPill
import cn.coppea.rssreader.core.ui.rememberCustomTabsWarmup
import coil.ImageLoader
import coil.compose.AsyncImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberSaveableMochiSheetState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.icons.rememberMochiLucideIcon
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.shape.MochiCapsule
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme

private data class LightboxState(
    val urls: List<String>,
    val index: Int,
)

private class RssWebBridge(
    private val onImageClickCb: (urlsJson: String, index: Int) -> Unit,
    private val onImageFallbackCb: (host: String) -> Unit,
    private val onScrollCb: (progress: Float, hideBar: Boolean, atBottom: Boolean) -> Unit,
    private val onBlocksReadyCb: (blocksJson: String) -> Unit,
    private val onHorizontalSwipeCb: (direction: Int) -> Unit,
    private val onPullOpenHapticCb: () -> Unit,
    private val onPullOpenOriginalCb: () -> Unit,
    private val onRetryExtractCb: () -> Unit,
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
    fun onScroll(progress: Float, hideBar: Boolean, atBottom: Boolean) {
        mainHandler.post { onScrollCb(progress.coerceIn(0f, 1f), hideBar, atBottom) }
    }

    @JavascriptInterface
    fun onBlocksReady(blocksJson: String) {
        mainHandler.post { onBlocksReadyCb(blocksJson) }
    }

    @JavascriptInterface
    fun onHorizontalSwipe(direction: Int) {
        mainHandler.post { onHorizontalSwipeCb(direction) }
    }

    @JavascriptInterface
    fun onPullOpenHaptic() {
        mainHandler.post { onPullOpenHapticCb() }
    }

    @JavascriptInterface
    fun onPullOpenOriginal() {
        mainHandler.post { onPullOpenOriginalCb() }
    }

    @JavascriptInterface
    fun onRetryExtract() {
        mainHandler.post { onRetryExtractCb() }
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
    onOpenAiSettings: () -> Unit = {},
    onRegisterVolumeScroll: (((Boolean) -> Unit)?) -> Unit = {},
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val cs = MochiTheme.colorScheme
    val isDark = cs.isDark
    val orange = appTone(AppTone.Orange)
    val amber = appTone(AppTone.Amber)
    val blue = appTone(AppTone.Blue)
    val purple = appTone(AppTone.Purple)
    val green = appTone(AppTone.Green)
    val jsonCodec = remember { Json { ignoreUnknownKeys = true } }

    var activeEntryId by remember(initialEntryId) { mutableStateOf(initialEntryId) }
    var detail by remember(activeEntryId) { mutableStateOf(state.entryCache[activeEntryId]) }
    var loadingEntry by remember(activeEntryId) { mutableStateOf(detail == null) }
    var extracting by remember(activeEntryId) { mutableStateOf(false) }
    var loadError by remember(activeEntryId) { mutableStateOf<String?>(null) }

    // 0 = Feed, 1 = 全文, 2 = 原页
    val feedFetchFulltext: (Long) -> Boolean = { feedId ->
        state.feeds.firstOrNull { it.id == feedId }?.fetchFulltextOnIngest == true
    }
    var mode by remember(activeEntryId) {
        val saved = store.getEntryViewMode(activeEntryId)
        val initial = detail?.let { d ->
            resolveInitialArticleMode(
                entry = d,
                feedFetchFulltext = feedFetchFulltext(d.feedId),
                savedMode = saved,
                feedDefaultMode = store.getFeedViewMode(d.feedId),
            )
        } ?: (saved ?: 0)
        mutableIntStateOf(initial)
    }
    var hideChrome by remember(activeEntryId, mode) { mutableStateOf(false) }
    var scrollAccumDyDp by remember(activeEntryId, mode) { mutableFloatStateOf(0f) }
    var atBottom by remember(activeEntryId, mode) { mutableStateOf(false) }
    var rememberFeedDefault by remember(activeEntryId, detail?.feedId) {
        mutableStateOf(detail?.feedId?.let { store.getFeedViewMode(it) != null } ?: false)
    }
    var lastLoadedKey by remember { mutableStateOf("") }

    // AI Summary & Bilingual Translation state
    var summaryText by remember(activeEntryId, mode) { mutableStateOf("") }
    var summaryModel by remember(activeEntryId, mode) { mutableStateOf("") }
    var summaryCached by remember(activeEntryId, mode) { mutableStateOf(false) }
    var summaryLoading by remember(activeEntryId, mode) { mutableStateOf(false) }
    var summaryError by remember(activeEntryId, mode) { mutableStateOf<String?>(null) }
    var summaryJob by remember { mutableStateOf<Job?>(null) }

    var translateMode by remember(activeEntryId, mode) { mutableStateOf(AiTranslateMode.ORIGINAL) }
    var translatedTitle by remember(activeEntryId, mode) { mutableStateOf<String?>(null) }
    val translatedBlocks = remember(activeEntryId, mode) { mutableStateMapOf<String, String>() }
    var translatableBlocks by remember(activeEntryId, mode) { mutableStateOf<List<TranslatableBlockDto>>(emptyList()) }
    var translating by remember(activeEntryId, mode) { mutableStateOf(false) }
    var translateDone by remember(activeEntryId, mode) { mutableIntStateOf(0) }
    var translateTotal by remember(activeEntryId, mode) { mutableIntStateOf(0) }
    var translateError by remember(activeEntryId, mode) { mutableStateOf<String?>(null) }
    var translateJob by remember { mutableStateOf<Job?>(null) }
    var autoTrTriggered by remember(activeEntryId, mode) { mutableStateOf(false) }

    var lightbox by remember { mutableStateOf<LightboxState?>(null) }
    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val readerHubSheet = rememberSaveableMochiSheetState()
    var summaryExpanded by remember(activeEntryId, mode) { mutableStateOf(false) }

    val sourceMode = if (mode == 1) "extracted" else "feed"

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun pushTranslationToWebView(targetMode: AiTranslateMode = translateMode, titleOverride: String? = translatedTitle) {
        val wv = webViewRef.value ?: return
        if (mode == 2) return
        val titleArg = if (titleOverride != null) jsonCodec.encodeToString(titleOverride) else "null"
        val mapJson = jsonCodec.encodeToString<Map<String, String>>(translatedBlocks.toMap())
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        wv.evaluateJavascript(
            "window.__applyTranslation && window.__applyTranslation($titleArg, $mapJson, $modeArg);",
            null,
        )
    }

    fun pushTranslationTitleToWebView(titleText: String?, targetMode: AiTranslateMode = translateMode) {
        val wv = webViewRef.value ?: return
        if (mode == 2) return
        val titleArg = if (titleText != null) jsonCodec.encodeToString(titleText) else "null"
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        wv.evaluateJavascript(
            "window.__applyTranslationTitle && window.__applyTranslationTitle($titleArg, $modeArg);",
            null,
        )
    }

    fun pushTranslationBlockToWebView(blockId: String, blockText: String, targetMode: AiTranslateMode = translateMode) {
        val wv = webViewRef.value ?: return
        if (mode == 2) return
        val idArg = jsonCodec.encodeToString(blockId)
        val textArg = jsonCodec.encodeToString(blockText)
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        wv.evaluateJavascript(
            "window.__applyTranslationBlock && window.__applyTranslationBlock($idArg, $textArg, $modeArg);",
            null,
        )
    }

    fun startSummary(force: Boolean) {
        val d = detail ?: return
        if (mode == 2) {
            toast.show("原页模式不支持 AI 总结，请切回 Feed 或全文")
            return
        }
        summaryJob?.cancel()
        summaryLoading = true
        summaryError = null
        summaryCached = false
        if (force) summaryText = ""
        val buf = StringBuilder()
        summaryJob = scope.launch {
            store.streamEntrySummary(
                entryId = d.id,
                sourceMode = sourceMode,
                force = force,
                onMeta = { meta ->
                    scope.launch { summaryModel = meta.model }
                },
                onDelta = { delta ->
                    val nextText = synchronized(buf) {
                        buf.append(delta)
                        buf.toString()
                    }
                    scope.launch { summaryText = nextText }
                },
                onDone = { done ->
                    scope.launch {
                        summaryText = done.markdown
                        summaryModel = done.model
                        summaryCached = done.cached
                    }
                },
            ).onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    summaryError = err.message ?: "总结失败"
                }
            }
            summaryLoading = false
        }
    }

    fun startTranslate(targetMode: AiTranslateMode, force: Boolean = false) {
        val d = detail ?: return
        if (mode == 2) {
            toast.show("原页模式不支持翻译，请切回 Feed 或全文")
            return
        }
        if (translatableBlocks.isEmpty()) {
            toast.show("当前文章暂无可翻译段落")
            return
        }
        translateMode = targetMode
        if (!force && translatedBlocks.isNotEmpty()) {
            pushTranslationToWebView(targetMode)
            return
        }
        translateJob?.cancel()
        translating = true
        translateError = null
        translateDone = 0
        translateTotal = translatableBlocks.size
        if (force) {
            translatedBlocks.clear()
            translatedTitle = null
        }
        translateJob = scope.launch {
            store.streamEntryTranslate(
                entryId = d.id,
                sourceMode = sourceMode,
                title = d.title,
                blocks = translatableBlocks,
                force = force,
                onStart = { start ->
                    scope.launch { translateTotal = start.total }
                },
                onTitle = { ev ->
                    scope.launch {
                        translatedTitle = ev.text
                        translateDone = ev.done
                        translateTotal = ev.total
                        pushTranslationTitleToWebView(ev.text, translateMode)
                    }
                },
                onBlock = { ev ->
                    scope.launch {
                        translatedBlocks[ev.id] = ev.text
                        translateDone = ev.done
                        translateTotal = ev.total
                        pushTranslationBlockToWebView(ev.id, ev.text, translateMode)
                    }
                },
                onDone = { done ->
                    scope.launch {
                        if (done.skippedSameLang) {
                            toast.show("当前文章已是目标语言")
                            translateMode = AiTranslateMode.ORIGINAL
                        } else {
                            if (done.title != null) translatedTitle = done.title
                            translatedBlocks.clear()
                            translatedBlocks.putAll(done.blocks)
                            pushTranslationToWebView(translateMode)
                        }
                    }
                },
            ).onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    translateError = err.message ?: "翻译失败"
                    toast.show("翻译失败", subtitle = translateError)
                }
            }
            translating = false
        }
    }

    val openWithBrowser: (String, Boolean) -> Unit = { rawUrl, useCustomTabs ->
        if (rawUrl.isNotBlank()) {
            val ok = CustomTabsHelper.openUrl(context, rawUrl, isDark, useCustomTabs = useCustomTabs)
            if (!ok) {
                clipboardHelper.copy("rss_url", rawUrl)
                toast.show("未能打开浏览器，已复制链接")
            }
        }
    }

    val openExternal: (String) -> Unit = { rawUrl ->
        openWithBrowser(rawUrl, state.prefs.useCustomTabsForLinks)
    }
    val latestOpenExternal by rememberUpdatedState(openExternal)

    rememberCustomTabsWarmup(
        url = detail?.url,
        enabled = state.prefs.useCustomTabsForLinks || state.prefs.originalPageInCustomTabs,
    )

    val navIds = state.articleNavIds.ifEmpty { state.navigableIds }
    val activeIdx = navIds.indexOf(activeEntryId)
    val prevId = if (activeIdx > 0) navIds[activeIdx - 1] else null
    val nextId = if (activeIdx >= 0 && activeIdx < navIds.lastIndex) navIds[activeIdx + 1] else null

    LaunchedEffect(activeEntryId, state.entryCache[activeEntryId]) {
        val cached = state.entryCache[activeEntryId]
        if (cached != null) detail = cached
    }

    LaunchedEffect(detail?.feedId) {
        detail?.feedId?.let { fid ->
            rememberFeedDefault = store.getFeedViewMode(fid) != null
        }
    }

    // Cancel running streams when switching article or mode
    LaunchedEffect(activeEntryId, mode) {
        summaryJob?.cancel()
        translateJob?.cancel()
    }

    // Register volume-key scrolling callback while ArticleScreen is active
    DisposableEffect(Unit) {
        onRegisterVolumeScroll { down ->
            webViewRef.value?.evaluateJavascript(
                "window.__scrollByViewport && window.__scrollByViewport(${if (down) "true" else "false"});",
                null,
            )
        }
        onDispose {
            onRegisterVolumeScroll(null)
            summaryJob?.cancel()
            translateJob?.cancel()
        }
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
                mode = resolveInitialArticleMode(
                    entry = d,
                    feedFetchFulltext = feedFetchFulltext(d.feedId),
                    savedMode = store.getEntryViewMode(d.id),
                    feedDefaultMode = store.getFeedViewMode(d.feedId),
                )
                if (!d.read) {
                    store.setEntryState(d.id, read = true)
                }
            }
            .onFailure { err ->
                loadingEntry = false
                loadError = err.message ?: "加载文章失败"
            }
    }

    // Hydrate AI cache for current article + mode, honoring lazy rule auto-triggers
    LaunchedEffect(detail?.id, mode) {
        val d = detail ?: return@LaunchedEffect
        if (mode == 2) return@LaunchedEffect
        store.getEntryAiCache(d.id, sourceMode)
            .onSuccess { cache ->
                val sum = cache.summary
                if (sum != null && sum.markdown.isNotBlank()) {
                    summaryText = sum.markdown
                    summaryModel = sum.model
                    summaryCached = true
                } else if (!d.skipAi && d.autoSummary && !summaryLoading) {
                    startSummary(force = false)
                }
                val tr = cache.translation
                if (tr != null && tr.blocks.isNotEmpty()) {
                    translatedTitle = tr.title
                    translatedBlocks.clear()
                    translatedBlocks.putAll(tr.blocks)
                }
            }
    }

    // Auto-translate once blocks are ready if rule requested it
    LaunchedEffect(translatableBlocks.size, detail?.id, mode) {
        val d = detail ?: return@LaunchedEffect
        if (mode == 2 || autoTrTriggered || translatableBlocks.isEmpty()) return@LaunchedEffect
        if (!d.skipAi && d.autoTranslate && translatedBlocks.isEmpty() && !translating) {
            autoTrTriggered = true
            startTranslate(AiTranslateMode.BILINGUAL, force = false)
        }
    }

    val bgInt = if (isDark) AndroidColor.BLACK else AndroidColor.WHITE
    val statusBarTopDp = with(density) { WindowInsets.statusBars.getTop(density).toDp().value }
    val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
    var measuredTopBarDp by remember { mutableFloatStateOf(0f) }
    val topContentInsetDp = ((if (measuredTopBarDp > 0f) measuredTopBarDp else statusBarTopDp + 60f) + 14f)
        .roundToInt()
        .coerceAtLeast(88)
    val bottomContentInsetDp = (navBarBottomDp + 96f).roundToInt().coerceAtLeast(96)
    val styleUpdateJs = remember(isDark, state.prefs.fontSizeSp, state.prefs.lineHeight, topContentInsetDp, bottomContentInsetDp) {
        ArticleHtmlBuilder.buildStyleUpdateJs(
            isDark = isDark,
            fontSizeSp = state.prefs.fontSizeSp,
            lineHeight = state.prefs.lineHeight,
            topInsetDp = topContentInsetDp,
            bottomInsetDp = bottomContentInsetDp,
        )
    }
    val latestStyleJs = rememberUpdatedState(styleUpdateJs)
    val onImageClickState = rememberUpdatedState<(String, Int) -> Unit> { urlsJson, idx ->
        val list = runCatching {
            Json.decodeFromString<List<String>>(urlsJson)
        }.getOrDefault(emptyList()).filter { it.isNotBlank() }
        if (list.isNotEmpty()) {
            lightbox = LightboxState(urls = list, index = idx.coerceIn(0, list.lastIndex))
        }
    }
    val onImageFallbackState = rememberUpdatedState<(String) -> Unit> { host ->
        store.reportImgHost(host)
    }
    val onScrollState = rememberUpdatedState<(Float, Boolean, Boolean) -> Unit> { _, _, bottom ->
        if (!loadingEntry && !extracting) {
            atBottom = bottom
        }
    }
    val onNativeScrollState = rememberUpdatedState<(Int, Int) -> Unit> { scrollY, oldScrollY ->
        if (loadingEntry || extracting) return@rememberUpdatedState
        val dyPx = scrollY - oldScrollY
        if (dyPx == 0) return@rememberUpdatedState
        val yDp = scrollY / density.density
        val dyDp = dyPx / density.density
        if (yDp < 28f) {
            hideChrome = false
            scrollAccumDyDp = 0f
            return@rememberUpdatedState
        }
        if ((dyDp > 0f && scrollAccumDyDp < 0f) || (dyDp < 0f && scrollAccumDyDp > 0f)) {
            scrollAccumDyDp = 0f
        }
        scrollAccumDyDp += dyDp
        if (scrollAccumDyDp >= 16f) {
            hideChrome = true
            scrollAccumDyDp = 0f
        } else if (scrollAccumDyDp <= -20f) {
            hideChrome = false
            scrollAccumDyDp = 0f
        }
    }
    val onBlocksReadyState = rememberUpdatedState<(String) -> Unit> { blocksJson ->
        val blocks = runCatching {
            jsonCodec.decodeFromString<List<TranslatableBlockDto>>(blocksJson)
        }.getOrDefault(emptyList())
        translatableBlocks = blocks
        if (translateMode != AiTranslateMode.ORIGINAL && translatedBlocks.isNotEmpty()) {
            pushTranslationToWebView(translateMode)
        }
    }
    val onHorizontalSwipeState = rememberUpdatedState<(Int) -> Unit> { direction ->
        if (!state.prefs.swipeArticleNav) return@rememberUpdatedState
        if (direction < 0) {
            val target = prevId
            if (target != null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                hideChrome = false
                scrollAccumDyDp = 0f
                atBottom = false
                activeEntryId = target
            } else {
                toast.show("已是第一篇")
            }
        } else {
            val target = nextId
            if (target != null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                hideChrome = false
                scrollAccumDyDp = 0f
                atBottom = false
                activeEntryId = target
            } else {
                toast.show("已是最后一篇")
            }
        }
    }

    val onPullOpenHapticState = rememberUpdatedState<() -> Unit> {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    val onPullOpenOriginalState = rememberUpdatedState<() -> Unit> {
        detail?.url?.takeIf { it.isNotBlank() }?.let { openWithBrowser(it, true) }
    }
    val onRetryExtractState = rememberUpdatedState<() -> Unit> {
        val d = detail ?: return@rememberUpdatedState
        if (extracting) return@rememberUpdatedState
        extracting = true
        scope.launch {
            store.extractEntry(d.id)
                .onSuccess { res ->
                    if (res.status == "ok") {
                        lastLoadedKey = ""
                        mode = 1
                        store.setEntryViewMode(d.id, 1)
                        if (rememberFeedDefault) {
                            store.setFeedViewMode(d.feedId, 1)
                        }
                        toast.show("已更新全文")
                    } else {
                        toast.show("抽取失败", subtitle = res.error)
                    }
                }
                .onFailure { toast.show("抽取失败", subtitle = it.message) }
            extracting = false
        }
    }

    val bridge: RssWebBridge = remember {
        RssWebBridge(
            onImageClickCb = { urlsJson, idx -> onImageClickState.value(urlsJson, idx) },
            onImageFallbackCb = { host -> onImageFallbackState.value(host) },
            onScrollCb = { progress, hidden, bottom -> onScrollState.value(progress, hidden, bottom) },
            onBlocksReadyCb = { blocksJson -> onBlocksReadyState.value(blocksJson) },
            onHorizontalSwipeCb = { direction -> onHorizontalSwipeState.value(direction) },
            onPullOpenHapticCb = { onPullOpenHapticState.value() },
            onPullOpenOriginalCb = { onPullOpenOriginalState.value() },
            onRetryExtractCb = { onRetryExtractState.value() },
        )
    }

    val currentModeRef = remember { mutableIntStateOf(mode) }
    currentModeRef.intValue = mode

    LaunchedEffect(detail?.id, detail?.extractedHtml, mode, state.config.normalizedBase, webViewRef.value) {
        val d = detail ?: return@LaunchedEffect
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (mode == 1 && d.extractedHtml.isNullOrBlank() && !extracting) {
            extracting = true
            store.extractEntry(d.id)
                .onSuccess { res ->
                    if (res.status != "ok" || res.extractedHtml.isNullOrBlank()) {
                        toast.show("正文抽取失败", subtitle = res.error ?: "可尝试切换「原页」")
                        mode = 0
                        store.setEntryViewMode(d.id, 0)
                    }
                }
                .onFailure { err ->
                    toast.show("正文抽取失败", subtitle = err.message)
                    mode = 0
                    store.setEntryViewMode(d.id, 0)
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
        hideChrome = false
        scrollAccumDyDp = 0f
        atBottom = false
        wv.scrollTo(0, 0)

        if (mode == 2) {
            if (d.url.isNotBlank()) {
                wv.loadUrl(d.url)
            } else {
                toast.show("该文章缺少原文链接")
                mode = 0
            }
        } else {
            val htmlBody = if (mode == 1) d.extractedHtml.orEmpty() else d.feedHtml
            val doc = withContext(Dispatchers.Default) {
                ArticleHtmlBuilder.buildDocument(
                    entry = d,
                    bodyHtml = htmlBody,
                    serverBase = state.config.normalizedBase,
                    isDark = isDark,
                    fontSizeSp = state.prefs.fontSizeSp,
                    lineHeight = state.prefs.lineHeight,
                    topInsetDp = topContentInsetDp,
                    bottomInsetDp = bottomContentInsetDp,
                )
            }
            wv.loadDataWithBaseURL(
                d.url.ifBlank { state.config.normalizedBase.ifBlank { "https://localhost/" } },
                doc,
                "text/html",
                "UTF-8",
                null,
            )
        }
    }

    LaunchedEffect(styleUpdateJs, isDark, mode) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        wv.setBackgroundColor(bgInt)
        if (mode != 2) {
            wv.evaluateJavascript(styleUpdateJs, null)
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
    val isRead = detail?.read ?: state.entries.firstOrNull { it.id == activeEntryId }?.read ?: true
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
                    setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                        onNativeScrollState.value(scrollY, oldScrollY)
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            customVideoView?.let { customVideoCallback?.onCustomViewHidden() }
                            customVideoView = view
                            customVideoCallback = callback
                        }

                        override fun onHideCustomView() {
                            customVideoCallback?.onCustomViewHidden()
                            customVideoCallback = null
                            customVideoView = null
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (currentModeRef.intValue != 2) {
                                view?.evaluateJavascript(latestStyleJs.value, null)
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
                            if (currentModeRef.intValue == 2) {
                                return !isHttp
                            }
                            if (isHttp) {
                                latestOpenExternal(target)
                            }
                            return true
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

        // Minimal auto-hiding top bar (Back + •••)
        AnimatedVisibility(
            visible = !hideChrome,
            enter = slideInVertically(animationSpec = tween(160)) { -it } + fadeIn(animationSpec = tween(140)),
            exit = slideOutVertically(animationSpec = tween(160)) { -it } + fadeOut(animationSpec = tween(140)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .statusBarsPadding()
                    .onSizeChanged { size ->
                        if (size.height > 0) {
                            measuredTopBarDp = with(density) { size.height.toDp().value }
                        }
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MochiBackButton(history = backTitle)

                    MochiBarIconButton(
                        onClick = {
                            if (summaryLoading) summaryExpanded = true
                            readerHubSheet.show()
                        },
                        modifier = Modifier.semantics { contentDescription = "文章菜单" },
                    ) {
                        MochiLucideIcon(
                            name = "ellipsis",
                            size = 19.dp,
                            tint = if (summaryLoading || translating) purple else cs.onSurface,
                        )
                    }
                }
            }
        }

        // Bottom prev/next pills shown only when scrolled to the end of the article
        AnimatedVisibility(
            visible = mode != 2 && atBottom && (prevId != null || nextId != null),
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
                    MochiCompactSurface(
                        shape = MochiCapsule,
                        color = if (isDark) Color(0xCC1C1C1E) else Color(0xE6FFFFFF),
                        contentColor = cs.onSurface,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                        onClick = {
                            hideChrome = false
                            scrollAccumDyDp = 0f
                            atBottom = false
                            activeEntryId = prevId
                        },
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MochiLucideIcon("chevron-left", size = 16.dp)
                            Text("上一篇", style = MochiTheme.textStyles.footnote)
                        }
                    }
                }
                if (nextId != null) {
                    MochiCompactSurface(
                        shape = MochiCapsule,
                        color = if (isDark) Color(0xCC1C1C1E) else Color(0xE6FFFFFF),
                        contentColor = cs.onSurface,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                        onClick = {
                            hideChrome = false
                            scrollAccumDyDp = 0f
                            atBottom = false
                            activeEntryId = nextId
                        },
                    ) {
                        Row(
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

    // Compact V4 3-row Bento tile sheet (no tabs, no typography settings, no duplicate browser/extract rows)
    val sheetFeedName = detail?.let {
        RssFormatters.displayFeedName(it.feedTitle, it.feedSiteUrl)
    }.orEmpty()

    MochiSheet(state = readerHubSheet) {
        MochiSheetHeader(
            title = sheetFeedName.ifBlank { "文章" },
            actions = {
                MochiBarIconButton(
                    onClick = { readerHubSheet.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 20.dp),
            ) {
                // Row 1: 4 x (1x1) high-frequency action tiles
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReaderQuickActionTile(
                        iconName = "star",
                        label = if (isStarred) "已星标" else "星标",
                        active = isStarred,
                        activeTint = amber,
                        onClick = {
                            scope.launch {
                                store.setEntryState(activeEntryId, starred = !isStarred)
                                    .onSuccess {
                                        toast.show(if (!isStarred) "已加入星标" else "已取消星标")
                                    }
                                    .onFailure { toast.show("操作失败", subtitle = it.message) }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    ReaderQuickActionTile(
                        iconName = "check-check",
                        label = if (isRead) "标未读" else "标已读",
                        active = !isRead,
                        activeTint = orange,
                        onClick = {
                            scope.launch {
                                val nextRead = !isRead
                                store.setEntryState(activeEntryId, read = nextRead)
                                    .onSuccess {
                                        toast.show(if (nextRead) "已标为已读" else "已标为未读")
                                    }
                                    .onFailure { toast.show("操作失败", subtitle = it.message) }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    ReaderQuickActionTile(
                        iconName = "share-2",
                        fallbackIconName = "newspaper",
                        label = "分享",
                        active = false,
                        activeTint = cs.onSurface,
                        onClick = {
                            readerHubSheet.hide()
                            val d = detail ?: return@ReaderQuickActionTile
                            val url = d.url
                            if (url.isNotBlank()) {
                                try {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, d.title)
                                        putExtra(Intent.EXTRA_TEXT, url)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(shareIntent, "分享文章").apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                } catch (_: ActivityNotFoundException) {
                                    clipboardHelper.copy("rss_url", url)
                                    toast.show("未能打开分享面板，已复制链接")
                                }
                            } else {
                                toast.show("该文章缺少原文链接")
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    ReaderQuickActionTile(
                        iconName = "link",
                        fallbackIconName = "copy",
                        label = "复制链接",
                        active = false,
                        activeTint = cs.onSurface,
                        onClick = {
                            readerHubSheet.hide()
                            val url = detail?.url.orEmpty()
                            if (url.isNotBlank()) {
                                clipboardHelper.copy("rss_url", url)
                                toast.show("已复制原文链接")
                            } else {
                                toast.show("该文章缺少原文链接")
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                // Row 2: Symmetric twin 3-option mode tiles (阅读模式 & 双语阅读)
                val trActive = mode != 2 && (translating || translateMode != AiTranslateMode.ORIGINAL)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Left tile: 阅读模式
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(MochiRoundedRectangle(14.dp))
                            .background(cs.surface)
                            .padding(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    SafeLucideIcon("file-text", "newspaper", size = 14.dp, tint = orange)
                                    Text(
                                        text = "阅读模式",
                                        style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                MochiCompactSurface(
                                    shape = MochiCapsule,
                                    color = if (rememberFeedDefault) softTint(green) else softNeutralTint(),
                                    contentColor = if (rememberFeedDefault) green else cs.onSurfaceVariant,
                                    onClick = {
                                        val next = !rememberFeedDefault
                                        rememberFeedDefault = next
                                        detail?.let { d ->
                                            store.setFeedViewMode(d.feedId, if (next) mode else null)
                                        }
                                        toast.show(
                                            if (next) "已设为该订阅源默认视图" else "已取消该订阅源默认视图",
                                        )
                                    },
                                    modifier = Modifier
                                        .size(26.dp)
                                        .semantics { contentDescription = "记住此订阅源默认视图" },
                                ) {
                                    SafeLucideIcon(
                                        iconName = "pin",
                                        fallbackIconName = "bookmark",
                                        size = 13.dp,
                                        tint = if (rememberFeedDefault) green else cs.onSurfaceVariant,
                                    )
                                }
                            }

                            MochiSegmentedControl(
                                selectedIndex = mode,
                                onSelect = { idx ->
                                    val origUrl = detail?.url.orEmpty()
                                    if (idx == 2 && state.prefs.originalPageInCustomTabs && origUrl.isNotBlank()) {
                                        readerHubSheet.hide()
                                        openWithBrowser(origUrl, true)
                                    } else {
                                        mode = idx
                                        store.setEntryViewMode(activeEntryId, idx)
                                        if (rememberFeedDefault) {
                                            detail?.let { store.setFeedViewMode(it.feedId, idx) }
                                        }
                                    }
                                },
                                items = persistentListOf("Feed", "全文", "原页"),
                                behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    // Right tile: 双语阅读
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(MochiRoundedRectangle(14.dp))
                            .background(if (trActive) softTint(blue) else cs.surface)
                            .padding(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    MochiLucideIcon(
                                        name = "layers",
                                        size = 14.dp,
                                        tint = if (mode == 2) cs.onSurfaceVariant else if (trActive) blue else cs.onSurface,
                                    )
                                    Text(
                                        text = "双语阅读",
                                        style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (mode == 2) cs.onSurfaceVariant else if (trActive) blue else cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (translating) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        MochiActivityIndicator(size = 13.dp, color = blue)
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softNeutralTint(),
                                            contentColor = cs.error,
                                            onClick = {
                                                translateJob?.cancel()
                                                translateJob = null
                                                translating = false
                                            },
                                            modifier = Modifier
                                                .size(24.dp)
                                                .semantics { contentDescription = "停止翻译" },
                                        ) {
                                            MochiLucideIcon("x", size = 12.dp, tint = cs.error)
                                        }
                                    }
                                } else if (mode != 2 && translatedBlocks.isNotEmpty()) {
                                    MochiCompactSurface(
                                        shape = MochiCapsule,
                                        color = softNeutralTint(),
                                        contentColor = if (trActive) blue else cs.onSurfaceVariant,
                                        onClick = {
                                            startTranslate(
                                                if (translateMode == AiTranslateMode.ORIGINAL) AiTranslateMode.BILINGUAL else translateMode,
                                                force = true,
                                            )
                                        },
                                        modifier = Modifier
                                            .size(24.dp)
                                            .semantics { contentDescription = "重新翻译全文" },
                                    ) {
                                        SafeLucideIcon(
                                            iconName = "refresh-cw",
                                            fallbackIconName = "layers",
                                            size = 12.dp,
                                            tint = if (trActive) blue else cs.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            if (mode == 2) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(30.dp)
                                        .clip(MochiRoundedRectangle(8.dp))
                                        .background(softNeutralTint()),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "原页暂不支持",
                                        style = MochiTheme.textStyles.footnote,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            } else {
                                MochiSegmentedControl(
                                    selectedIndex = AiTranslateMode.entries.indexOf(translateMode),
                                    onSelect = { idx ->
                                        val target = AiTranslateMode.entries.getOrElse(idx) { AiTranslateMode.ORIGINAL }
                                        if (target == AiTranslateMode.ORIGINAL) {
                                            translateMode = AiTranslateMode.ORIGINAL
                                            pushTranslationToWebView(AiTranslateMode.ORIGINAL)
                                        } else {
                                            startTranslate(target, force = false)
                                        }
                                    },
                                    items = AiTranslateMode.entries.map { it.label }.toImmutableList(),
                                    behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            if (translating) {
                                Text(
                                    text = "正在翻译 $translateDone/$translateTotal",
                                    style = MochiTheme.textStyles.footnote,
                                    color = blue,
                                    maxLines = 1,
                                )
                            } else if (!translateError.isNullOrBlank()) {
                                Text(
                                    text = translateError.orEmpty(),
                                    style = MochiTheme.textStyles.footnote,
                                    color = cs.error,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Row 3: Full-width expandable AI Summary tile
                val summaryHighlighted = mode != 2 && !summaryExpanded && (summaryText.isNotBlank() || summaryLoading)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MochiRoundedRectangle(14.dp))
                        .background(if (summaryHighlighted) softTint(purple) else cs.surface)
                        .padding(12.dp),
                ) {
                    if (mode == 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                MochiLucideIcon("sparkles", size = 15.dp, tint = purple)
                                Text(
                                    text = "原页模式暂不支持 AI 总结",
                                    style = MochiTheme.textStyles.footnote,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            MochiCompactSurface(
                                shape = MochiCapsule,
                                color = softTint(blue),
                                contentColor = blue,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = {
                                    mode = 1
                                    store.setEntryViewMode(activeEntryId, 1)
                                    if (rememberFeedDefault) {
                                        detail?.let { store.setFeedViewMode(it.feedId, 1) }
                                    }
                                },
                            ) {
                                Text(
                                    text = "切回全文",
                                    style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                    color = blue,
                                )
                            }
                        }
                    } else if (!summaryExpanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                MochiLucideIcon("sparkles", size = 16.dp, tint = purple)
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = "AI 总结",
                                        style = MochiTheme.textStyles.body.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (summaryHighlighted) purple else cs.onSurface,
                                    )
                                    Text(
                                        text = when {
                                            summaryLoading -> "流式生成中…"
                                            summaryText.isNotBlank() -> "已生成，点击展开"
                                            else -> "生成结构化中文要点"
                                        },
                                        style = MochiTheme.textStyles.footnote,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            MochiCompactSurface(
                                shape = MochiCapsule,
                                color = softTint(purple),
                                contentColor = purple,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = {
                                    summaryExpanded = true
                                    if (summaryText.isBlank() && !summaryLoading) {
                                        startSummary(force = false)
                                    }
                                },
                            ) {
                                Text(
                                    text = if (summaryText.isNotBlank() || summaryLoading) "展开" else "生成总结",
                                    style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                    color = purple,
                                )
                            }
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    MochiLucideIcon("sparkles", size = 15.dp, tint = purple)
                                    Text(
                                        text = "AI 总结",
                                        style = MochiTheme.textStyles.body.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface,
                                    )
                                    if (summaryLoading) {
                                        MochiActivityIndicator(size = 14.dp, color = purple)
                                    } else if (summaryModel.isNotBlank()) {
                                        MochiPill(text = summaryModel, tint = purple, maxWidth = 130.dp)
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (summaryLoading) {
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softNeutralTint(),
                                            contentColor = cs.error,
                                            onClick = {
                                                summaryJob?.cancel()
                                                summaryJob = null
                                                summaryLoading = false
                                            },
                                            modifier = Modifier
                                                .size(28.dp)
                                                .semantics { contentDescription = "停止生成" },
                                        ) {
                                            MochiLucideIcon("x", size = 14.dp, tint = cs.error)
                                        }
                                    } else if (summaryText.isNotBlank()) {
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softNeutralTint(),
                                            contentColor = cs.onSurface,
                                            onClick = {
                                                clipboardHelper.copy("rss_summary", summaryText)
                                                toast.show("已复制总结")
                                            },
                                            modifier = Modifier
                                                .size(28.dp)
                                                .semantics { contentDescription = "复制总结" },
                                        ) {
                                            SafeLucideIcon("copy", "layers", size = 14.dp, tint = cs.onSurface)
                                        }
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softNeutralTint(),
                                            contentColor = cs.onSurface,
                                            onClick = { startSummary(force = true) },
                                            modifier = Modifier
                                                .size(28.dp)
                                                .semantics { contentDescription = "重新生成总结" },
                                        ) {
                                            SafeLucideIcon("refresh-cw", "sparkles", size = 14.dp, tint = cs.onSurface)
                                        }
                                    }
                                    MochiCompactSurface(
                                        shape = MochiCapsule,
                                        color = softNeutralTint(),
                                        contentColor = cs.onSurfaceVariant,
                                        onClick = { summaryExpanded = false },
                                        modifier = Modifier
                                            .size(28.dp)
                                            .semantics { contentDescription = "收起总结" },
                                    ) {
                                        SafeLucideIcon("chevron-up", "chevron-down", size = 14.dp, tint = cs.onSurfaceVariant)
                                    }
                                }
                            }

                            if (!summaryError.isNullOrBlank()) {
                                Text(
                                    text = summaryError.orEmpty(),
                                    style = MochiTheme.textStyles.footnote,
                                    color = cs.error,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (!summaryLoading && summaryError!!.contains("尚未配置")) {
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softTint(purple),
                                            contentColor = purple,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            onClick = {
                                                readerHubSheet.hide()
                                                onOpenAiSettings()
                                            },
                                        ) {
                                            Text(
                                                text = "前往配置 AI",
                                                style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                                color = purple,
                                            )
                                        }
                                    }
                                    if (!summaryLoading) {
                                        MochiCompactSurface(
                                            shape = MochiCapsule,
                                            color = softNeutralTint(),
                                            contentColor = cs.onSurface,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            onClick = { startSummary(force = true) },
                                        ) {
                                            Text(
                                                text = "重试",
                                                style = MochiTheme.textStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                                                color = cs.onSurface,
                                            )
                                        }
                                    }
                                }
                            }

                            if (summaryText.isNotBlank()) {
                                SelectionContainer {
                                    SummaryMarkdownText(markdown = summaryText)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    lightbox?.let { lb ->
        BackHandler { lightbox = null }
        ImageLightboxOverlay(
            urls = lb.urls,
            initialIndex = lb.index,
            imageLoader = imageLoader,
            onDismiss = { lightbox = null },
        )
    }

    customVideoView?.let { fsView ->
        BackHandler {
            customVideoCallback?.onCustomViewHidden()
            customVideoCallback = null
            customVideoView = null
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            AndroidView(
                factory = {
                    (fsView.parent as? ViewGroup)?.removeView(fsView)
                    fsView
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun SafeLucideIcon(
    iconName: String,
    fallbackIconName: String,
    size: androidx.compose.ui.unit.Dp,
    tint: Color,
) {
    val resolvedVector = rememberMochiLucideIcon(iconName)
    MochiLucideIcon(
        name = if (resolvedVector != null) iconName else fallbackIconName,
        size = size,
        tint = tint,
    )
}

@Composable
private fun ReaderQuickActionTile(
    iconName: String,
    label: String,
    active: Boolean,
    activeTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fallbackIconName: String = "star",
) {
    val cs = MochiTheme.colorScheme
    val fg = if (active) activeTint else cs.onSurface
    val bg = if (active) softTint(activeTint) else cs.surface
    MochiCompactSurface(
        shape = MochiRoundedRectangle(14.dp),
        color = bg,
        contentColor = fg,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 12.dp),
        onClick = onClick,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SafeLucideIcon(
                iconName = iconName,
                fallbackIconName = fallbackIconName,
                size = 18.dp,
                tint = fg,
            )
            Text(
                text = label,
                style = MochiTheme.textStyles.footnote,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SummaryMarkdownText(markdown: String) {
    val cs = MochiTheme.colorScheme
    val bodyStyle = MochiTheme.textStyles.body.copy(fontWeight = FontWeight.Normal)
    val headingStyle = MochiTheme.textStyles.body.copy(fontWeight = FontWeight.SemiBold)
    val lines = remember(markdown) { markdown.lines() }
    val headingRegex = remember { Regex("^#{1,6}\\s+") }
    val bulletRegex = remember { Regex("^[-*•]\\s+") }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            when {
                headingRegex.containsMatchIn(line) -> {
                    BasicText(
                        text = buildBoldAnnotated(line.replaceFirst(headingRegex, "")),
                        style = headingStyle.copy(color = cs.onSurface),
                    )
                }
                bulletRegex.containsMatchIn(line) -> {
                    BasicText(
                        text = buildBoldAnnotated("• ${line.replaceFirst(bulletRegex, "")}"),
                        style = bodyStyle.copy(color = cs.onSurface),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                else -> {
                    BasicText(
                        text = buildBoldAnnotated(line),
                        style = bodyStyle.copy(color = cs.onSurface),
                    )
                }
            }
        }
    }
}

private fun buildBoldAnnotated(text: String) = buildAnnotatedString {
    var idx = 0
    while (idx < text.length) {
        val start = text.indexOf("**", idx)
        if (start == -1) {
            append(text.substring(idx))
            break
        }
        val end = text.indexOf("**", start + 2)
        if (end == -1) {
            append(text.substring(idx))
            break
        }
        if (start > idx) {
            append(text.substring(idx, start))
        }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(text.substring(start + 2, end))
        }
        idx = end + 2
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
                MochiCompactSurface(
                    shape = MochiCapsule,
                    color = Color(0x991C1C1E),
                    contentColor = Color.White,
                    onClick = { if (currentIdx > 0) currentIdx -= 1 },
                    modifier = Modifier.size(40.dp),
                ) {
                    MochiLucideIcon("chevron-left", size = 18.dp, tint = Color.White)
                }
                Text(
                    text = "${currentIdx + 1} / ${urls.size}",
                    style = MochiTheme.textStyles.footnote,
                    color = Color.White,
                )
                MochiCompactSurface(
                    shape = MochiCapsule,
                    color = Color(0x991C1C1E),
                    contentColor = Color.White,
                    onClick = { if (currentIdx < urls.lastIndex) currentIdx += 1 },
                    modifier = Modifier.size(40.dp),
                ) {
                    MochiLucideIcon("chevron-right", size = 18.dp, tint = Color.White)
                }
            }
        }
    }
}
