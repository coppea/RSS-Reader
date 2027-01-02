package cn.coppea.rssreader.feature.rss

import java.io.File
import kotlin.math.roundToInt

data class ArticleAdjacentItem(
    val id: Long,
    val title: String,
)

data class ArticleAdjacentNav(
    val prev: ArticleAdjacentItem? = null,
    val next: ArticleAdjacentItem? = null,
)

/**
 * Builds self-contained HTML for the article WebView matching the app's miuix / HyperOS
 * dark/light theme and connecting images, videos, bilingual translation, inline AI summary,
 * and throttled scroll progress to the native Compose shell.
 *
 * 静态 CSS/JS 位于 assets/article/（article.css / article.js），由 RssApplication 启动时调用
 * [installAssets] 注入并内联到文档中；纯 JVM 单测未注入时回退读取源码目录。
 *
 * 预热/复用池通过 [buildShellDocument] 加载空白阅读器骨架；切文章统一走 [buildApplyArticleJs]
 * 让页面原地替换 DOM（window.__applyArticle），避免整页重载。
 */
object ArticleHtmlBuilder {

    @Volatile
    private var cachedCss: String? = null

    @Volatile
    private var cachedJs: String? = null

    @Volatile
    private var assetLoader: ((String) -> String)? = null

    fun installAssets(css: String, js: String) {
        cachedCss = css
        cachedJs = js
    }

    fun bindAssetLoader(loader: (String) -> String) {
        assetLoader = loader
    }

    fun preloadAssets() {
        staticCss()
        staticJs()
    }

    private fun staticCss(): String =
        cachedCss ?: runCatching { assetLoader?.invoke("article.css") }.getOrNull()?.also { cachedCss = it }
            ?: readFallback("article.css").also { cachedCss = it }

    private fun staticJs(): String =
        cachedJs ?: runCatching { assetLoader?.invoke("article.js") }.getOrNull()?.also { cachedJs = it }
            ?: readFallback("article.js").also { cachedJs = it }

    private fun readFallback(fileName: String): String {
        val candidates = listOf(
            File("src/main/assets/article", fileName),
            File("app/src/main/assets/article", fileName),
            File("android/app/src/main/assets/article", fileName),
        )
        return candidates.firstOrNull { it.isFile }?.readText().orEmpty()
    }

    fun escapeHtml(raw: String): String = buildString(raw.length + 16) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private val REWRITE_IMG_RE = Regex("""(src|data-proxy-src|data-proxy|data-fallback|poster)=(["'])/img\?""")
    private val REWRITE_API_RE = Regex("""(src|data-proxy-src|data-proxy|data-fallback|poster)=(["'])/api/""")

    fun rewriteRelativeProxyUrls(html: String, baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        if (cleanBase.isEmpty()) return html
        return html
            .replace(REWRITE_IMG_RE, "$1=$2$cleanBase/img?")
            .replace(REWRITE_API_RE, "$1=$2$cleanBase/api/")
    }

    fun resolveTopInsetDp(statusBarTopDp: Float, measuredTopBarDp: Float): Int {
        val minBarHeightDp = statusBarTopDp.coerceAtLeast(0f) + 56f
        val effectiveBarDp = maxOf(measuredTopBarDp, minBarHeightDp)
        return (effectiveBarDp + 14f).roundToInt().coerceAtLeast(88)
    }

    fun resolveBottomInsetDp(navBarBottomDp: Float): Int =
        (navBarBottomDp.coerceAtLeast(0f) + 40f).roundToInt().coerceAtLeast(48)

    fun jsonString(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003C")
                '>' -> append("\\u003E")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private fun buildTitleHtml(entry: EntryDetailDto): String =
        escapeHtml(entry.title.ifBlank { "无标题" })

    private fun buildMetaHtml(entry: EntryDetailDto): String {
        val safeFeed = escapeHtml(RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl))
        val safeAuthor = entry.author?.trim()?.takeIf { it.isNotEmpty() }?.let(::escapeHtml)
        val timeText = escapeHtml(RssFormatters.relativeTime(entry.publishedAt))
        return buildString {
            append("<button type=\"button\" class=\"meta-feed\">").append(safeFeed).append("</button>")
            if (safeAuthor != null) {
                append("<span class=\"meta-sep\" aria-hidden=\"true\">/</span>")
                append("<span class=\"meta-item\">").append(safeAuthor).append("</span>")
            }
            if (timeText.isNotEmpty()) {
                append("<span class=\"meta-sep\" aria-hidden=\"true\">/</span>")
                append("<span class=\"meta-item\">").append(timeText).append("</span>")
            }
        }
    }

    private fun buildRuleHitHtml(entry: EntryDetailDto): String {
        val names = entry.ruleHits
            .mapNotNull { it.ruleName.trim().takeIf(String::isNotEmpty) }
            .takeIf { it.isNotEmpty() }
            ?.joinToString("、")
            ?: return ""
        return "<div class=\"rule-hit-note\" id=\"rule-hit-note\">命中规则：${escapeHtml(names)}</div>"
    }

    private fun buildExtractWarnHtml(entry: EntryDetailDto, showExtractWarn: Boolean): String {
        val visible = showExtractWarn && entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank()
        if (!visible) return ""
        return "<div class=\"warn-note\" id=\"warn-note\"><span>原文抓取失败：${escapeHtml(entry.extractionError.orEmpty())}（当前显示订阅源内容）</span><button type=\"button\" class=\"warn-retry-btn\" id=\"warn-retry-btn\">重试抓取</button></div>"
    }

    private fun buildBodyHtml(bodyHtml: String, serverBase: String): String {
        val processed = rewriteRelativeProxyUrls(bodyHtml, serverBase)
        return processed.ifBlank { "<p class=\"empty-hint\">当前内容为空，可在右上角菜单点击「重新抓取原文」或直接打开原文。</p>" }
    }

    private fun buildRootVars(
        isDark: Boolean,
        fontSizeSp: Int,
        lineHeight: Float,
        topInsetDp: Int,
        bottomInsetDp: Int,
    ): String = buildString {
        append(":root {")
        for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
            append(name).append(": ").append(value).append(';')
        }
        append("--top-inset: ").append(topInsetDp).append("px;")
        append("--bottom-inset: ").append(bottomInsetDp).append("px;")
        append("--fs: ").append(fontSizeSp).append("px;")
        append("--lh: ").append(lineHeight).append(';')
        append('}')
    }

    /**
     * Builds the reusable empty reader shell HTML preloaded into [ArticleWebViewPool].
     */
    fun buildShellDocument(
        isDark: Boolean,
        fontSizeSp: Int = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
        lineHeight: Float = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
        topInsetDp: Int = 104,
        bottomInsetDp: Int = 48,
    ): String {
        val rootVars = buildRootVars(isDark, fontSizeSp, lineHeight, topInsetDp, bottomInsetDp)
        return """<!doctype html>
<html lang="zh-CN" data-render-key="shell">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover" />
<style>
$rootVars
${staticCss()}</style>
</head>
<body data-tr-mode="original" data-has-url="0">
<div class="article-meta"></div>
<h1 class="article-title" id="article-title"></h1>
<div class="article-title-tr" id="title-tr"></div>
<section class="ai-summary-inline" id="ai-summary-inline" aria-label="AI 摘要"></section>
<article class="article-body" id="content"></article>
<nav class="article-nav" id="article-nav" aria-label="相邻文章"></nav>
<script>
${staticJs()}</script>
</body>
</html>"""
    }

    fun buildDocument(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        isDark: Boolean,
        showExtractWarn: Boolean = entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank(),
        fontSizeSp: Int = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
        lineHeight: Float = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
        topInsetDp: Int = 104,
        bottomInsetDp: Int = 48,
        baseUrl: String = "",
        renderKey: String = "",
    ): String {
        val rootVars = buildRootVars(isDark, fontSizeSp, lineHeight, topInsetDp, bottomInsetDp)
        val safeTitle = buildTitleHtml(entry)
        val metaHtml = buildMetaHtml(entry)
        val ruleHitHtml = buildRuleHitHtml(entry)
        val extractWarnHtml = buildExtractWarnHtml(entry, showExtractWarn)
        val bodyInner = buildBodyHtml(bodyHtml, serverBase)
        val hasUrlAttr = if (entry.url.isNotBlank()) "1" else "0"
        val baseTag = if (baseUrl.isNotBlank()) {
            "<base id=\"article-base\" href=\"${escapeHtml(baseUrl.trim())}\" />\n"
        } else {
            ""
        }
        val renderKeyAttr = if (renderKey.isNotBlank()) {
            " data-render-key=\"${escapeHtml(renderKey)}\""
        } else {
            ""
        }

        return """<!doctype html>
<html lang="zh-CN"$renderKeyAttr>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover" />
$baseTag<style>
$rootVars
${staticCss()}</style>
</head>
<body data-tr-mode="original" data-has-url="$hasUrlAttr">
<div class="article-meta">$metaHtml</div>
<h1 class="article-title" id="article-title">$safeTitle</h1>
<div class="article-title-tr" id="title-tr"></div>
$ruleHitHtml
$extractWarnHtml
<section class="ai-summary-inline" id="ai-summary-inline" aria-label="AI 摘要"></section>
<article class="article-body" id="content">$bodyInner</article>
<nav class="article-nav" id="article-nav" aria-label="相邻文章"></nav>
<script>
${staticJs()}</script>
</body>
</html>"""
    }

    /**
     * 原地切换文章时推给 WebView 的 JS：把样式变量、标题、元信息、警告/规则横幅、摘要卡片、
     * 相邻文章导航与正文一次性打包交给 article.js 的 window.__applyArticle 原子应用。
     */
    fun buildApplyArticleJs(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        baseUrl: String = "",
        showExtractWarn: Boolean = entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank(),
        styleVarsJson: String? = null,
        adjacentNav: ArticleAdjacentNav? = null,
        summaryPayloadJson: String? = null,
        extractBlocks: Boolean = false,
    ): String {
        val payload = buildString {
            append('{')
            append("\"baseUrl\":").append(jsonString(baseUrl.trim()))
            append(",\"hasUrl\":").append(if (entry.url.isNotBlank()) "true" else "false")
            append(",\"titleHtml\":").append(jsonString(buildTitleHtml(entry)))
            append(",\"metaHtml\":").append(jsonString(buildMetaHtml(entry)))
            append(",\"ruleHitHtml\":").append(jsonString(buildRuleHitHtml(entry)))
            append(",\"warnHtml\":").append(jsonString(buildExtractWarnHtml(entry, showExtractWarn)))
            append(",\"bodyHtml\":").append(jsonString(buildBodyHtml(bodyHtml, serverBase)))
            append(",\"extractBlocks\":").append(if (extractBlocks) "true" else "false")
            if (!styleVarsJson.isNullOrBlank()) {
                append(",\"styleVars\":").append(styleVarsJson)
            }
            if (adjacentNav != null) {
                append(",\"nav\":").append(buildAdjacentNavPayloadJson(adjacentNav))
            }
            if (!summaryPayloadJson.isNullOrBlank()) {
                append(",\"summary\":").append(summaryPayloadJson)
            }
            append('}')
        }
        return "window.__applyArticle && window.__applyArticle($payload);"
    }

    /** 组装文末「上一篇 / 下一篇」内联卡片的 JSON 载荷；只传递标题文本。 */
    fun buildAdjacentNavPayloadJson(nav: ArticleAdjacentNav): String {
        fun encodeItem(item: ArticleAdjacentItem?): String {
            if (item == null) return "null"
            val safeTitle = item.title.trim().ifBlank { "无标题" }
            return "{\"title\":${jsonString(safeTitle)}}"
        }
        return "{\"prev\":${encodeItem(nav.prev)},\"next\":${encodeItem(nav.next)}}"
    }

    /** 组装文末「上一篇 / 下一篇」内联卡片的 JS；只传递标题文本，跳转方向交由原生按 ID 执行。 */
    fun buildAdjacentNavUpdateJs(nav: ArticleAdjacentNav): String =
        "window.__applyAdjacentNav && window.__applyAdjacentNav(${buildAdjacentNavPayloadJson(nav)});"

    /** 组装主题、字号、行高与安全区内边距的 CSS 变量 JSON 映射。 */
    fun buildStyleVarsJson(
        isDark: Boolean,
        fontSizeSp: Int = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
        lineHeight: Float = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
        topInsetDp: Int? = null,
        bottomInsetDp: Int? = null,
    ): String = buildString {
        append('{')
        var first = true
        for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
            if (!first) append(',')
            first = false
            append(jsonString(name)).append(':').append(jsonString(value))
        }
        if (topInsetDp != null) {
            append(",\"--top-inset\":").append(jsonString("${topInsetDp}px"))
        }
        if (bottomInsetDp != null) {
            append(",\"--bottom-inset\":").append(jsonString("${bottomInsetDp}px"))
        }
        append(",\"--fs\":").append(jsonString("${fontSizeSp}px"))
        append(",\"--lh\":").append(jsonString("$lineHeight"))
        append('}')
    }

    fun buildStyleUpdateJs(
        isDark: Boolean,
        fontSizeSp: Int = ReaderPrefs.DEFAULT_ARTICLE_FONT_SIZE_SP,
        lineHeight: Float = ReaderPrefs.DEFAULT_ARTICLE_LINE_HEIGHT,
        topInsetDp: Int? = null,
        bottomInsetDp: Int? = null,
    ): String = buildString {
        append("(function(){var r=document.documentElement.style;")
        for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
            append("r.setProperty('").append(name).append("','").append(value).append("');")
        }
        if (topInsetDp != null) append("r.setProperty('--top-inset','${topInsetDp}px');")
        if (bottomInsetDp != null) append("r.setProperty('--bottom-inset','${bottomInsetDp}px');")
        append("r.setProperty('--fs','${fontSizeSp}px');")
        append("r.setProperty('--lh','$lineHeight');")
        append("})();")
    }

    /** 组装推给 WebView 摘要卡片的 JSON 载荷。 */
    fun buildSummaryPayloadJson(
        expanded: Boolean,
        loading: Boolean,
        error: String?,
        model: String,
        markdown: String,
    ): String {
        val html = SummaryMarkdownHtml.toHtml(markdown)
        return buildString(html.length + 128) {
            append("{\"expanded\":").append(if (expanded) "true" else "false")
            append(",\"loading\":").append(if (loading) "true" else "false")
            append(",\"error\":").append(error?.takeIf { it.isNotBlank() }?.let(::jsonString) ?: "null")
            append(",\"model\":").append(jsonString(model))
            append(",\"html\":").append(jsonString(html))
            append("}")
        }
    }

    /** 组装推给 WebView 摘要卡片的 JS：把 Markdown 摘要转成 HTML，和卡片状态一起交给 __applyAiSummary。 */
    fun buildSummaryUpdateJs(
        expanded: Boolean,
        loading: Boolean,
        error: String?,
        model: String,
        markdown: String,
    ): String =
        "window.__applyAiSummary && window.__applyAiSummary(${buildSummaryPayloadJson(expanded, loading, error, model, markdown)});"
}
