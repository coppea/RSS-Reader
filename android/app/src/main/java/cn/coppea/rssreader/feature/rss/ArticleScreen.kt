package cn.coppea.rssreader.feature.rss

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appIsDark
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.AppEmptyState
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppImageLightbox
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.core.ui.CustomTabsHelper
import cn.coppea.rssreader.core.ui.MiuixButton
import cn.coppea.rssreader.core.ui.rememberAppLightboxState
import cn.coppea.rssreader.core.ui.rememberAppSheetState
import coil.ImageLoader
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val LIGHTBOX_KEY = "article-image"

private class ScrollAccumulator {
    var dyDp: Float = 0f
}

private data class ArticleScreenSlice(
    val cachedDetail: EntryDetailDto? = null,
    val summaryFallback: EntrySummaryDto? = null,
    val feed: FeedDto? = null,
    val adjacentNav: ArticleAdjacentNav = ArticleAdjacentNav(),
    val serverBase: String = "",
    val fontSizeSp: Int = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
    val lineHeight: Float = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
) {
    val prevId: Long? get() = adjacentNav.prev?.id
    val nextId: Long? get() = adjacentNav.next?.id
}

private fun resolveNavTitle(st: RssUiState, id: Long): String {
    val fromCache = st.entryCache[id]?.title?.trim().orEmpty()
    if (fromCache.isNotEmpty()) return fromCache
    val fromNavMap = st.articleNavTitles[id]?.trim().orEmpty()
    if (fromNavMap.isNotEmpty()) return fromNavMap
    val fromEntries = st.entries.firstOrNull { it.id == id }?.title?.trim().orEmpty()
    if (fromEntries.isNotEmpty()) return fromEntries
    return "无标题"
}

private fun buildArticleScreenSlice(st: RssUiState, activeEntryId: Long): ArticleScreenSlice {
    val cached = st.entryCache[activeEntryId]
    val summary = st.entries.firstOrNull { it.id == activeEntryId }
    val feedId = cached?.feedId ?: summary?.feedId
    val feed = feedId?.let { id -> st.feeds.firstOrNull { it.id == id } }
    val navIds = st.articleNavIds.ifEmpty { st.navigableIds }
    val idx = navIds.indexOf(activeEntryId)
    val prevItem = if (idx > 0) {
        val id = navIds[idx - 1]
        ArticleAdjacentItem(id = id, title = resolveNavTitle(st, id))
    } else {
        null
    }
    val nextItem = if (idx >= 0 && idx < navIds.lastIndex) {
        val id = navIds[idx + 1]
        ArticleAdjacentItem(id = id, title = resolveNavTitle(st, id))
    } else {
        null
    }
    return ArticleScreenSlice(
        cachedDetail = cached,
        summaryFallback = summary,
        feed = feed,
        adjacentNav = ArticleAdjacentNav(prev = prevItem, next = nextItem),
        serverBase = st.config.normalizedBase,
        fontSizeSp = st.prefs.articleFontSizeSp,
        lineHeight = st.prefs.articleLineHeight,
    )
}

@Composable
fun ArticleScreen(
    initialEntryId: Long,
    store: RssStore,
    imageLoader: ImageLoader,
    clipboardHelper: ClipboardHelper,
    webViewPool: ArticleWebViewPool,
    toast: AppToastState,
    onOpenAiSettings: () -> Unit = {},
    onOpenFeed: (AppRoute.ScopedTimeline) -> Unit = {},
    onCreateRuleForFeed: (Long) -> Unit = {},
    onFeedDeleted: () -> Unit = {},
    onRegisterVolumeNav: (((Boolean, Boolean) -> Boolean)?) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val cs = MiuixTheme.colorScheme
    val isDark = appIsDark()
    val amber = appTone(AppTone.Amber)
    val jsonCodec = remember { Json { ignoreUnknownKeys = true } }

    var activeEntryId by remember(initialEntryId) { mutableStateOf(initialEntryId) }

    val initialSlice = remember(store, activeEntryId) {
        buildArticleScreenSlice(store.state.value, activeEntryId)
    }
    val sliceFlow = remember(store, activeEntryId) {
        store.state
            .map { buildArticleScreenSlice(it, activeEntryId) }
            .distinctUntilChanged()
    }
    val slice by sliceFlow.collectAsState(initial = initialSlice)

    var detail by remember(activeEntryId) { mutableStateOf(initialSlice.cachedDetail) }
    var loadingEntry by remember(activeEntryId) { mutableStateOf(initialSlice.cachedDetail == null) }
    var extracting by remember(activeEntryId) { mutableStateOf(false) }
    var loadError by remember(activeEntryId) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(activeEntryId) { mutableIntStateOf(0) }

    val sourceMode = resolveArticleBodySource(detail)
    var hideChrome by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var showTopBarTitle by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var readProgress by remember(activeEntryId, sourceMode) { mutableFloatStateOf(0f) }
    val scrollAccumulator = remember(activeEntryId, sourceMode) { ScrollAccumulator() }

    // Hybrid engine: parse simple text+image posts for <16ms native Compose rendering;
    // complex HTML (tables, videos, iframes, SVGs, #anchors, >120KB) falls back lazily to WebView.
    val nativeDoc = remember(detail?.id, detail?.extractedHtml, detail?.feedHtml, slice.serverBase) {
        val d = detail ?: return@remember null
        ArticleNativeParser.parse(resolveArticleBody(d), slice.serverBase)
    }
    val useNativeReader = detail != null && nativeDoc != null

    // Lazy dual-slot pooled WebView (acquired only when current article needs WebView fallback)
    var pooled by remember {
        val initialDetail = initialSlice.cachedDetail
        val initialNeedsWebView = initialDetail != null &&
            ArticleNativeParser.parse(resolveArticleBody(initialDetail), initialSlice.serverBase) == null
        mutableStateOf(
            if (initialNeedsWebView) {
                webViewPool.acquire(context, isDark, preferredEntryId = initialEntryId)
            } else {
                null
            },
        )
    }
    val latestPooled by rememberUpdatedState(pooled)
    var shellReady by remember(pooled) { mutableStateOf(pooled?.shellReady ?: false) }
    val webView = pooled?.webView

    val initialPrerenderMatched = remember {
        val p = pooled
        p != null && p.prerenderedEntryId == initialEntryId && p.prerenderedKey.isNotEmpty()
    }
    var lastLoadedKey by remember {
        mutableStateOf(if (initialPrerenderMatched) pooled?.prerenderedKey.orEmpty() else "")
    }
    var lastAppliedStyleVarsJson by remember {
        mutableStateOf(if (initialPrerenderMatched) pooled?.prerenderedStyleVarsJson.orEmpty() else "")
    }
    var lastAppliedNavJs by remember {
        mutableStateOf(if (initialPrerenderMatched) pooled?.prerenderedNavJs.orEmpty() else "")
    }
    var lastAppliedSummaryPayloadJson by remember {
        mutableStateOf(if (initialPrerenderMatched) pooled?.prerenderedSummaryPayloadJson.orEmpty() else "")
    }

    // Lazily acquire a pooled WebView if we land on a complex article
    LaunchedEffect(detail?.id, nativeDoc == null) {
        if (detail != null && nativeDoc == null && pooled == null) {
            val acquired = webViewPool.acquire(context, isDark, preferredEntryId = detail?.id)
            if (acquired.prerenderedEntryId == detail?.id && acquired.prerenderedKey.isNotEmpty()) {
                lastLoadedKey = acquired.prerenderedKey
                lastAppliedStyleVarsJson = acquired.prerenderedStyleVarsJson
                lastAppliedNavJs = acquired.prerenderedNavJs
                lastAppliedSummaryPayloadJson = acquired.prerenderedSummaryPayloadJson
            }
            pooled = acquired
            shellReady = acquired.shellReady
        }
    }

    // 1B Inline AI summary state
    var summaryText by remember(activeEntryId, sourceMode) { mutableStateOf("") }
    var summaryModel by remember(activeEntryId, sourceMode) { mutableStateOf("") }
    var summaryLoading by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var summaryError by remember(activeEntryId, sourceMode) { mutableStateOf<String?>(null) }
    var summaryExpanded by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var displaySummaryText by remember(activeEntryId, sourceMode) { mutableStateOf("") }
    var summaryJob by remember { mutableStateOf<Job?>(null) }
    var summaryRunToken by remember { mutableIntStateOf(0) }

    val latestSummaryText by rememberUpdatedState(summaryText)
    LaunchedEffect(summaryText, summaryLoading) {
        if (!summaryLoading) displaySummaryText = summaryText
    }
    LaunchedEffect(summaryLoading) {
        if (summaryLoading) {
            while (isActive) {
                displaySummaryText = latestSummaryText
                delay(120L)
            }
        }
    }

    // Bilingual translation state
    var translateMode by remember(activeEntryId, sourceMode) { mutableStateOf(AiTranslateMode.ORIGINAL) }
    var translatedTitle by remember(activeEntryId, sourceMode) { mutableStateOf<String?>(null) }
    val translatedBlocks = remember(activeEntryId, sourceMode) { mutableStateMapOf<String, String>() }
    var translatableBlocks by remember(activeEntryId, sourceMode) { mutableStateOf<List<TranslatableBlockDto>>(emptyList()) }
    var translating by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var translateDone by remember(activeEntryId, sourceMode) { mutableIntStateOf(0) }
    var translateTotal by remember(activeEntryId, sourceMode) { mutableIntStateOf(0) }
    var translateError by remember(activeEntryId, sourceMode) { mutableStateOf<String?>(null) }
    var translateJob by remember { mutableStateOf<Job?>(null) }
    var autoTrTriggered by remember(activeEntryId, sourceMode) { mutableStateOf(false) }

    // Sheets, lightbox, fullscreen video
    val lightboxState = rememberAppLightboxState()
    var lightboxUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var lightboxIndex by remember { mutableIntStateOf(0) }
    var customVideoView by remember { mutableStateOf<View?>(null) }
    var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val translateSheet = rememberAppSheetState()
    val appearanceSheet = rememberAppSheetState()
    val feedEditorSheet = rememberAppSheetState()
    var editingFeedTarget by remember { mutableStateOf<FeedDto?>(null) }

    // Find in page
    var findBarOpen by remember(activeEntryId, sourceMode) { mutableStateOf(false) }
    var findQuery by remember(activeEntryId, sourceMode) { mutableStateOf("") }
    var findActiveOrdinal by remember(activeEntryId, sourceMode) { mutableIntStateOf(0) }
    var findTotalMatches by remember(activeEntryId, sourceMode) { mutableIntStateOf(0) }

    fun pushTranslationToWebView(targetMode: AiTranslateMode = translateMode, titleOverride: String? = translatedTitle) {
        val activeView = webView ?: return
        val titleArg = if (titleOverride != null) jsonCodec.encodeToString(titleOverride) else "null"
        val mapJson = jsonCodec.encodeToString<Map<String, String>>(translatedBlocks.toMap())
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        activeView.evaluateJavascript(
            "window.__applyTranslation && window.__applyTranslation($titleArg, $mapJson, $modeArg);",
            null,
        )
    }

    fun pushTranslationTitleToWebView(titleText: String?, targetMode: AiTranslateMode = translateMode) {
        val activeView = webView ?: return
        val titleArg = if (titleText != null) jsonCodec.encodeToString(titleText) else "null"
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        activeView.evaluateJavascript(
            "window.__applyTranslationTitle && window.__applyTranslationTitle($titleArg, $modeArg);",
            null,
        )
    }

    fun pushTranslationBlockToWebView(blockId: String, blockText: String, targetMode: AiTranslateMode = translateMode) {
        val activeView = webView ?: return
        val idArg = jsonCodec.encodeToString(blockId)
        val textArg = jsonCodec.encodeToString(blockText)
        val modeArg = jsonCodec.encodeToString(targetMode.wire)
        activeView.evaluateJavascript(
            "window.__applyTranslationBlock && window.__applyTranslationBlock($idArg, $textArg, $modeArg);",
            null,
        )
    }

    fun startSummary(force: Boolean) {
        val d = detail ?: return
        summaryJob?.cancel()
        val token = ++summaryRunToken
        summaryLoading = true
        summaryError = null
        if (force) summaryText = ""
        val buf = StringBuilder()
        summaryJob = scope.launch {
            try {
                store.streamEntrySummary(
                    entryId = d.id,
                    sourceMode = sourceMode,
                    force = force,
                    onMeta = { meta ->
                        scope.launch {
                            if (summaryRunToken == token) summaryModel = meta.model
                        }
                    },
                    onDelta = { delta ->
                        val nextText = synchronized(buf) {
                            buf.append(delta)
                            buf.toString()
                        }
                        scope.launch {
                            if (summaryRunToken == token) summaryText = nextText
                        }
                    },
                    onDone = { done ->
                        scope.launch {
                            if (summaryRunToken == token) {
                                summaryText = done.markdown
                                summaryModel = done.model
                            }
                        }
                    },
                ).onFailure { err ->
                    if (err !is CancellationException && summaryRunToken == token) {
                        summaryError = err.message ?: "总结失败"
                    }
                }
            } finally {
                if (summaryRunToken == token) {
                    summaryLoading = false
                }
            }
        }
    }

    fun requestBlocksFromWebView(onReady: (List<TranslatableBlockDto>) -> Unit) {
        if (translatableBlocks.isNotEmpty()) {
            onReady(translatableBlocks)
            return
        }
        val activeView = webView
        if (activeView == null || !shellReady) {
            onReady(emptyList())
            return
        }
        activeView.evaluateJavascript("window.__extractBlocks && window.__extractBlocks();") { raw ->
            scope.launch {
                val extracted = withContext(Dispatchers.Default) {
                    val unwrapped = runCatching {
                        jsonCodec.decodeFromString<String>(raw.orEmpty())
                    }.getOrDefault(raw.orEmpty())
                    runCatching {
                        jsonCodec.decodeFromString<List<TranslatableBlockDto>>(unwrapped)
                    }.getOrDefault(emptyList())
                }
                if (extracted.isNotEmpty()) {
                    translatableBlocks = extracted
                }
                onReady(extracted)
            }
        }
    }

    fun beginTranslateWithBlocks(
        blocks: List<TranslatableBlockDto>,
        targetMode: AiTranslateMode,
        force: Boolean,
    ) {
        val d = detail ?: return
        translateMode = targetMode
        if (!force && translatedBlocks.isNotEmpty()) {
            pushTranslationToWebView(targetMode)
            return
        }
        translateJob?.cancel()
        translating = true
        translateError = null
        translateDone = 0
        translateTotal = blocks.size
        if (force) {
            translatedBlocks.clear()
            translatedTitle = null
        }
        translateJob = scope.launch {
            store.streamEntryTranslate(
                entryId = d.id,
                sourceMode = sourceMode,
                title = d.title,
                blocks = blocks,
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
                if (err !is CancellationException) {
                    translateError = err.message ?: "翻译失败"
                    toast.show("翻译失败", subtitle = translateError)
                }
            }
            translating = false
        }
    }

    fun startTranslate(targetMode: AiTranslateMode, force: Boolean = false) {
        if (detail == null) return
        if (translatableBlocks.isNotEmpty()) {
            beginTranslateWithBlocks(translatableBlocks, targetMode, force)
            return
        }
        requestBlocksFromWebView { extracted ->
            if (extracted.isEmpty()) {
                toast.show("当前文章暂无可翻译段落")
            } else {
                beginTranslateWithBlocks(extracted, targetMode, force)
            }
        }
    }

    val openExternal: (String) -> Unit = { rawUrl ->
        if (rawUrl.isNotBlank()) {
            val ok = CustomTabsHelper.openUrl(context, rawUrl)
            if (!ok) {
                runCatching { clipboardHelper.copy("rss_url", rawUrl) }
                toast.show("未能打开浏览器，已复制链接")
            }
        }
    }

    val openCurrentOriginal: () -> Unit = {
        val url = detail?.url.orEmpty()
        if (url.isNotBlank()) {
            openExternal(url)
        } else {
            toast.show("该文章缺少原文链接")
        }
    }

    val shareArticle: () -> Unit = {
        val d = detail
        val url = d?.url.orEmpty()
        if (url.isNotBlank()) {
            try {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, d?.title.orEmpty())
                    putExtra(Intent.EXTRA_TEXT, url)
                }
                context.startActivity(
                    Intent.createChooser(shareIntent, "分享文章").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            } catch (_: ActivityNotFoundException) {
                runCatching { clipboardHelper.copy("rss_url", url) }
                toast.show("未能打开分享面板，已复制链接")
            }
        } else {
            toast.show("该文章缺少原文链接")
        }
    }

    val triggerRetryExtract: () -> Unit = {
        val d = detail
        if (d != null && !extracting) {
            extracting = true
            scope.launch {
                try {
                    store.extractEntry(d.id)
                        .onSuccess { res ->
                            if (res.status == "ok") {
                                lastLoadedKey = ""
                                toast.show("已抓取原文")
                            } else {
                                toast.show("抓取失败", subtitle = res.error)
                            }
                        }
                        .onFailure { toast.show("抓取失败", subtitle = it.message) }
                } finally {
                    extracting = false
                }
            }
        }
    }

    val openCurrentFeed: () -> Unit = {
        val d = detail
        if (d != null) {
            val feedName = RssFormatters.displayFeedName(d.feedTitle, d.feedSiteUrl)
            onOpenFeed(
                AppRoute.ScopedTimeline(
                    feedId = d.feedId,
                    title = feedName.ifBlank { "订阅源" },
                ),
            )
        }
    }

    val switchToArticle: (Long) -> Unit = { target ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        hideChrome = false
        showTopBarTitle = false
        readProgress = 0f
        scrollAccumulator.dyDp = 0f
        val nextCached = store.state.value.entryCache[target]
        val nextIsNative = nextCached != null && ArticleNativeParser.canRenderNatively(resolveArticleBody(nextCached))
        if (!nextIsNative) {
            val prerendered = webViewPool.tryAcquirePrerendered(context, isDark, target)
            if (prerendered != null) {
                val previous = pooled
                lastLoadedKey = prerendered.prerenderedKey
                lastAppliedStyleVarsJson = prerendered.prerenderedStyleVarsJson
                lastAppliedNavJs = prerendered.prerenderedNavJs
                lastAppliedSummaryPayloadJson = prerendered.prerenderedSummaryPayloadJson
                pooled = prerendered
                shellReady = prerendered.shellReady
                if (previous != null) {
                    webViewPool.release(previous, keepStandby = true)
                }
            }
        }
        activeEntryId = target
    }

    // Sync cached detail updates from slice
    LaunchedEffect(activeEntryId, slice.cachedDetail) {
        val cached = slice.cachedDetail
        if (cached != null) {
            detail = cached
            loadingEntry = false
        }
    }

    // Cancel running streams when switching article or body source
    LaunchedEffect(activeEntryId, sourceMode) {
        summaryRunToken += 1
        summaryJob?.cancel()
        summaryJob = null
        summaryLoading = false
        translateJob?.cancel()
        translateJob = null
        translating = false
    }

    // Load active entry detail & auto-mark read
    LaunchedEffect(activeEntryId, reloadNonce) {
        loadError = null
        if (detail == null) loadingEntry = true
        store.loadEntry(activeEntryId)
            .onSuccess { d ->
                detail = d
                loadingEntry = false
                if (!d.read) {
                    store.setEntryState(d.id, read = true)
                        .onFailure { /* keep article visible; error is non-fatal */ }
                }
            }
            .onFailure { err ->
                loadingEntry = false
                loadError = err.message ?: "加载文章失败"
            }
    }

    // Best-effort prefetch of adjacent articles for instant prev/next navigation
    LaunchedEffect(activeEntryId, slice.prevId, slice.nextId, detail != null) {
        if (detail != null) {
            val neighbors = listOfNotNull(slice.nextId, slice.prevId)
            if (neighbors.isNotEmpty()) {
                store.prefetchEntries(neighbors)
            }
        }
    }

    // Hydrate AI cache (local-first) & lazy auto-summary
    LaunchedEffect(detail?.id, sourceMode) {
        val d = detail ?: return@LaunchedEffect
        val local = store.getLocalEntryAiCache(d.id, sourceMode)
        var hasSummary = false
        if (local != null) {
            val localSum = local.summary
            if (localSum != null && localSum.markdown.isNotBlank()) {
                summaryText = localSum.markdown
                summaryModel = localSum.model
                hasSummary = true
            }
            val localTr = local.translation
            if (localTr != null && localTr.blocks.isNotEmpty()) {
                translatedTitle = localTr.title
                translatedBlocks.clear()
                translatedBlocks.putAll(localTr.blocks)
            }
        }
        val remote = store.getEntryAiCache(d.id, sourceMode).getOrNull()
        if (remote != null) {
            val sum = remote.summary
            if (sum != null && sum.markdown.isNotBlank()) {
                summaryText = sum.markdown
                summaryModel = sum.model
                hasSummary = true
            }
            val tr = remote.translation
            if (tr != null && tr.blocks.isNotEmpty()) {
                translatedTitle = tr.title
                translatedBlocks.clear()
                translatedBlocks.putAll(tr.blocks)
            }
        }
        if (!hasSummary && !d.skipAi && d.autoSummary && !summaryLoading) {
            startSummary(force = false)
        }
    }

    // Lazy auto-translate once blocks are ready
    LaunchedEffect(translatableBlocks.size, detail?.id, sourceMode) {
        val d = detail ?: return@LaunchedEffect
        if (autoTrTriggered || translatableBlocks.isEmpty()) return@LaunchedEffect
        if (!d.skipAi && d.autoTranslate && translatedBlocks.isEmpty() && !translating) {
            autoTrTriggered = true
            startTranslate(AiTranslateMode.BILINGUAL, force = false)
        }
    }

    // Insets & dynamic CSS variables
    val bgInt = if (isDark) AndroidColor.BLACK else AndroidColor.WHITE
    val statusBarTopDp = with(density) { WindowInsets.statusBars.getTop(density).toDp().value }
    val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
    var measuredTopBarDp by remember { mutableFloatStateOf(0f) }
    val topContentInsetDp = ArticleHtmlBuilder.resolveTopInsetDp(
        statusBarTopDp = statusBarTopDp,
        measuredTopBarDp = measuredTopBarDp,
    )
    val bottomContentInsetDp = ArticleHtmlBuilder.resolveBottomInsetDp(
        navBarBottomDp = navBarBottomDp,
    )

    val styleVarsJson = remember(isDark, slice.fontSizeSp, slice.lineHeight, topContentInsetDp, bottomContentInsetDp) {
        ArticleHtmlBuilder.buildStyleVarsJson(
            isDark = isDark,
            fontSizeSp = slice.fontSizeSp,
            lineHeight = slice.lineHeight,
            topInsetDp = topContentInsetDp,
            bottomInsetDp = bottomContentInsetDp,
        )
    }
    val latestStyleVarsJson by rememberUpdatedState(styleVarsJson)

    val styleUpdateJs = remember(isDark, slice.fontSizeSp, slice.lineHeight, topContentInsetDp, bottomContentInsetDp) {
        ArticleHtmlBuilder.buildStyleUpdateJs(
            isDark = isDark,
            fontSizeSp = slice.fontSizeSp,
            lineHeight = slice.lineHeight,
            topInsetDp = topContentInsetDp,
            bottomInsetDp = bottomContentInsetDp,
        )
    }

    // Latest callbacks stored for stable bridge/delegate forwarding
    val latestOpenExternal by rememberUpdatedState(openExternal)
    val latestOpenOriginal by rememberUpdatedState(openCurrentOriginal)
    val latestOpenFeed by rememberUpdatedState(openCurrentFeed)
    val latestRetryExtract by rememberUpdatedState(triggerRetryExtract)
    val latestNavigateAdjacent by rememberUpdatedState<(String) -> Unit> { direction ->
        val target = when (direction) {
            "prev" -> slice.prevId
            "next" -> slice.nextId
            else -> null
        }
        if (target != null) {
            switchToArticle(target)
        }
    }
    val latestOnImageClick by rememberUpdatedState<(String, Int) -> Unit> { urlsJson, idx ->
        val list = runCatching {
            jsonCodec.decodeFromString<List<String>>(urlsJson)
        }.getOrDefault(emptyList()).filter { it.isNotBlank() }
        if (list.isNotEmpty()) {
            lightboxUrls = list
            lightboxIndex = idx.coerceIn(0, list.lastIndex)
            lightboxState.open(LIGHTBOX_KEY)
        }
    }
    val latestOnScroll by rememberUpdatedState<(Float, Boolean) -> Unit> { progress, bottom ->
        if (!loadingEntry && !extracting) {
            readProgress = progress
            if (bottom) hideChrome = false
        }
    }
    val latestOnNativeScroll by rememberUpdatedState<(Int, Int) -> Unit> { scrollY, oldScrollY ->
        if (loadingEntry || extracting) return@rememberUpdatedState
        val yDp = scrollY / density.density
        if (yDp >= 72f && !showTopBarTitle) {
            showTopBarTitle = true
        } else if (yDp < 44f && showTopBarTitle) {
            showTopBarTitle = false
        }
        val dyPx = scrollY - oldScrollY
        if (dyPx == 0) return@rememberUpdatedState
        val dyDp = dyPx / density.density
        val accum = scrollAccumulator
        if (yDp < 28f) {
            hideChrome = false
            accum.dyDp = 0f
            return@rememberUpdatedState
        }
        if ((dyDp > 0f && accum.dyDp < 0f) || (dyDp < 0f && accum.dyDp > 0f)) {
            accum.dyDp = 0f
        }
        accum.dyDp += dyDp
        if (accum.dyDp >= 16f) {
            hideChrome = true
            accum.dyDp = 0f
        } else if (accum.dyDp <= -20f) {
            hideChrome = false
            accum.dyDp = 0f
        }
    }
    val latestOnBlocksReady by rememberUpdatedState<(String) -> Unit> { blocksJson ->
        val blocks = runCatching {
            jsonCodec.decodeFromString<List<TranslatableBlockDto>>(blocksJson)
        }.getOrDefault(emptyList())
        translatableBlocks = blocks
        if (translateMode != AiTranslateMode.ORIGINAL && translatedBlocks.isNotEmpty()) {
            pushTranslationToWebView(translateMode)
        }
    }
    val latestOnSummaryAction by rememberUpdatedState<(String) -> Unit> { action ->
        when (action) {
            "expand" -> {
                summaryExpanded = true
                if (summaryText.isBlank() && !summaryLoading) {
                    startSummary(force = false)
                }
            }
            "collapse" -> summaryExpanded = false
            "stop" -> {
                summaryRunToken += 1
                summaryJob?.cancel()
                summaryJob = null
                summaryLoading = false
                if (summaryText.isBlank()) summaryExpanded = false
            }
            "copy" -> {
                if (summaryText.isNotBlank()) {
                    runCatching { clipboardHelper.copy("rss_summary", summaryText) }
                        .onSuccess { toast.show("已复制摘要") }
                        .onFailure { toast.show("复制失败") }
                }
            }
            "retry" -> startSummary(force = true)
            "settings" -> onOpenAiSettings()
        }
    }
    val latestOnTapBody by rememberUpdatedState {
        if (!findBarOpen && !loadingEntry && !extracting) {
            hideChrome = !hideChrome
        }
    }
    val latestOnFindResult by rememberUpdatedState<(Int, Int) -> Unit> { ordinal, total ->
        findActiveOrdinal = ordinal
        findTotalMatches = total
    }

    // Keep translatable blocks immediately synced for native articles
    LaunchedEffect(nativeDoc) {
        if (nativeDoc != null) {
            translatableBlocks = nativeDoc.translatableBlocks
        }
    }

    // Native find-in-page matches (computed off WebView)
    val nativeFindMatches = remember(nativeDoc, findQuery, findBarOpen) {
        if (nativeDoc == null || !findBarOpen || findQuery.isBlank()) {
            emptyList()
        } else {
            ArticleNativeParser.findMatches(nativeDoc.blocks, findQuery)
        }
    }
    LaunchedEffect(useNativeReader, nativeFindMatches) {
        if (useNativeReader) {
            findTotalMatches = nativeFindMatches.size
            findActiveOrdinal = 0
        }
    }

    // Build and push summary JS off the main thread (WebView mode only)
    var latestBuiltSummaryPayloadJson by remember { mutableStateOf("") }
    LaunchedEffect(displaySummaryText, summaryModel, summaryLoading, summaryError, summaryExpanded, shellReady, useNativeReader) {
        if (useNativeReader) return@LaunchedEffect
        val payloadJson = withContext(Dispatchers.Default) {
            ArticleHtmlBuilder.buildSummaryPayloadJson(
                expanded = summaryExpanded,
                loading = summaryLoading,
                error = summaryError,
                model = summaryModel,
                markdown = displaySummaryText,
            )
        }
        latestBuiltSummaryPayloadJson = payloadJson
        val activeView = webView
        if (activeView != null && shellReady && payloadJson != lastAppliedSummaryPayloadJson) {
            lastAppliedSummaryPayloadJson = payloadJson
            activeView.evaluateJavascript("window.__applyAiSummary && window.__applyAiSummary($payloadJson);", null)
        }
    }

    // Build and push adjacent navigation card JS (WebView mode only)
    val navUpdateJs = remember(slice.adjacentNav) {
        ArticleHtmlBuilder.buildAdjacentNavUpdateJs(slice.adjacentNav)
    }
    val latestNavJs by rememberUpdatedState(navUpdateJs)
    val latestAdjacentNav by rememberUpdatedState(slice.adjacentNav)
    LaunchedEffect(shellReady, navUpdateJs, useNativeReader) {
        val activeView = webView
        if (!useNativeReader && activeView != null && shellReady && navUpdateJs != lastAppliedNavJs) {
            lastAppliedNavJs = navUpdateJs
            activeView.evaluateJavascript(navUpdateJs, null)
        }
    }

    // Wire pooled WebView callbacks when a WebView slot is active
    DisposableEffect(pooled) {
        val activePooled = pooled ?: return@DisposableEffect onDispose {}
        val activeView = activePooled.webView
        shellReady = activePooled.shellReady
        activePooled.bridgeProxy.listener = object : ArticleBridgeListener {
            override fun onImageClick(urlsJson: String, index: Int) {
                latestOnImageClick(urlsJson, index)
            }

            override fun onImageFallback(host: String) {
                store.reportImgHost(host)
            }

            override fun onScroll(progress: Float, atBottom: Boolean) {
                latestOnScroll(progress, atBottom)
            }

            override fun onBlocksReady(blocksJson: String) {
                latestOnBlocksReady(blocksJson)
            }

            override fun onRetryExtract() {
                latestRetryExtract()
            }

            override fun onSummaryAction(action: String) {
                latestOnSummaryAction(action)
            }

            override fun onTapBody() {
                latestOnTapBody()
            }

            override fun onFeedClick() {
                latestOpenFeed()
            }

            override fun onTitleClick() {
                latestOpenOriginal()
            }

            override fun onNavigateAdjacent(direction: String) {
                latestNavigateAdjacent(direction)
            }
        }
        activePooled.clientProxy.delegate = object : ArticleWebClientDelegate {
            override fun onShellReady() {
                shellReady = true
            }

            override fun onOpenExternal(url: String) {
                latestOpenExternal(url)
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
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
        activeView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            latestOnFindResult(activeMatchOrdinal, numberOfMatches)
        }
        activeView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            latestOnNativeScroll(scrollY, oldScrollY)
        }
        onDispose {
            activePooled.bridgeProxy.listener = null
            activePooled.clientProxy.delegate = null
            activeView.setOnScrollChangeListener(null)
            activeView.setFindListener(null)
        }
    }

    // Release active WebView back to pool & trim standby on screen exit
    DisposableEffect(Unit) {
        onDispose {
            summaryJob?.cancel()
            translateJob?.cancel()
            customVideoCallback?.onCustomViewHidden()
            customVideoCallback = null
            customVideoView = null
            latestPooled?.let { active ->
                webViewPool.release(active, keepStandby = false)
                webViewPool.releaseStandbyIfUnused()
            }
        }
    }

    // Warm standby slot & prerender next complex article for 0ms adjacent switching
    LaunchedEffect(activeEntryId, slice.nextId, detail != null, isDark, styleVarsJson) {
        if (detail == null) return@LaunchedEffect
        val nextId = slice.nextId ?: return@LaunchedEffect
        delay(250L)
        val nextDetail = store.state.value.entryCache[nextId] ?: return@LaunchedEffect
        val nextSource = resolveArticleBodySource(nextDetail)
        val nextBody = resolveArticleBody(nextDetail)
        // Native articles render directly from memory cache without needing a standby WebView
        if (ArticleNativeParser.canRenderNatively(nextBody)) return@LaunchedEffect
        webViewPool.warmStandby(isDark)
        val nextBase = nextDetail.url.ifBlank { slice.serverBase.ifBlank { "https://localhost/" } }
        val nextKey = "$nextSource:${nextDetail.id}:${nextBody.hashCode()}:${slice.serverBase.hashCode()}"
        val showNextWarn = nextSource == "feed" &&
            nextDetail.extractionStatus == "failed" &&
            !nextDetail.extractionError.isNullOrBlank()
        val styleSnap = styleVarsJson
        val nextJs = withContext(Dispatchers.Default) {
            ArticleHtmlBuilder.buildApplyArticleJs(
                entry = nextDetail,
                bodyHtml = nextBody,
                serverBase = slice.serverBase,
                baseUrl = nextBase,
                showExtractWarn = showNextWarn,
                styleVarsJson = styleSnap,
                extractBlocks = !nextDetail.skipAi && nextDetail.autoTranslate,
            )
        }
        webViewPool.prerender(
            entryId = nextDetail.id,
            renderKey = nextKey,
            applyJs = nextJs,
            isDark = isDark,
            styleVarsJson = styleSnap,
        )
    }

    // Volume key navigation (disabled while overlays/find are open)
    val onVolumeNavState = rememberUpdatedState<(Boolean, Boolean) -> Boolean> { down, repeated ->
        val blocked = translateSheet.isVisible ||
            appearanceSheet.isVisible ||
            feedEditorSheet.isVisible ||
            findBarOpen ||
            lightboxState.activeKey != null ||
            customVideoView != null
        if (blocked) {
            false
        } else {
            if (!repeated) {
                val target = if (down) slice.nextId else slice.prevId
                if (target != null) {
                    switchToArticle(target)
                } else {
                    toast.show(if (down) "已是最后一篇" else "已是第一篇")
                }
            }
            true
        }
    }

    DisposableEffect(Unit) {
        onRegisterVolumeNav { down, repeated -> onVolumeNavState.value(down, repeated) }
        onDispose { onRegisterVolumeNav(null) }
    }

    // In-place article render when shell is ready and content changes (WebView mode only)
    LaunchedEffect(
        shellReady,
        detail?.id,
        detail?.extractedHtml,
        detail?.feedHtml,
        sourceMode,
        slice.serverBase,
        useNativeReader,
    ) {
        if (useNativeReader || !shellReady) return@LaunchedEffect
        val activeView = webView ?: return@LaunchedEffect
        val d = detail ?: return@LaunchedEffect
        val htmlBody = resolveArticleBody(d)
        val baseUrl = d.url.ifBlank { slice.serverBase.ifBlank { "https://localhost/" } }
        val renderKey = "$sourceMode:${d.id}:${htmlBody.hashCode()}:${slice.serverBase.hashCode()}"
        if (renderKey == lastLoadedKey) return@LaunchedEffect
        lastLoadedKey = renderKey
        hideChrome = false
        showTopBarTitle = false
        readProgress = 0f
        scrollAccumulator.dyDp = 0f

        val showExtractWarn = sourceMode == "feed" &&
            d.extractionStatus == "failed" &&
            !d.extractionError.isNullOrBlank()
        val styleSnapshot = latestStyleVarsJson
        val navSnapshot = latestAdjacentNav
        val navJsSnapshot = latestNavJs
        val summarySnapshot = latestBuiltSummaryPayloadJson
        val applyJs = withContext(Dispatchers.Default) {
            ArticleHtmlBuilder.buildApplyArticleJs(
                entry = d,
                bodyHtml = htmlBody,
                serverBase = slice.serverBase,
                baseUrl = baseUrl,
                showExtractWarn = showExtractWarn,
                styleVarsJson = styleSnapshot,
                adjacentNav = navSnapshot,
                summaryPayloadJson = summarySnapshot.takeIf { it.isNotEmpty() },
                extractBlocks = !d.skipAi && d.autoTranslate,
            )
        }
        lastAppliedStyleVarsJson = styleSnapshot
        lastAppliedNavJs = navJsSnapshot
        if (summarySnapshot.isNotEmpty()) {
            lastAppliedSummaryPayloadJson = summarySnapshot
        }
        activeView.scrollTo(0, 0)
        activeView.clearMatches()
        activeView.evaluateJavascript(applyJs, null)
    }

    // Apply live theme/typography/inset changes with zero reload (WebView mode only)
    LaunchedEffect(shellReady, styleUpdateJs, styleVarsJson, isDark, useNativeReader) {
        val activeView = webView ?: return@LaunchedEffect
        if (useNativeReader) return@LaunchedEffect
        activeView.setBackgroundColor(bgInt)
        if (shellReady && styleVarsJson != lastAppliedStyleVarsJson) {
            lastAppliedStyleVarsJson = styleVarsJson
            activeView.evaluateJavascript(styleUpdateJs, null)
        }
    }

    // Find in page (WebView mode only; native mode uses nativeFindMatches)
    LaunchedEffect(findBarOpen, findQuery, shellReady, useNativeReader) {
        if (useNativeReader) return@LaunchedEffect
        val activeView = webView ?: return@LaunchedEffect
        if (!findBarOpen || findQuery.isBlank()) {
            activeView.clearMatches()
            findActiveOrdinal = 0
            findTotalMatches = 0
        } else if (shellReady) {
            delay(250L)
            activeView.findAllAsync(findQuery)
        }
    }

    BackHandler(enabled = findBarOpen) {
        findBarOpen = false
        findQuery = ""
    }

    val isStarred = detail?.starred ?: slice.summaryFallback?.starred ?: false
    val isRead = detail?.read ?: slice.summaryFallback?.read ?: true
    val hasUrl = !detail?.url.isNullOrBlank()
    val feedName = detail?.let {
        RssFormatters.displayFeedName(it.feedTitle, it.feedSiteUrl)
    } ?: slice.summaryFallback?.let {
        RssFormatters.displayFeedName(it.feedTitle, it.feedSiteUrl)
    }.orEmpty()
    val canEditFeed = canEditArticleFeed(slice.feed)
    val pageBg = if (isDark) Color.Black else Color.White

    Scaffold(modifier = Modifier.fillMaxSize()) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBg),
        ) {
            val currentDetail = detail
            val currentNativeDoc = nativeDoc
            val activePooled = pooled
            if (currentDetail != null && currentNativeDoc != null) {
                val showExtractWarn = sourceMode == "feed" &&
                    currentDetail.extractionStatus == "failed" &&
                    !currentDetail.extractionError.isNullOrBlank()
                ArticleNativeReader(
                    entry = currentDetail,
                    doc = currentNativeDoc,
                    imageLoader = imageLoader,
                    isDark = isDark,
                    fontSizeSp = slice.fontSizeSp,
                    lineHeight = slice.lineHeight,
                    topInsetDp = topContentInsetDp,
                    bottomInsetDp = bottomContentInsetDp,
                    showExtractWarn = showExtractWarn,
                    adjacentNav = slice.adjacentNav,
                    translateMode = translateMode,
                    translatedTitle = translatedTitle,
                    translatedBlocks = translatedBlocks,
                    summaryExpanded = summaryExpanded,
                    summaryLoading = summaryLoading,
                    summaryError = summaryError,
                    summaryModel = summaryModel,
                    summaryMarkdown = displaySummaryText,
                    findMatches = nativeFindMatches,
                    activeFindOrdinal = findActiveOrdinal,
                    onScrollProgress = { progress, bottom -> latestOnScroll(progress, bottom) },
                    onScrollDelta = { dyDp, showTitle, nearTop ->
                        if (!loadingEntry && !extracting) {
                            if (showTitle != showTopBarTitle) showTopBarTitle = showTitle
                            if (nearTop) {
                                hideChrome = false
                                scrollAccumulator.dyDp = 0f
                            } else if (dyDp != 0f) {
                                if ((dyDp > 0f && scrollAccumulator.dyDp < 0f) || (dyDp < 0f && scrollAccumulator.dyDp > 0f)) {
                                    scrollAccumulator.dyDp = 0f
                                }
                                scrollAccumulator.dyDp += dyDp
                                if (scrollAccumulator.dyDp >= 16f) {
                                    hideChrome = true
                                    scrollAccumulator.dyDp = 0f
                                } else if (scrollAccumulator.dyDp <= -20f) {
                                    hideChrome = false
                                    scrollAccumulator.dyDp = 0f
                                }
                            }
                        }
                    },
                    onTapBody = { latestOnTapBody() },
                    onFeedClick = { latestOpenFeed() },
                    onTitleClick = { latestOpenOriginal() },
                    onOpenExternal = { url -> latestOpenExternal(url) },
                    onImageClick = { urls, idx ->
                        if (urls.isNotEmpty()) {
                            lightboxUrls = urls
                            lightboxIndex = idx.coerceIn(0, urls.lastIndex)
                            lightboxState.open(LIGHTBOX_KEY)
                        }
                    },
                    onImageFallback = { host -> store.reportImgHost(host) },
                    onRetryExtract = { latestRetryExtract() },
                    onSummaryAction = { action -> latestOnSummaryAction(action) },
                    onNavigateAdjacent = { dir -> latestNavigateAdjacent(dir) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (activePooled != null) {
                key(activePooled) {
                    AndroidView(
                        factory = { activePooled.webView },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Instant header preview when loading an uncached article
            if (loadingEntry && detail == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(pageBg)
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            top = topContentInsetDp.dp,
                            bottom = bottomContentInsetDp.dp,
                        ),
                ) {
                    val preview = slice.summaryFallback
                    if (preview != null) {
                        val previewFeed = RssFormatters.displayFeedName(preview.feedTitle, preview.feedSiteUrl)
                        val previewMeta = buildList {
                            preview.author?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                            RssFormatters.relativeTime(preview.publishedAt).takeIf { it.isNotEmpty() }?.let(::add)
                        }.joinToString(" / ")
                        Text(
                            text = if (previewMeta.isEmpty()) previewFeed else "$previewFeed / $previewMeta",
                            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.primary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = preview.title.ifBlank { "无标题" },
                            style = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.Bold),
                            color = cs.onSurface,
                        )
                        Spacer(Modifier.height(32.dp))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(size = 24.dp)
                        Text(
                            text = "加载中…",
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.onSurfaceVariantSummary,
                        )
                    }
                    if (preview == null) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            } else if (extracting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(pageBg.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(size = 24.dp)
                        Text(
                            text = "正在抓取原文…",
                            style = MiuixTheme.textStyles.footnote1,
                            color = cs.onSurfaceVariantSummary,
                        )
                    }
                }
            } else if (!loadError.isNullOrBlank() && detail == null) {
                AppEmptyState(
                    title = "加载失败",
                    message = loadError,
                    icon = { AppIcon("circle-alert", size = 34.dp, tint = cs.onSurfaceVariantSummary) },
                    action = {
                        MiuixButton(onClick = { reloadNonce += 1 }) {
                            Text("重试")
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 12.dp),
                )
            }

            // Minimal auto-hiding miuix SmallTopAppBar + 2dp reading progress bar
            AnimatedVisibility(
                visible = !hideChrome && !findBarOpen,
                enter = slideInVertically(animationSpec = tween(160)) { -it } + fadeIn(animationSpec = tween(140)),
                exit = slideOutVertically(animationSpec = tween(160)) { -it } + fadeOut(animationSpec = tween(140)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                ArticleTopBar(
                    title = feedName,
                    showTitle = showTopBarTitle,
                    progress = readProgress,
                    isStarred = isStarred,
                    isRead = isRead,
                    hasUrl = hasUrl,
                    hasDetail = detail != null,
                    canEditFeed = canEditFeed,
                    amberTint = amber,
                    onToggleStar = {
                        scope.launch {
                            store.setEntryState(activeEntryId, starred = !isStarred)
                                .onSuccess { toast.show(if (!isStarred) "已加入星标" else "已取消星标") }
                                .onFailure { toast.show("操作失败", subtitle = it.message) }
                        }
                    },
                    onOpenOriginal = openCurrentOriginal,
                    onOpenTranslate = {
                        if (!useNativeReader && translatableBlocks.isEmpty() && shellReady) {
                            webView?.evaluateJavascript("window.__extractBlocks && window.__extractBlocks();", null)
                        }
                        translateSheet.show()
                    },
                    onOpenAppearance = { appearanceSheet.show() },
                    onOpenFind = {
                        hideChrome = false
                        findBarOpen = true
                    },
                    onRetryExtract = triggerRetryExtract,
                    onShare = shareArticle,
                    onToggleRead = {
                        scope.launch {
                            store.setEntryState(activeEntryId, read = !isRead)
                                .onSuccess { toast.show(if (isRead) "已标为未读" else "已标为已读") }
                                .onFailure { toast.show("操作失败", subtitle = it.message) }
                        }
                    },
                    onOpenFeed = openCurrentFeed,
                    onEditFeed = {
                        slice.feed?.let { target ->
                            editingFeedTarget = target
                            feedEditorSheet.show()
                        }
                    },
                    modifier = Modifier.onSizeChanged { size ->
                        if (size.height > 0) {
                            measuredTopBarDp = with(density) { size.height.toDp().value }
                        }
                    },
                )
            }

            // Inline find bar replacing the top bar on solid cs.surface
            AnimatedVisibility(
                visible = findBarOpen,
                enter = slideInVertically(animationSpec = tween(160)) { -it } + fadeIn(animationSpec = tween(140)),
                exit = slideOutVertically(animationSpec = tween(160)) { -it } + fadeOut(animationSpec = tween(140)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
            ) {
                ArticleFindBar(
                    query = findQuery,
                    activeOrdinal = findActiveOrdinal,
                    totalMatches = findTotalMatches,
                    onQueryChange = { findQuery = it },
                    onFindPrev = {
                        if (useNativeReader) {
                            if (findTotalMatches > 0) {
                                findActiveOrdinal = (findActiveOrdinal - 1 + findTotalMatches) % findTotalMatches
                            }
                        } else {
                            webView?.findNext(false)
                        }
                    },
                    onFindNext = {
                        if (useNativeReader) {
                            if (findTotalMatches > 0) {
                                findActiveOrdinal = (findActiveOrdinal + 1) % findTotalMatches
                            }
                        } else {
                            webView?.findNext(true)
                        }
                    },
                    onClose = {
                        findBarOpen = false
                        findQuery = ""
                    },
                )
            }
        }
    }

    ArticleTranslateSheet(
        state = translateSheet,
        translateMode = translateMode,
        translating = translating,
        translateDone = translateDone,
        translateTotal = translateTotal,
        hasTranslatedBlocks = translatedBlocks.isNotEmpty(),
        translateError = translateError,
        onSelectMode = { target ->
            if (target == AiTranslateMode.ORIGINAL) {
                translateMode = AiTranslateMode.ORIGINAL
                pushTranslationToWebView(AiTranslateMode.ORIGINAL)
            } else {
                startTranslate(target, force = false)
            }
        },
        onStopTranslate = {
            translateJob?.cancel()
            translateJob = null
            translating = false
        },
        onRetranslate = {
            startTranslate(
                if (translateMode == AiTranslateMode.ORIGINAL) AiTranslateMode.BILINGUAL else translateMode,
                force = true,
            )
        },
    )

    ArticleAppearanceSheet(
        state = appearanceSheet,
        fontSizeSp = slice.fontSizeSp,
        lineHeight = slice.lineHeight,
        onFontSizeChange = { next ->
            store.updatePrefs { it.copy(articleFontSizeSp = next) }
        },
        onLineHeightChange = { next ->
            store.updatePrefs { it.copy(articleLineHeight = next) }
        },
        onReset = {
            store.updatePrefs {
                it.copy(
                    articleFontSizeSp = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
                    articleLineHeight = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
                )
            }
        },
    )

    editingFeedTarget?.let { targetFeed ->
        FeedEditorSheet(
            state = feedEditorSheet,
            editingFeed = targetFeed,
            store = store,
            toast = toast,
            onCreateRuleForFeed = onCreateRuleForFeed,
            onDeleted = onFeedDeleted,
        )
    }

    AppImageLightbox(
        state = lightboxState,
        urls = lightboxUrls,
        initialIndex = lightboxIndex,
        imageLoader = imageLoader,
    )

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
