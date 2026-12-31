package cn.coppea.rssreader.feature.rss

import kotlin.math.roundToInt

/**
 * Builds self-contained HTML for the article WebView matching the app's OLED dark/light theme
 * and connecting images, videos, bilingual translation, volume scrolling, and scroll progress
 * to the native Compose shell.
 */
object ArticleHtmlBuilder {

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

    fun buildSummaryUpdateJs(
        text: String,
        model: String,
        loading: Boolean,
        expanded: Boolean,
        error: String?,
    ): String {
        val errorArg = if (error != null) jsonString(error) else "null"
        return "window.__applySummaryState && window.__applySummaryState({" +
            "text:${jsonString(text)}," +
            "model:${jsonString(model)}," +
            "loading:$loading," +
            "expanded:$expanded," +
            "error:$errorArg" +
            "});"
    }

    fun buildDocument(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        isDark: Boolean,
        fontSizeSp: Int = 16,
        lineHeight: Float = 1.75f,
        topInsetDp: Int = 112,
        bottomInsetDp: Int = 112,
        statusFadeDp: Int = 56,
    ): String {
        val bg = if (isDark) "#000000" else "#FFFFFF"
        val fg = if (isDark) "#F2F2F7" else "#1C1C1E"
        val trFg = if (isDark) "#D1D1D6" else "#3A3A3C"
        val muted = if (isDark) "#98989D" else "#6E6E73"
        val accent = if (isDark) "#FF9F0A" else "#E67700"
        val quoteBg = if (isDark) "#1C1C1E" else "#F2F2F7"
        val border = if (isDark) "#2C2C2E" else "#E5E5EA"
        val codeBg = if (isDark) "#1C1C1E" else "#F5F5F7"
        val pullBg = if (isDark) "rgba(28,28,30,0.94)" else "rgba(255,255,255,0.96)"
        val pullArmedBg = if (isDark) "rgba(44,32,12,0.96)" else "rgba(255,247,237,0.98)"
        val statusFadeStart = if (isDark) "rgba(0,0,0,0.88)" else "rgba(255,255,255,0.88)"
        val statusFadeMid = if (isDark) "rgba(0,0,0,0.42)" else "rgba(255,255,255,0.42)"
        val statusFadeEnd = if (isDark) "rgba(0,0,0,0)" else "rgba(255,255,255,0)"
        val aiBg = if (isDark) "#161618" else "#F6F6F9"
        val aiBgActive = if (isDark) "rgba(191,90,242,0.09)" else "rgba(175,82,222,0.055)"
        val aiBorder = if (isDark) "rgba(255,255,255,0.12)" else "rgba(60,60,67,0.14)"
        val aiBorderActive = if (isDark) "rgba(191,90,242,0.30)" else "rgba(175,82,222,0.24)"
        val aiAccent = if (isDark) "#BF5AF2" else "#AF52DE"
        val aiAccentSoft = if (isDark) "rgba(191,90,242,0.20)" else "rgba(175,82,222,0.12)"
        val aiBtnBg = if (isDark) "rgba(255,255,255,0.10)" else "rgba(120,120,128,0.14)"
        val aiDanger = if (isDark) "#FF453A" else "#FF3B30"
        val aiDangerSoft = if (isDark) "rgba(255,69,58,0.20)" else "rgba(255,59,48,0.12)"

        val safeTitle = escapeHtml(entry.title.ifBlank { "无标题" })
        val safeFeed = escapeHtml(RssFormatters.displayFeedName(entry.feedTitle, entry.feedSiteUrl))
        val safeAuthor = entry.author?.trim()?.takeIf { it.isNotEmpty() }?.let(::escapeHtml)
        val timeText = escapeHtml(RssFormatters.relativeTime(entry.publishedAt))
        val processedBody = rewriteRelativeProxyUrls(bodyHtml, serverBase)

        val metaHtml = buildString {
            append("<span class=\"meta-feed\">").append(safeFeed).append("</span>")
            if (safeAuthor != null) {
                append("<span class=\"meta-item\">").append(safeAuthor).append("</span>")
            }
            if (timeText.isNotEmpty()) {
                append("<span class=\"meta-item\">").append(timeText).append("</span>")
            }
        }

        val ruleHitHtml = entry.ruleHits
            .mapNotNull { it.ruleName.trim().takeIf(String::isNotEmpty) }
            .takeIf { it.isNotEmpty() }
            ?.joinToString("、")
            ?.let { names ->
                "<div class=\"rule-hit-note\">命中规则：${escapeHtml(names)}</div>"
            }.orEmpty()

        val extractWarnHtml = if (entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank()) {
            "<div class=\"warn-note\"><span>全文抽取失败：${escapeHtml(entry.extractionError)}（已回退为 Feed 原文，可上拉底部打开原文）</span><button type=\"button\" class=\"warn-retry-btn\" id=\"warn-retry-btn\">重试抽取</button></div>"
        } else {
            ""
        }

        val pullOpenFooterHtml = if (entry.url.isNotBlank()) {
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

        return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover" />
<style>
:root {
  --bg: $bg;
  --fg: $fg;
  --tr-fg: $trFg;
  --muted: $muted;
  --accent: $accent;
  --quote-bg: $quoteBg;
  --border: $border;
  --code-bg: $codeBg;
  --pull-bg: $pullBg;
  --pull-armed-bg: $pullArmedBg;
  --status-fade: ${statusFadeDp}px;
  --status-fade-start: $statusFadeStart;
  --status-fade-mid: $statusFadeMid;
  --status-fade-end: $statusFadeEnd;
  --ai-bg: $aiBg;
  --ai-bg-active: $aiBgActive;
  --ai-border: $aiBorder;
  --ai-border-active: $aiBorderActive;
  --ai-accent: $aiAccent;
  --ai-accent-soft: $aiAccentSoft;
  --ai-btn-bg: $aiBtnBg;
  --ai-danger: $aiDanger;
  --ai-danger-soft: $aiDangerSoft;
  --top-inset: ${topInsetDp}px;
  --bottom-inset: ${bottomInsetDp}px;
  --fs: ${fontSizeSp}px;
  --lh: $lineHeight;
}
* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
html, body {
  margin: 0;
  padding: 0;
  background: var(--bg);
  color: var(--fg);
  font-family: -apple-system, "PingFang SC", "MiSans", "Noto Sans CJK SC", sans-serif;
  font-size: var(--fs);
  line-height: var(--lh);
  word-wrap: break-word;
  overflow-wrap: anywhere;
}
body {
  padding: var(--top-inset) 18px var(--bottom-inset) 18px;
}
.status-bar-fade {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  height: var(--status-fade);
  background: linear-gradient(to bottom, var(--status-fade-start) 0%, var(--status-fade-mid) 58%, var(--status-fade-end) 100%);
  pointer-events: none;
  z-index: 30;
}
.article-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 12px;
}
.meta-feed {
  background: ${if (isDark) "rgba(255,159,10,0.20)" else "rgba(230,119,0,0.12)"};
  color: var(--accent);
  font-weight: 600;
  padding: 2px 9px;
  border-radius: 999px;
}
.meta-item {
  color: var(--muted);
}
h1.article-title {
  margin: 0 0 10px 0;
  font-size: 1.45em;
  line-height: 1.32;
  font-weight: 700;
  letter-spacing: -0.01em;
}
.article-title-tr {
  margin: 0 0 16px 0;
  font-size: 1.15em;
  line-height: 1.4;
  font-weight: 600;
  color: var(--tr-fg);
  display: none;
}
body[data-tr-mode="bilingual"] .article-title-tr[data-has="1"],
body[data-tr-mode="translated"] .article-title-tr[data-has="1"] {
  display: block;
}
body[data-tr-mode="translated"] h1.article-title[data-tr-hide="1"] {
  display: none;
}
body[data-tr-mode="original"] .tr-text {
  display: none !important;
}
body[data-tr-mode="translated"] [data-tr-has="1"] > .tr-orig {
  display: none !important;
}
.tr-text {
  display: block;
  margin-top: 6px;
  color: var(--tr-fg);
  border-left: 2px solid ${if (isDark) "rgba(255,159,10,0.45)" else "rgba(230,119,0,0.45)"};
  padding-left: 10px;
}
body[data-tr-mode="translated"] .tr-text {
  margin-top: 0;
  border-left: none;
  padding-left: 0;
  color: var(--fg);
}
.article-body {
  font-size: 1em;
  line-height: var(--lh);
  margin-top: 12px;
}
.article-body h1, .article-body h2, .article-body h3, .article-body h4 {
  line-height: 1.35;
  margin: 1.25em 0 0.5em 0;
  font-weight: 700;
}
.article-body p { margin: 0 0 0.9em 0; }
.article-body a {
  color: var(--accent);
  text-decoration: none;
  border-bottom: 1px solid ${if (isDark) "rgba(255,159,10,0.35)" else "rgba(230,119,0,0.35)"};
}
.article-body img {
  display: block;
  max-width: 100% !important;
  width: auto;
  height: auto !important;
  border-radius: 10px;
  margin: 12px auto;
  background: var(--quote-bg);
}
.article-body figure {
  margin: 14px 0;
  text-align: center;
}
.article-body figcaption {
  font-size: 12px;
  color: var(--muted);
  margin-top: 6px;
}
.article-body blockquote {
  margin: 14px 0;
  padding: 10px 14px;
  border-left: 3px solid var(--accent);
  background: var(--quote-bg);
  border-radius: 0 10px 10px 0;
  color: var(--fg);
}
.article-body blockquote p:last-child { margin-bottom: 0; }
.article-body pre {
  background: var(--code-bg);
  padding: 12px 14px;
  border-radius: 10px;
  overflow-x: auto;
  font-size: 0.86em;
  line-height: 1.5;
  border: 1px solid var(--border);
}
.article-body code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.9em;
  background: var(--code-bg);
  padding: 1px 5px;
  border-radius: 5px;
}
.article-body pre code { background: transparent; padding: 0; }
.article-body table {
  width: 100%;
  border-collapse: collapse;
  margin: 14px 0;
  font-size: 0.9em;
  display: block;
  overflow-x: auto;
}
.article-body th, .article-body td {
  border: 1px solid var(--border);
  padding: 7px 10px;
  text-align: left;
}
.article-body hr {
  border: none;
  border-top: 1px solid var(--border);
  margin: 20px 0;
}
.video-facade {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 14px 0;
  padding: 12px 14px;
  border-radius: 12px;
  border: 1px solid var(--border);
  background: var(--quote-bg);
}
.video-facade-btn {
  appearance: none;
  border: 0;
  background: transparent;
  padding: 0;
  margin: 0;
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  text-align: left;
  color: var(--fg);
  font: inherit;
}
.video-facade-play {
  width: 40px;
  height: 40px;
  border-radius: 999px;
  background: var(--accent);
  position: relative;
  flex-shrink: 0;
}
.video-facade-play::after {
  content: "";
  position: absolute;
  left: 16px;
  top: 12px;
  border-style: solid;
  border-width: 8px 0 8px 13px;
  border-color: transparent transparent transparent #FFFFFF;
}
.video-facade-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.video-facade-badge {
  font-size: 11px;
  font-weight: 700;
  color: var(--accent);
  line-height: 1.2;
}
.video-facade-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--fg);
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.video-facade-hint {
  font-size: 12px;
  color: var(--muted);
  line-height: 1.3;
}
.video-inline-player {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 9;
  margin: 14px 0;
  border-radius: 12px;
  overflow: hidden;
  background: #000000;
}
.video-inline-player iframe,
.video-inline-player video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  border: 0;
  background: #000000;
  border-radius: 0;
}
.article-body iframe, .article-body video {
  max-width: 100%;
  border-radius: 12px;
}
.empty-hint {
  color: var(--muted);
  text-align: center;
  padding: 40px 12px;
}
.rule-hit-note {
  margin: 0 0 12px 0;
  padding: 6px 10px;
  border-radius: 8px;
  background: var(--quote-bg);
  color: var(--muted);
  font-size: 12px;
  line-height: 1.45;
}
.warn-note {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 0 0 14px 0;
  padding: 9px 12px;
  border-radius: 10px;
  background: ${if (isDark) "rgba(255,159,10,0.18)" else "rgba(217,119,6,0.12)"};
  color: ${if (isDark) "#FF9F0A" else "#B45309"};
  font-size: 13px;
  line-height: 1.45;
}
.warn-retry-btn {
  appearance: none;
  border: 0;
  border-radius: 999px;
  padding: 5px 11px;
  font-size: 12px;
  font-weight: 600;
  background: var(--accent);
  color: #FFFFFF;
  flex-shrink: 0;
}
.ai-summary-inline {
  margin: 12px 0 16px 0;
  border-radius: 12px;
  border: 1px solid var(--ai-border);
  background: var(--ai-bg);
  color: var(--fg);
  overflow: hidden;
  transition: background-color 0.16s ease, border-color 0.16s ease;
}
.ai-summary-inline.is-expanded {
  padding: 12px 14px;
  background: var(--ai-bg-active);
  border-color: var(--ai-border-active);
}
.ai-summary-trigger {
  appearance: none;
  border: 0;
  background: transparent;
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  color: var(--fg);
  font: inherit;
  text-align: left;
}
.ai-summary-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ai-summary-left {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  color: var(--ai-accent);
}
.ai-summary-left svg {
  flex-shrink: 0;
}
.ai-summary-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--fg);
  white-space: nowrap;
}
.ai-summary-inline.is-expanded .ai-summary-title {
  color: var(--ai-accent);
}
.ai-summary-badge {
  font-size: 11px;
  font-weight: 600;
  line-height: 1.2;
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--ai-accent-soft);
  color: var(--ai-accent);
  max-width: 150px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-summary-hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--muted);
  flex-shrink: 0;
  white-space: nowrap;
}
.ai-summary-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.ai-summary-btn {
  appearance: none;
  border: 0;
  border-radius: 999px;
  width: 26px;
  height: 26px;
  padding: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--ai-btn-bg);
  color: var(--fg);
}
.ai-summary-btn.is-danger {
  color: var(--ai-danger);
}
.ai-summary-btn.is-muted {
  color: var(--muted);
}
.ai-summary-placeholder {
  margin-top: 8px;
  font-size: 13px;
  color: var(--muted);
  display: flex;
  align-items: center;
  gap: 2px;
}
.ai-summary-body {
  margin-top: 8px;
  font-size: 14px;
  line-height: 1.65;
  color: var(--fg);
}
.ai-summary-heading {
  margin: 8px 0 4px 0;
  font-weight: 700;
}
.ai-summary-para {
  margin: 5px 0;
}
.ai-summary-heading:first-child,
.ai-summary-para:first-child,
.ai-summary-list:first-child {
  margin-top: 0;
}
.ai-summary-para:last-child,
.ai-summary-list:last-child {
  margin-bottom: 0;
}
.ai-summary-list {
  margin: 4px 0 6px 0;
  padding-left: 18px;
}
.ai-summary-list li {
  margin: 3px 0;
}
.ai-summary-error {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--ai-danger-soft);
  color: var(--ai-danger);
  font-size: 13px;
  line-height: 1.45;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
}
.ai-summary-error-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.ai-summary-pill {
  appearance: none;
  border: 0;
  border-radius: 999px;
  padding: 5px 12px;
  font-size: 12px;
  font-weight: 600;
  background: var(--ai-btn-bg);
  color: var(--fg);
}
.ai-summary-pill.is-accent {
  background: var(--ai-accent-soft);
  color: var(--ai-accent);
}
.ai-summary-cursor {
  display: inline-block;
  width: 6px;
  height: 13px;
  margin-left: 3px;
  vertical-align: text-bottom;
  border-radius: 1px;
  background: var(--ai-accent);
  animation: ai-blink 0.9s steps(1) infinite;
}
@keyframes ai-blink {
  50% { opacity: 0; }
}
.pull-open-footer {
  position: fixed;
  left: 50%;
  bottom: calc(var(--bottom-inset) - 28px);
  z-index: 40;
  display: inline-flex;
  flex-direction: row;
  align-items: center;
  gap: 7px;
  width: auto;
  max-width: calc(100vw - 48px);
  white-space: nowrap;
  margin: 0;
  padding: 6px 13px 6px 8px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--pull-bg);
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.14);
  opacity: 0;
  visibility: hidden;
  pointer-events: none;
  transform: translate(-50%, 14px) scale(0.94);
  transition: opacity 0.16s ease, transform 0.16s ease-out, visibility 0.16s ease, border-color 0.15s ease, background-color 0.15s ease;
}
.pull-open-footer.is-pulling {
  visibility: visible;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}
.pull-open-footer.is-armed {
  border-color: var(--accent);
  background: var(--pull-armed-bg);
}
.pull-open-ring-wrap {
  position: relative;
  width: 22px;
  height: 22px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.pull-open-svg {
  transform: rotate(-90deg);
  display: block;
}
.pull-open-ring-bg {
  stroke: var(--border);
}
.pull-open-ring-fg {
  stroke: var(--accent);
}
.pull-open-icon {
  position: absolute;
  color: var(--muted);
  transition: transform 0.16s ease, color 0.16s ease;
}
.pull-open-footer.is-armed .pull-open-icon {
  color: var(--accent);
  transform: scale(1.1);
}
.pull-open-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--fg);
  line-height: 1;
}
.pull-open-footer.is-armed .pull-open-label {
  color: var(--accent);
}
</style>
</head>
<body data-tr-mode="original">
<div class="status-bar-fade" aria-hidden="true"></div>
<div class="article-meta">$metaHtml</div>
<h1 class="article-title" id="article-title">$safeTitle</h1>
<div class="article-title-tr" id="title-tr"></div>
$ruleHitHtml
$extractWarnHtml
<section class="ai-summary-inline" id="ai-summary-inline" aria-label="AI 摘要"></section>
<article class="article-body" id="content">${processedBody.ifBlank { "<p class=\"empty-hint\">当前内容为空，可切换「全文」或上拉底部打开原文。</p>" }}</article>
$pullOpenFooterHtml
<script>
(function() {
  var bridge = window.RssBridge;

  // Detect & convert iframes, <video> tags, and video links into playable facade cards
  var TRUSTED_EMBED_HOSTS = {
    'player.bilibili.com': 1,
    'www.youtube.com': 1,
    'www.youtube-nocookie.com': 1,
    'youtube.com': 1,
    'player.vimeo.com': 1,
    'v.qq.com': 1,
    'player.youku.com': 1,
    'www.ixigua.com': 1
  };
  function normalizeEmbedSrc(rawUrl) {
    try {
      var u = new URL(rawUrl);
      if (u.searchParams.has('autoplay')) u.searchParams.set('autoplay', '0');
      return u.toString();
    } catch (e) {
      return rawUrl;
    }
  }
  function isUrlLikeText(text) {
    var t = String(text || '').trim();
    return /^https?:\/\//i.test(t) || t.length === 0;
  }
  function parseVideoUrl(rawUrl, fallbackTitle) {
    var u;
    try {
      u = new URL(rawUrl);
    } catch (e) {
      return null;
    }
    if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
    var host = (u.hostname || '').toLowerCase();
    var p = u.pathname || '';
    var titleHint = String(fallbackTitle || '').trim();

    if (host === 'www.bilibili.com' || host === 'bilibili.com' || host === 'm.bilibili.com') {
      var bv = p.match(/\/video\/(BV[0-9A-Za-z]+)/);
      if (bv) {
        var bvid = bv[1];
        var page = u.searchParams.get('p') || '1';
        return {
          platformLabel: 'Bilibili',
          title: titleHint || bvid,
          embedType: 'iframe',
          embedUrl: 'https://player.bilibili.com/player.html?bvid=' + encodeURIComponent(bvid) + '&p=' + encodeURIComponent(page) + '&autoplay=0&isOutside=true',
          sourceUrl: rawUrl
        };
      }
      var av = p.match(/\/video\/av(\d+)/i);
      if (av) {
        var aid = av[1];
        var ap = u.searchParams.get('p') || '1';
        return {
          platformLabel: 'Bilibili',
          title: titleHint || ('av' + aid),
          embedType: 'iframe',
          embedUrl: 'https://player.bilibili.com/player.html?aid=' + encodeURIComponent(aid) + '&p=' + encodeURIComponent(ap) + '&autoplay=0&isOutside=true',
          sourceUrl: rawUrl
        };
      }
    }

    if (host === 'player.bilibili.com') {
      var bid = u.searchParams.get('bvid') || u.searchParams.get('aid') || '';
      return {
        platformLabel: 'Bilibili',
        title: titleHint || (bid ? ('视频 ' + bid) : 'Bilibili 视频'),
        embedType: 'iframe',
        embedUrl: normalizeEmbedSrc(rawUrl),
        sourceUrl: bid.indexOf('BV') === 0 ? ('https://www.bilibili.com/video/' + bid + '/') : rawUrl
      };
    }

    if (host === 'www.youtube.com' || host === 'youtube.com' || host === 'm.youtube.com' || host === 'www.youtube-nocookie.com') {
      var vid = '';
      if (p === '/watch') {
        vid = u.searchParams.get('v') || '';
      } else {
        var ym = p.match(/^\/(?:embed|shorts|live)\/([A-Za-z0-9_-]{6,})/);
        if (ym) vid = ym[1];
      }
      if (vid) {
        return {
          platformLabel: 'YouTube',
          title: titleHint || 'YouTube 视频',
          embedType: 'iframe',
          embedUrl: 'https://www.youtube-nocookie.com/embed/' + encodeURIComponent(vid) + '?rel=0',
          sourceUrl: 'https://www.youtube.com/watch?v=' + encodeURIComponent(vid)
        };
      }
    }

    if (host === 'youtu.be') {
      var yid = p.replace(/^\/+/, '').split('/')[0];
      if (yid && /^[A-Za-z0-9_-]{6,}$/.test(yid)) {
        return {
          platformLabel: 'YouTube',
          title: titleHint || 'YouTube 视频',
          embedType: 'iframe',
          embedUrl: 'https://www.youtube-nocookie.com/embed/' + encodeURIComponent(yid) + '?rel=0',
          sourceUrl: rawUrl
        };
      }
    }

    if (host === 'vimeo.com' || host === 'player.vimeo.com') {
      var vm = p.match(/(?:\/video)?\/(\d{5,})/);
      if (vm) {
        return {
          platformLabel: 'Vimeo',
          title: titleHint || 'Vimeo 视频',
          embedType: 'iframe',
          embedUrl: 'https://player.vimeo.com/video/' + vm[1],
          sourceUrl: 'https://vimeo.com/' + vm[1]
        };
      }
    }

    if (TRUSTED_EMBED_HOSTS[host]) {
      return {
        platformLabel: '内嵌视频',
        title: titleHint || host,
        embedType: 'iframe',
        embedUrl: normalizeEmbedSrc(rawUrl),
        sourceUrl: rawUrl
      };
    }

    if (/\.(?:mp4|webm)$/i.test(p)) {
      var parts = p.split('/');
      var fname = parts[parts.length - 1] || '视频文件';
      try { fname = decodeURIComponent(fname); } catch (e) {}
      return {
        platformLabel: '视频',
        title: titleHint || fname,
        embedType: 'video',
        embedUrl: rawUrl,
        sourceUrl: rawUrl
      };
    }
    return null;
  }

  function mountVideoFacade(facade) {
    var embedUrl = String(facade.getAttribute('data-embed-url') || '').trim();
    if (!/^https?:\/\//i.test(embedUrl)) return;
    var embedType = facade.getAttribute('data-embed-type') === 'video' ? 'video' : 'iframe';
    var title = facade.getAttribute('data-video-title') || '视频';
    var wrap = document.createElement('div');
    wrap.className = 'video-inline-player';
    if (embedType === 'video') {
      var el = document.createElement('video');
      el.src = embedUrl;
      el.controls = true;
      el.playsInline = true;
      el.preload = 'metadata';
      wrap.appendChild(el);
    } else {
      var fr = document.createElement('iframe');
      fr.src = embedUrl;
      fr.title = title;
      fr.allowFullscreen = true;
      fr.setAttribute('allow', 'autoplay; fullscreen; picture-in-picture; encrypted-media');
      fr.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
      wrap.appendChild(fr);
    }
    if (facade.parentNode) facade.parentNode.replaceChild(wrap, facade);
  }

  function createVideoFacade(info) {
    var wrap = document.createElement('div');
    wrap.className = 'video-facade';
    wrap.setAttribute('data-embed-type', info.embedType || 'iframe');
    wrap.setAttribute('data-embed-url', info.embedUrl || '');
    wrap.setAttribute('data-video-title', info.title || info.platformLabel || '视频');

    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'video-facade-btn';
    btn.setAttribute('aria-label', '点击播放 ' + (info.title || info.platformLabel || '视频'));

    var play = document.createElement('span');
    play.className = 'video-facade-play';
    play.setAttribute('aria-hidden', 'true');
    btn.appendChild(play);

    var meta = document.createElement('span');
    meta.className = 'video-facade-meta';

    var badge = document.createElement('span');
    badge.className = 'video-facade-badge';
    badge.textContent = info.platformLabel || '视频';
    meta.appendChild(badge);

    var title = document.createElement('span');
    title.className = 'video-facade-title';
    title.textContent = info.title || info.platformLabel || '视频';
    meta.appendChild(title);

    var hint = document.createElement('span');
    hint.className = 'video-facade-hint';
    hint.textContent = '点击加载播放器';
    meta.appendChild(hint);

    btn.appendChild(meta);
    btn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      mountVideoFacade(wrap);
    });
    wrap.appendChild(btn);
    return wrap;
  }

  var seenEmbedUrls = {};
  function registerVideo(info) {
    if (!info || !info.embedUrl || seenEmbedUrls[info.embedUrl]) return false;
    seenEmbedUrls[info.embedUrl] = 1;
    return true;
  }

  var iframes = Array.prototype.slice.call(document.querySelectorAll('#content iframe'));
  iframes.forEach(function(frame) {
    var src = frame.getAttribute('src') || '';
    var parsed = parseVideoUrl(src, frame.getAttribute('title') || '');
    if (!parsed) return;
    if (registerVideo(parsed)) {
      if (frame.parentNode) frame.parentNode.replaceChild(createVideoFacade(parsed), frame);
    } else if (frame.parentNode) {
      frame.parentNode.removeChild(frame);
    }
  });

  var videos = Array.prototype.slice.call(document.querySelectorAll('#content video'));
  videos.forEach(function(v) {
    var sourceEl = v.querySelector('source');
    var src = v.getAttribute('src') || (sourceEl ? sourceEl.getAttribute('src') : '');
    if (!src) return;
    var parsed = parseVideoUrl(src) || {
      platformLabel: '视频',
      title: '内嵌视频',
      embedType: 'video',
      embedUrl: src,
      sourceUrl: src
    };
    if (registerVideo(parsed) && v.parentNode) {
      v.parentNode.replaceChild(createVideoFacade(parsed), v);
    }
  });

  var links = Array.prototype.slice.call(document.querySelectorAll('#content a[href]'));
  links.forEach(function(a) {
    if (a.closest('.video-inline-player, .video-facade')) return;
    var href = a.getAttribute('href') || '';
    var linkText = (a.textContent || '').trim();
    var labelHint = isUrlLikeText(linkText) ? '' : linkText;
    var parsed = parseVideoUrl(href, labelHint);
    if (!parsed || !registerVideo(parsed)) return;
    var player = createVideoFacade(parsed);
    var parent = a.parentElement;
    var parentText = (parent && parent.textContent ? parent.textContent : '').trim();
    var blockTags = { P: 1, DIV: 1, LI: 1, BLOCKQUOTE: 1 };
    var isStandaloneInBlock = Boolean(parent && blockTags[parent.tagName] && parentText === linkText);
    if (isStandaloneInBlock && parent.parentNode) {
      parent.parentNode.replaceChild(player, parent);
    } else if (isUrlLikeText(linkText) && a.parentNode) {
      a.parentNode.replaceChild(player, a);
    } else {
      var container = a.closest('p, li, blockquote, div') || a;
      if (container.parentNode) {
        container.parentNode.insertBefore(player, container.nextSibling);
      }
    }
  });

  var imgs = Array.prototype.slice.call(document.querySelectorAll('#content img')).filter(function(im) {
    return !im.closest('.video-inline-player, .video-facade');
  });
  imgs.forEach(function(img, idx) {
    img.setAttribute('decoding', 'async');
    if (idx >= 2) img.setAttribute('loading', 'lazy');
    var directSrc = img.getAttribute('src') || '';
    if (directSrc && directSrc.indexOf('data:') !== 0) {
      img.removeAttribute('srcset');
      img.removeAttribute('sizes');
    }
    var proxyUrl = img.getAttribute('data-proxy-src') || img.getAttribute('data-proxy') || img.getAttribute('data-fallback');
    var host = img.getAttribute('data-img-host') || img.getAttribute('data-host') || '';
    img.addEventListener('error', function() {
      if (proxyUrl && img.getAttribute('data-retried') !== '1') {
        img.setAttribute('data-retried', '1');
        img.removeAttribute('srcset');
        img.removeAttribute('sizes');
        img.src = proxyUrl;
        if (bridge && host) {
          try { bridge.onImageFallback(host); } catch (e) {}
        }
      }
    });
    img.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var urls = imgs.map(function(i) { return i.currentSrc || i.src || ''; });
      if (bridge) {
        try { bridge.onImageClick(JSON.stringify(urls), idx); } catch (e) {}
      }
    });
  });

  // Annotate translatable leaf blocks for the in-app translation bridge
  var MEDIA_TAGS = { IMG: 1, PICTURE: 1, VIDEO: 1, IFRAME: 1, FIGURE: 1, AUDIO: 1 };
  var PURE_SYMBOL = /^[\d\s.,:%$€¥£+\-*/=<>()[\]{}|\\/_~!?@#&^'"`·—–…]+$/;
  var PURE_URL = /^https?:\/\/\S+$/i;
  var candidates = document.querySelectorAll('#content p, #content h1, #content h2, #content h3, #content h4, #content h5, #content h6, #content li, #content blockquote, #content figcaption, #content td, #content th');
  var blocks = [];
  var bIdx = 0;
  for (var i = 0; i < candidates.length; i++) {
    var el = candidates[i];
    if (el.closest('pre, code, script, style, svg, .video-inline-player, .video-facade')) continue;
    if (el.querySelector('p, h1, h2, h3, h4, h5, h6, li, blockquote, table, pre, .video-inline-player, .video-facade')) continue;
    var text = (el.textContent || '').replace(/\s+/g, ' ').trim();
    if (text.length < 4 || PURE_URL.test(text) || PURE_SYMBOL.test(text)) continue;
    var id = 'b' + (bIdx++);
    el.setAttribute('data-tr-id', id);
    blocks.push({ id: id, text: text.slice(0, 4000) });
  }
  if (bridge) {
    try { bridge.onBlocksReady(JSON.stringify(blocks)); } catch (e) {}
  }

  function applyTitleNode(titleTr) {
    var titleEl = document.getElementById('article-title');
    var titleTrEl = document.getElementById('title-tr');
    if (!titleTrEl) return;
    if (titleTr) {
      titleTrEl.textContent = titleTr;
      titleTrEl.setAttribute('data-has', '1');
      if (titleEl) titleEl.setAttribute('data-tr-hide', '1');
    } else {
      titleTrEl.textContent = '';
      titleTrEl.removeAttribute('data-has');
      if (titleEl) titleEl.removeAttribute('data-tr-hide');
    }
  }

  function applyBlockNode(node, tr) {
    if (!tr) {
      node.removeAttribute('data-tr-has');
      var oldTr = node.querySelector(':scope > .tr-text');
      if (oldTr) oldTr.remove();
      return;
    }
    node.setAttribute('data-tr-has', '1');
    var origWrap = node.querySelector(':scope > .tr-orig');
    if (!origWrap) {
      origWrap = document.createElement('span');
      origWrap.className = 'tr-orig';
      var toMove = [];
      for (var k = 0; k < node.childNodes.length; k++) {
        var ch = node.childNodes[k];
        if (ch.nodeType === 1 && (MEDIA_TAGS[ch.tagName] || ch.classList.contains('tr-text'))) continue;
        toMove.push(ch);
      }
      if (toMove.length > 0) {
        node.insertBefore(origWrap, toMove[0]);
        for (var m = 0; m < toMove.length; m++) origWrap.appendChild(toMove[m]);
      } else {
        node.appendChild(origWrap);
      }
    }
    var trEl = node.querySelector(':scope > .tr-text');
    if (!trEl) {
      trEl = document.createElement('span');
      trEl.className = 'tr-text';
      node.appendChild(trEl);
    }
    trEl.textContent = tr;
  }

  window.__applyTranslationTitle = function(titleTr, mode) {
    if (mode) document.body.setAttribute('data-tr-mode', mode);
    applyTitleNode(titleTr);
  };

  window.__applyTranslationBlock = function(id, tr, mode) {
    if (mode) document.body.setAttribute('data-tr-mode', mode);
    var safe = String(id || '').replace(/[^a-zA-Z0-9_-]/g, '');
    if (!safe) return;
    var node = document.querySelector('[data-tr-id="' + safe + '"]');
    if (node) applyBlockNode(node, tr);
  };

  window.__applyTranslation = function(titleTr, blocksMap, mode) {
    document.body.setAttribute('data-tr-mode', mode || 'original');
    applyTitleNode(titleTr);
    var map = blocksMap || {};
    var nodes = document.querySelectorAll('[data-tr-id]');
    for (var j = 0; j < nodes.length; j++) {
      var node = nodes[j];
      var tid = node.getAttribute('data-tr-id');
      applyBlockNode(node, tid ? map[tid] : null);
    }
  };

  window.__scrollByViewport = function(down) {
    var step = Math.round(window.innerHeight * 0.8);
    window.scrollBy({ top: down ? step : -step, behavior: 'smooth' });
  };

  // Emit bridge.onScroll ONLY when atBottom actually flips (avoids 60-120Hz JNI chatter; native scroll handles chrome hiding)
  var lastAtBottom = null;
  var ticking = false;
  function report() {
    ticking = false;
    var y = window.scrollY || document.documentElement.scrollTop || 0;
    var docEl = document.documentElement;
    var bodyEl = document.body;
    var scrollH = Math.max(docEl ? (docEl.scrollHeight || 0) : 0, bodyEl ? (bodyEl.scrollHeight || 0) : 0);
    var vh = window.innerHeight || (docEl ? docEl.clientHeight : 0) || 1;
    var maxScroll = Math.max(0, scrollH - vh);
    var atBottom = maxScroll <= 24 || (y + vh) >= (scrollH - 64);
    if (atBottom !== lastAtBottom) {
      lastAtBottom = atBottom;
      if (bridge) {
        try { bridge.onScroll(0, false, atBottom); } catch (e) {}
      }
    }
  }
  function scheduleReport() {
    if (!ticking) {
      ticking = true;
      window.requestAnimationFrame(report);
    }
  }
  window.addEventListener('scroll', scheduleReport, { passive: true });
  window.addEventListener('load', scheduleReport, { passive: true });
  window.addEventListener('resize', scheduleReport, { passive: true });
  if (typeof ResizeObserver !== 'undefined' && document.body) {
    try {
      new ResizeObserver(scheduleReport).observe(document.body);
    } catch (e) {}
  }
  setTimeout(scheduleReport, 180);

  // Inline retry button on extraction failure banner
  var retryBtn = document.getElementById('warn-retry-btn');
  if (retryBtn) {
    retryBtn.addEventListener('click', function() {
      if (bridge && typeof bridge.onRetryExtract === 'function') {
        try { bridge.onRetryExtract(); } catch (e) {}
      }
    });
  }

  // Inoreader-style compact pull-up indicator at bottom of article to open original page
  var pullFooter = document.getElementById('pull-open-footer');
  var pullLabel = document.getElementById('pull-open-label');
  var pullRing = document.getElementById('pull-open-ring');
  var RING_C = 59.69;
  var pullStartY = 0;
  var pullStartX = 0;
  var pullEligible = false;
  var pullArmed = false;
  function resetPullFooter() {
    pullArmed = false;
    if (pullFooter) {
      pullFooter.classList.remove('is-pulling');
      pullFooter.classList.remove('is-armed');
      pullFooter.style.opacity = '';
      pullFooter.style.transform = '';
    }
    if (pullRing) pullRing.style.strokeDashoffset = String(RING_C);
    if (pullLabel) pullLabel.textContent = '上拉打开原文';
  }
  function isNearBottom(slackPx) {
    var y = window.scrollY || document.documentElement.scrollTop || 0;
    var docEl = document.documentElement;
    var bodyEl = document.body;
    var scrollH = Math.max(docEl ? (docEl.scrollHeight || 0) : 0, bodyEl ? (bodyEl.scrollHeight || 0) : 0);
    var vh = window.innerHeight || (docEl ? docEl.clientHeight : 0) || 1;
    var maxScroll = Math.max(0, scrollH - vh);
    return maxScroll <= slackPx || (y + vh) >= (scrollH - slackPx);
  }
  if (pullFooter) {
    document.addEventListener('touchstart', function(ev) {
      if (!ev.touches || ev.touches.length !== 1) {
        pullEligible = false;
        return;
      }
      pullStartY = ev.touches[0].clientY;
      pullStartX = ev.touches[0].clientX;
      pullEligible = isNearBottom(16);
    }, { passive: true });
    document.addEventListener('touchmove', function(ev) {
      if (!pullEligible || !ev.touches || ev.touches.length !== 1) return;
      var t = ev.touches[0];
      var dy = pullStartY - t.clientY;
      var dx = Math.abs(t.clientX - pullStartX);
      if (dx > 20 && dx > dy) {
        pullEligible = false;
        resetPullFooter();
        return;
      }
      if (dy > 8 && isNearBottom(24)) {
        var p = Math.min(1, (dy - 8) / 80);
        pullFooter.classList.add('is-pulling');
        pullFooter.style.opacity = String(Math.min(1, 0.25 + p * 0.75));
        var ty = Math.round((1 - p) * 12 - p * 4);
        var sc = (0.94 + p * 0.06).toFixed(3);
        pullFooter.style.transform = 'translate(-50%, ' + ty + 'px) scale(' + sc + ')';
        if (pullRing) pullRing.style.strokeDashoffset = (RING_C * (1 - p)).toFixed(2);
        if (p >= 1 && !pullArmed) {
          pullArmed = true;
          pullFooter.classList.add('is-armed');
          if (pullLabel) pullLabel.textContent = '松开打开原文';
          if (bridge && typeof bridge.onPullOpenHaptic === 'function') {
            try { bridge.onPullOpenHaptic(); } catch (e) {}
          }
        } else if (p < 1 && pullArmed) {
          pullArmed = false;
          pullFooter.classList.remove('is-armed');
          if (pullLabel) pullLabel.textContent = '上拉打开原文';
        }
      } else if (dy <= 8) {
        resetPullFooter();
      }
    }, { passive: true });
    function finishPull() {
      var wasArmed = pullArmed;
      pullEligible = false;
      resetPullFooter();
      if (wasArmed && bridge && typeof bridge.onPullOpenOriginal === 'function') {
        try { bridge.onPullOpenOriginal(); } catch (e) {}
      }
    }
    function cancelPull() {
      pullEligible = false;
      resetPullFooter();
    }
    document.addEventListener('touchend', finishPull, { passive: true });
    document.addEventListener('touchcancel', cancelPull, { passive: true });
  }

  // Inline Folo-style AI summary card (DOM-only rendering, zero innerHTML)
  var summaryRoot = document.getElementById('ai-summary-inline');
  var lastSummarySig = '';
  var SVG_NS = 'http://www.w3.org/2000/svg';
  function makeSvgIcon(name, size) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    function add(tag, attrs) {
      var n = document.createElementNS(SVG_NS, tag);
      for (var k in attrs) {
        if (Object.prototype.hasOwnProperty.call(attrs, k)) n.setAttribute(k, attrs[k]);
      }
      svg.appendChild(n);
    }
    if (name === 'sparkles') {
      add('path', { d: 'm12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z' });
    } else if (name === 'chevron-down') {
      add('path', { d: 'm6 9 6 6 6-6' });
    } else if (name === 'chevron-up') {
      add('path', { d: 'm18 15-6-6-6 6' });
    } else if (name === 'x') {
      add('path', { d: 'M18 6 6 18' });
      add('path', { d: 'm6 6 12 12' });
    } else if (name === 'copy') {
      add('rect', { width: '14', height: '14', x: '8', y: '8', rx: '2', ry: '2' });
      add('path', { d: 'M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2' });
    } else if (name === 'refresh-cw') {
      add('path', { d: 'M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8' });
      add('path', { d: 'M21 3v5h-5' });
      add('path', { d: 'M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16' });
      add('path', { d: 'M8 16H3v5' });
    }
    return svg;
  }
  function emitSummaryAction(action) {
    if (bridge && typeof bridge.onSummaryAction === 'function') {
      try { bridge.onSummaryAction(action); } catch (e) {}
    }
  }
  function appendBoldText(parent, raw) {
    var s = String(raw || '');
    var idx = 0;
    while (idx < s.length) {
      var st = s.indexOf('**', idx);
      if (st === -1) {
        parent.appendChild(document.createTextNode(s.slice(idx)));
        break;
      }
      var en = s.indexOf('**', st + 2);
      if (en === -1) {
        parent.appendChild(document.createTextNode(s.slice(idx)));
        break;
      }
      if (st > idx) parent.appendChild(document.createTextNode(s.slice(idx, st)));
      var strong = document.createElement('strong');
      strong.textContent = s.slice(st + 2, en);
      parent.appendChild(strong);
      idx = en + 2;
    }
  }
  function renderSummaryMarkdown(container, markdown) {
    var lines = String(markdown || '').split(/\r?\n/);
    var bullets = [];
    function flushBullets() {
      if (!bullets.length) return;
      var ul = document.createElement('ul');
      ul.className = 'ai-summary-list';
      for (var bi = 0; bi < bullets.length; bi++) {
        var li = document.createElement('li');
        appendBoldText(li, bullets[bi]);
        ul.appendChild(li);
      }
      container.appendChild(ul);
      bullets = [];
    }
    for (var li = 0; li < lines.length; li++) {
      var line = lines[li].trim();
      if (!line) {
        flushBullets();
        continue;
      }
      var bm = line.match(/^[-*•]\s+(.+)/);
      if (bm) {
        bullets.push(bm[1]);
        continue;
      }
      flushBullets();
      if (line.charAt(0) === '#') {
        var h = document.createElement('p');
        h.className = 'ai-summary-heading';
        appendBoldText(h, line.replace(/^#{1,6}\s*/, ''));
        container.appendChild(h);
      } else {
        var p = document.createElement('p');
        p.className = 'ai-summary-para';
        appendBoldText(p, line);
        container.appendChild(p);
      }
    }
    flushBullets();
  }
  function makeSummaryIconBtn(iconName, label, cls, action) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'ai-summary-btn' + (cls ? ' ' + cls : '');
    btn.setAttribute('aria-label', label);
    btn.appendChild(makeSvgIcon(iconName, 13));
    btn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      emitSummaryAction(action);
    });
    return btn;
  }
  window.__applySummaryState = function(state) {
    if (!summaryRoot) return;
    var s = state || {};
    var text = String(s.text || '');
    var model = String(s.model || '');
    var loading = Boolean(s.loading);
    var expanded = Boolean(s.expanded);
    var err = s.error ? String(s.error) : '';
    var hasText = text.length > 0;
    var sig = [expanded ? '1' : '0', loading ? '1' : '0', hasText ? '1' : '0', model, err].join('|');

    if (sig !== lastSummarySig) {
      lastSummarySig = sig;
      while (summaryRoot.firstChild) summaryRoot.removeChild(summaryRoot.firstChild);
      if (!expanded) {
        summaryRoot.classList.remove('is-expanded');
        var trigger = document.createElement('button');
        trigger.type = 'button';
        trigger.className = 'ai-summary-trigger';
        trigger.setAttribute('aria-expanded', 'false');
        var left = document.createElement('span');
        left.className = 'ai-summary-left';
        left.appendChild(makeSvgIcon('sparkles', 15));
        var title = document.createElement('span');
        title.className = 'ai-summary-title';
        title.textContent = 'AI 摘要';
        left.appendChild(title);
        var hint = document.createElement('span');
        hint.className = 'ai-summary-hint';
        var hintText = document.createElement('span');
        hintText.textContent = loading ? '生成中…' : (hasText ? '点击展开' : '点击生成');
        hint.appendChild(hintText);
        hint.appendChild(makeSvgIcon('chevron-down', 14));
        trigger.appendChild(left);
        trigger.appendChild(hint);
        trigger.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          emitSummaryAction('expand');
        });
        summaryRoot.appendChild(trigger);
      } else {
        summaryRoot.classList.add('is-expanded');
        var head = document.createElement('div');
        head.className = 'ai-summary-head';
        var hLeft = document.createElement('div');
        hLeft.className = 'ai-summary-left';
        hLeft.appendChild(makeSvgIcon('sparkles', 15));
        var hTitle = document.createElement('span');
        hTitle.className = 'ai-summary-title';
        hTitle.textContent = 'AI 摘要';
        hLeft.appendChild(hTitle);
        if (loading) {
          var lb = document.createElement('span');
          lb.className = 'ai-summary-badge';
          lb.textContent = '生成中…';
          hLeft.appendChild(lb);
        } else if (model) {
          var mb = document.createElement('span');
          mb.className = 'ai-summary-badge';
          mb.textContent = model;
          hLeft.appendChild(mb);
        }
        var actions = document.createElement('div');
        actions.className = 'ai-summary-actions';
        if (loading) {
          actions.appendChild(makeSummaryIconBtn('x', '停止生成', 'is-danger', 'stop'));
        } else if (hasText) {
          actions.appendChild(makeSummaryIconBtn('copy', '复制摘要', '', 'copy'));
          actions.appendChild(makeSummaryIconBtn('refresh-cw', '重新生成摘要', '', 'retry'));
        }
        actions.appendChild(makeSummaryIconBtn('chevron-up', '收起摘要', 'is-muted', 'collapse'));
        head.appendChild(hLeft);
        head.appendChild(actions);
        summaryRoot.appendChild(head);

        if (err) {
          var errBox = document.createElement('div');
          errBox.className = 'ai-summary-error';
          var errMsg = document.createElement('span');
          errMsg.textContent = err;
          errBox.appendChild(errMsg);
          if (!loading) {
            var errBtns = document.createElement('div');
            errBtns.className = 'ai-summary-error-actions';
            if (err.indexOf('尚未配置') !== -1) {
              var cfgBtn = document.createElement('button');
              cfgBtn.type = 'button';
              cfgBtn.className = 'ai-summary-pill is-accent';
              cfgBtn.textContent = '前往配置 AI';
              cfgBtn.addEventListener('click', function(ev) {
                ev.preventDefault();
                ev.stopPropagation();
                emitSummaryAction('settings');
              });
              errBtns.appendChild(cfgBtn);
            }
            var retryBtn2 = document.createElement('button');
            retryBtn2.type = 'button';
            retryBtn2.className = 'ai-summary-pill';
            retryBtn2.textContent = '重试';
            retryBtn2.addEventListener('click', function(ev) {
              ev.preventDefault();
              ev.stopPropagation();
              emitSummaryAction('retry');
            });
            errBtns.appendChild(retryBtn2);
            errBox.appendChild(errBtns);
          }
          summaryRoot.appendChild(errBox);
        }

        var bodyWrap = document.createElement('div');
        bodyWrap.setAttribute('data-role', 'summary-body');
        summaryRoot.appendChild(bodyWrap);
      }
    }

    if (expanded) {
      var bodyEl = summaryRoot.querySelector('[data-role="summary-body"]');
      if (bodyEl) {
        while (bodyEl.firstChild) bodyEl.removeChild(bodyEl.firstChild);
        if (loading && !hasText && !err) {
          var ph = document.createElement('div');
          ph.className = 'ai-summary-placeholder';
          var phText = document.createElement('span');
          phText.textContent = '正在生成摘要…';
          ph.appendChild(phText);
          var phCur = document.createElement('span');
          phCur.className = 'ai-summary-cursor';
          phCur.setAttribute('aria-hidden', 'true');
          ph.appendChild(phCur);
          bodyEl.appendChild(ph);
        } else if (hasText) {
          var md = document.createElement('div');
          md.className = 'ai-summary-body';
          renderSummaryMarkdown(md, text);
          if (loading) {
            var cur = document.createElement('span');
            cur.className = 'ai-summary-cursor';
            cur.setAttribute('aria-hidden', 'true');
            md.appendChild(cur);
          }
          bodyEl.appendChild(md);
        }
      }
    }
  };
  window.__applySummaryState({ text: '', model: '', loading: false, expanded: false, error: null });

  // Horizontal swipe navigation between articles, ignoring edges and scrollable blocks.
  var swStartX = 0, swStartY = 0, swStartTime = 0, swActive = false;
  function isInHorizontalScroller(target) {
    var el = target;
    while (el && el !== document.body && el !== document.documentElement) {
      var tag = el.tagName;
      if (tag === 'PRE' || tag === 'TABLE' || tag === 'IFRAME' || tag === 'VIDEO' || tag === 'CODE') {
        return true;
      }
      if (el.classList && (el.classList.contains('video-inline-player') || el.classList.contains('video-facade'))) return true;
      if (el.scrollWidth && el.clientWidth && el.scrollWidth > el.clientWidth + 4) {
        var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
        if (cs && (cs.overflowX === 'auto' || cs.overflowX === 'scroll')) return true;
      }
      el = el.parentNode;
    }
    return false;
  }
  document.addEventListener('touchstart', function(ev) {
    if (!ev.touches || ev.touches.length !== 1) {
      swActive = false;
      return;
    }
    var t = ev.touches[0];
    var vw = window.innerWidth || document.documentElement.clientWidth || 360;
    if (t.clientX < 28 || t.clientX > vw - 28 || isInHorizontalScroller(ev.target)) {
      swActive = false;
      return;
    }
    swStartX = t.clientX;
    swStartY = t.clientY;
    swStartTime = Date.now();
    swActive = true;
  }, { passive: true });
  document.addEventListener('touchmove', function(ev) {
    if (swActive && ev.touches && ev.touches.length !== 1) {
      swActive = false;
    }
  }, { passive: true });
  document.addEventListener('touchend', function(ev) {
    if (!swActive || !ev.changedTouches || ev.changedTouches.length !== 1) return;
    swActive = false;
    var t = ev.changedTouches[0];
    var dx = t.clientX - swStartX;
    var dy = t.clientY - swStartY;
    var dt = Date.now() - swStartTime;
    if (Math.abs(dx) >= 84 && Math.abs(dx) > Math.abs(dy) * 1.8 && dt < 650) {
      if (bridge && typeof bridge.onHorizontalSwipe === 'function') {
        try { bridge.onHorizontalSwipe(dx > 0 ? -1 : 1); } catch (e) {}
      }
    }
  }, { passive: true });
})();
</script>
</body>
</html>"""
    }

    fun buildStyleUpdateJs(
        isDark: Boolean,
        fontSizeSp: Int = 16,
        lineHeight: Float = 1.75f,
        topInsetDp: Int? = null,
        bottomInsetDp: Int? = null,
        statusFadeDp: Int? = null,
    ): String {
        val bg = if (isDark) "#000000" else "#FFFFFF"
        val fg = if (isDark) "#F2F2F7" else "#1C1C1E"
        val trFg = if (isDark) "#D1D1D6" else "#3A3A3C"
        val muted = if (isDark) "#98989D" else "#6E6E73"
        val accent = if (isDark) "#FF9F0A" else "#E67700"
        val quoteBg = if (isDark) "#1C1C1E" else "#F2F2F7"
        val border = if (isDark) "#2C2C2E" else "#E5E5EA"
        val codeBg = if (isDark) "#1C1C1E" else "#F5F5F7"
        val pullBg = if (isDark) "rgba(28,28,30,0.94)" else "rgba(255,255,255,0.96)"
        val pullArmedBg = if (isDark) "rgba(44,32,12,0.96)" else "rgba(255,247,237,0.98)"
        val statusFadeStart = if (isDark) "rgba(0,0,0,0.88)" else "rgba(255,255,255,0.88)"
        val statusFadeMid = if (isDark) "rgba(0,0,0,0.42)" else "rgba(255,255,255,0.42)"
        val statusFadeEnd = if (isDark) "rgba(0,0,0,0)" else "rgba(255,255,255,0)"
        val aiBg = if (isDark) "#161618" else "#F6F6F9"
        val aiBgActive = if (isDark) "rgba(191,90,242,0.09)" else "rgba(175,82,222,0.055)"
        val aiBorder = if (isDark) "rgba(255,255,255,0.12)" else "rgba(60,60,67,0.14)"
        val aiBorderActive = if (isDark) "rgba(191,90,242,0.30)" else "rgba(175,82,222,0.24)"
        val aiAccent = if (isDark) "#BF5AF2" else "#AF52DE"
        val aiAccentSoft = if (isDark) "rgba(191,90,242,0.20)" else "rgba(175,82,222,0.12)"
        val aiBtnBg = if (isDark) "rgba(255,255,255,0.10)" else "rgba(120,120,128,0.14)"
        val aiDanger = if (isDark) "#FF453A" else "#FF3B30"
        val aiDangerSoft = if (isDark) "rgba(255,69,58,0.20)" else "rgba(255,59,48,0.12)"
        val insetJs = buildString {
            if (topInsetDp != null) append("r.setProperty('--top-inset','${topInsetDp}px');")
            if (bottomInsetDp != null) append("r.setProperty('--bottom-inset','${bottomInsetDp}px');")
            if (statusFadeDp != null) append("r.setProperty('--status-fade','${statusFadeDp}px');")
        }
        return "(function(){var r=document.documentElement.style;" +
            "r.setProperty('--bg','$bg');" +
            "r.setProperty('--fg','$fg');" +
            "r.setProperty('--tr-fg','$trFg');" +
            "r.setProperty('--muted','$muted');" +
            "r.setProperty('--accent','$accent');" +
            "r.setProperty('--quote-bg','$quoteBg');" +
            "r.setProperty('--border','$border');" +
            "r.setProperty('--code-bg','$codeBg');" +
            "r.setProperty('--pull-bg','$pullBg');" +
            "r.setProperty('--pull-armed-bg','$pullArmedBg');" +
            "r.setProperty('--status-fade-start','$statusFadeStart');" +
            "r.setProperty('--status-fade-mid','$statusFadeMid');" +
            "r.setProperty('--status-fade-end','$statusFadeEnd');" +
            "r.setProperty('--ai-bg','$aiBg');" +
            "r.setProperty('--ai-bg-active','$aiBgActive');" +
            "r.setProperty('--ai-border','$aiBorder');" +
            "r.setProperty('--ai-border-active','$aiBorderActive');" +
            "r.setProperty('--ai-accent','$aiAccent');" +
            "r.setProperty('--ai-accent-soft','$aiAccentSoft');" +
            "r.setProperty('--ai-btn-bg','$aiBtnBg');" +
            "r.setProperty('--ai-danger','$aiDanger');" +
            "r.setProperty('--ai-danger-soft','$aiDangerSoft');" +
            insetJs +
            "r.setProperty('--fs','${fontSizeSp}px');" +
            "r.setProperty('--lh','$lineHeight');" +
            "})();"
    }
}
