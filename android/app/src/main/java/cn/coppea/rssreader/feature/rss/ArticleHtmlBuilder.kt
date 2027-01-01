package cn.coppea.rssreader.feature.rss

import java.io.File
import kotlin.math.roundToInt

/**
 * Builds self-contained HTML for the article WebView matching the app's OLED dark/light theme
 * and connecting images, videos, bilingual translation, volume scrolling, and scroll progress
 * to the native Compose shell.
 *
 * 静态 CSS/JS 位于 assets/article/（article.css / article.js），由 RssApplication 启动时调用
 * [installAssets] 注入并内联到文档中；纯 JVM 单测未注入时回退读取源码目录。
 *
 * 首次加载用 [buildDocument] 产出整页；同一 WebView 内切换文章用 [buildApplyArticleJs]
 * 让页面原地替换 DOM（window.__applyArticle），避免整页重载。
 */
object ArticleHtmlBuilder {

    @Volatile
    private var cachedCss: String? = null

    @Volatile
    private var cachedJs: String? = null

    fun installAssets(css: String, js: String) {
        cachedCss = css
        cachedJs = js
    }

    private fun staticCss(): String = cachedCss ?: readFallback("article.css").also { cachedCss = it }

    private fun staticJs(): String = cachedJs ?: readFallback("article.js").also { cachedJs = it }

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
        return (effectiveBarDp + 12f).roundToInt().coerceAtLeast(88)
    }

    fun resolveStatusFadeDp(statusBarTopDp: Float): Int =
        (statusBarTopDp.coerceAtLeast(24f) + 16f).roundToInt()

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
            append("<span class=\"meta-feed\">").append(safeFeed).append("</span>")
            if (safeAuthor != null) {
                append("<span class=\"meta-item\">").append(safeAuthor).append("</span>")
            }
            if (timeText.isNotEmpty()) {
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
        return "<div class=\"warn-note\" id=\"warn-note\"><span>原文抓取失败：${escapeHtml(entry.extractionError.orEmpty())}（当前显示 Feed 内容，可上拉底部打开原文）</span><button type=\"button\" class=\"warn-retry-btn\" id=\"warn-retry-btn\">重试抓取</button></div>"
    }

    private fun buildBodyHtml(bodyHtml: String, serverBase: String): String {
        val processed = rewriteRelativeProxyUrls(bodyHtml, serverBase)
        return processed.ifBlank { "<p class=\"empty-hint\">当前内容为空，可在顶部下拉抓取原文，或上拉底部打开原文。</p>" }
    }

    private fun buildPullRefreshTopHtml(hasUrl: Boolean): String = if (hasUrl) {
        """<div class="pull-refresh-top" id="pull-refresh-top" aria-hidden="true">
  <span class="pull-open-ring-wrap" aria-hidden="true">
    <svg class="pull-open-svg" viewBox="0 0 24 24" width="22" height="22">
      <circle class="pull-open-ring-bg" cx="12" cy="12" r="9.5" fill="none" stroke-width="2" />
      <circle class="pull-open-ring-fg" id="pull-refresh-ring" cx="12" cy="12" r="9.5" fill="none" stroke-width="2" stroke-linecap="round" stroke-dasharray="59.69" stroke-dashoffset="59.69" />
    </svg>
    <svg class="pull-open-icon" id="pull-refresh-icon" viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
      <path d="M8 4v8" />
      <path d="M4.5 8.5L8 12l3.5-3.5" />
    </svg>
  </span>
  <span class="pull-open-label" id="pull-refresh-label">下拉抓取原文</span>
</div>"""
    } else {
        ""
    }

    private fun buildPullFooterHtml(hasUrl: Boolean): String = if (hasUrl) {
        """<div class="pull-open-footer" id="pull-open-footer" role="button" tabindex="0">
  <span class="pull-open-ring-wrap" aria-hidden="true">
    <svg class="pull-open-svg" viewBox="0 0 24 24" width="22" height="22">
      <circle class="pull-open-ring-bg" cx="12" cy="12" r="9.5" fill="none" stroke-width="2" />
      <circle class="pull-open-ring-fg" id="pull-open-ring" cx="12" cy="12" r="9.5" fill="none" stroke-width="2" stroke-linecap="round" stroke-dasharray="59.69" stroke-dashoffset="59.69" />
    </svg>
    <svg class="pull-open-icon" id="pull-open-icon" viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
      <path d="M8 12V4" />
      <path d="M4.5 7.5L8 4l3.5 3.5" />
    </svg>
  </span>
  <span class="pull-open-label" id="pull-open-label">上拉打开原文</span>
</div>"""
    } else {
        ""
    }

    fun buildDocument(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        isDark: Boolean,
        showExtractWarn: Boolean = entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank(),
        fontSizeSp: Int = 16,
        lineHeight: Float = 1.75f,
        topInsetDp: Int = 112,
        bottomInsetDp: Int = 112,
        statusFadeDp: Int = 56,
        baseUrl: String = "",
        renderKey: String = "",
    ): String {
        val rootVars = buildString {
            append(":root {")
            for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
                append(name).append(": ").append(value).append(';')
            }
            append("--status-fade: ").append(statusFadeDp).append("px;")
            append("--top-inset: ").append(topInsetDp).append("px;")
            append("--bottom-inset: ").append(bottomInsetDp).append("px;")
            append("--fs: ").append(fontSizeSp).append("px;")
            append("--lh: ").append(lineHeight).append(';')
            append('}')
        }
        val safeTitle = buildTitleHtml(entry)
        val metaHtml = buildMetaHtml(entry)
        val ruleHitHtml = buildRuleHitHtml(entry)
        val extractWarnHtml = buildExtractWarnHtml(entry, showExtractWarn)
        val bodyInner = buildBodyHtml(bodyHtml, serverBase)
        val hasUrl = entry.url.isNotBlank()
        val pullTopHtml = buildPullRefreshTopHtml(hasUrl)
        val pullFooterHtml = buildPullFooterHtml(hasUrl)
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
<body data-tr-mode="original">
<div class="status-bar-fade" aria-hidden="true"></div>
$pullTopHtml
<div class="article-meta">$metaHtml</div>
<h1 class="article-title" id="article-title">$safeTitle</h1>
<div class="article-title-tr" id="title-tr"></div>
$ruleHitHtml
$extractWarnHtml
<section class="ai-summary-inline" id="ai-summary-inline" aria-label="AI 摘要"></section>
<article class="article-body" id="content">$bodyInner</article>
$pullFooterHtml
<script>
${staticJs()}</script>
</body>
</html>"""
    }

    /**
     * 原地切换文章时推给 WebView 的 JS：把标题、元信息、警告/规则横幅、正文与上下拉手势节点
     * 一次性换成新文章内容，并交给 article.js 的 window.__applyArticle 重新绑定交互。
     */
    fun buildApplyArticleJs(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        baseUrl: String = "",
        showExtractWarn: Boolean = entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank(),
    ): String {
        val hasUrl = entry.url.isNotBlank()
        val payload = buildString {
            append('{')
            append("\"baseUrl\":").append(jsonString(baseUrl.trim()))
            append(",\"titleHtml\":").append(jsonString(buildTitleHtml(entry)))
            append(",\"metaHtml\":").append(jsonString(buildMetaHtml(entry)))
            append(",\"ruleHitHtml\":").append(jsonString(buildRuleHitHtml(entry)))
            append(",\"warnHtml\":").append(jsonString(buildExtractWarnHtml(entry, showExtractWarn)))
            append(",\"bodyHtml\":").append(jsonString(buildBodyHtml(bodyHtml, serverBase)))
            append(",\"pullTopHtml\":").append(jsonString(buildPullRefreshTopHtml(hasUrl)))
            append(",\"pullFooterHtml\":").append(jsonString(buildPullFooterHtml(hasUrl)))
            append('}')
        }
        return "window.__applyArticle && window.__applyArticle($payload);"
    }

    fun buildStyleUpdateJs(
        isDark: Boolean,
        fontSizeSp: Int = 16,
        lineHeight: Float = 1.75f,
        topInsetDp: Int? = null,
        bottomInsetDp: Int? = null,
        statusFadeDp: Int? = null,
    ): String = buildString {
        append("(function(){var r=document.documentElement.style;")
        for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
            append("r.setProperty('").append(name).append("','").append(value).append("');")
        }
        if (topInsetDp != null) append("r.setProperty('--top-inset','${topInsetDp}px');")
        if (bottomInsetDp != null) append("r.setProperty('--bottom-inset','${bottomInsetDp}px');")
        if (statusFadeDp != null) append("r.setProperty('--status-fade','${statusFadeDp}px');")
        append("r.setProperty('--fs','${fontSizeSp}px');")
        append("r.setProperty('--lh','$lineHeight');")
        append("})();")
    }

    /** 组装推给 WebView 摘要卡片的 JS：把 Markdown 摘要转成 HTML，和卡片状态一起交给 __applyAiSummary。 */
    fun buildSummaryUpdateJs(
        expanded: Boolean,
        loading: Boolean,
        error: String?,
        model: String,
        markdown: String,
    ): String {
        val html = SummaryMarkdownHtml.toHtml(markdown)
        val payload = buildString(html.length + 128) {
            append("{\"expanded\":").append(if (expanded) "true" else "false")
            append(",\"loading\":").append(if (loading) "true" else "false")
            append(",\"error\":").append(error?.takeIf { it.isNotBlank() }?.let(::jsonString) ?: "null")
            append(",\"model\":").append(jsonString(model))
            append(",\"html\":").append(jsonString(html))
            append("}")
        }
        return "window.__applyAiSummary && window.__applyAiSummary($payload);"
    }
}
