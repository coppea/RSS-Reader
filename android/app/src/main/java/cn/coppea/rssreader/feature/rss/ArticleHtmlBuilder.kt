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
        val aiAccent = if (isDark) "#BF5AF2" else "#AF52DE"
        val aiAccentSoft = if (isDark) "rgba(191,90,242,0.22)" else "rgba(175,82,222,0.12)"
        val aiBorder = if (isDark) "rgba(191,90,242,0.36)" else "rgba(175,82,222,0.30)"
        val aiBorderActive = if (isDark) "rgba(191,90,242,0.62)" else "rgba(175,82,222,0.55)"
        val aiBg = if (isDark) "rgba(191,90,242,0.08)" else "rgba(175,82,222,0.05)"
        val aiBgActive = if (isDark) "rgba(191,90,242,0.13)" else "rgba(175,82,222,0.08)"
        val aiBtnBg = if (isDark) "rgba(120,120,128,0.32)" else "rgba(120,120,128,0.14)"
        val aiDanger = if (isDark) "#FF453A" else "#D70015"
        val aiDangerSoft = if (isDark) "rgba(255,69,58,0.18)" else "rgba(215,0,21,0.08)"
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

        val extractWarnHtml = if (showExtractWarn && entry.extractionStatus == "failed" && !entry.extractionError.isNullOrBlank()) {
            "<div class=\"warn-note\"><span>原文抓取失败：${escapeHtml(entry.extractionError)}（当前显示 Feed 内容，可上拉底部打开原文）</span><button type=\"button\" class=\"warn-retry-btn\" id=\"warn-retry-btn\">重试抓取</button></div>"
        } else {
            ""
        }

        val pullRefreshTopHtml = if (entry.url.isNotBlank()) {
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
  --top-inset: ${topInsetDp}px;
  --bottom-inset: ${bottomInsetDp}px;
  --fs: ${fontSizeSp}px;
  --lh: $lineHeight;
  --ai-accent: $aiAccent;
  --ai-accent-soft: $aiAccentSoft;
  --ai-border: $aiBorder;
  --ai-border-active: $aiBorderActive;
  --ai-bg: $aiBg;
  --ai-bg-active: $aiBgActive;
  --ai-btn-bg: $aiBtnBg;
  --ai-danger: $aiDanger;
  --ai-danger-soft: $aiDangerSoft;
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
.article-body del.rs-tail-mark {
  color: var(--muted);
  text-decoration: line-through;
  text-decoration-thickness: 1.5px;
}
.video-embed {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 9;
  margin: 14px 0;
  border-radius: 12px;
  overflow: hidden;
  background: var(--quote-bg);
  border: 1px solid var(--border);
}
.video-embed.is-ready {
  background: #000000;
  border-color: transparent;
}
.video-embed iframe,
.video-embed video {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  border: 0;
  background: #000000;
  border-radius: 0;
}
.video-embed-placeholder {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 12px;
  color: var(--muted);
  font-size: 13px;
  text-align: center;
  pointer-events: none;
}
.video-embed.is-ready .video-embed-placeholder { display: none; }
.video-embed.is-failed .video-embed-placeholder { pointer-events: auto; }
.video-embed-spinner {
  width: 26px;
  height: 26px;
  border-radius: 999px;
  border: 2px solid var(--border);
  border-top-color: var(--accent);
  animation: video-embed-spin 0.9s linear infinite;
}
@keyframes video-embed-spin {
  to { transform: rotate(360deg); }
}
.video-embed-failed-text {
  color: var(--muted);
  font-size: 13px;
}
.video-fallback-link {
  color: var(--accent);
  font-size: 14px;
  font-weight: 600;
  text-decoration: none;
  padding: 6px 12px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--bg);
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
  min-height: 48px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px;
  color: var(--fg);
  font: inherit;
  text-align: left;
  cursor: pointer;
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
.ai-summary-left svg { flex-shrink: 0; }
.ai-summary-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--fg);
  white-space: nowrap;
}
.ai-summary-inline.is-expanded .ai-summary-title { color: var(--ai-accent); }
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
  gap: 4px;
  flex-shrink: 0;
}
.ai-summary-btn {
  appearance: none;
  border: 0;
  border-radius: 999px;
  width: 40px;
  height: 40px;
  padding: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--ai-btn-bg);
  color: var(--fg);
  cursor: pointer;
}
.ai-summary-btn.is-danger { color: var(--ai-danger); }
.ai-summary-btn.is-muted { color: var(--muted); }
.ai-summary-body {
  margin-top: 8px;
  font-size: 0.94em;
  line-height: 1.68;
  color: var(--fg);
}
.ai-summary-body p { margin: 6px 0; }
.ai-summary-body h1, .ai-summary-body h2, .ai-summary-body h3,
.ai-summary-body h4, .ai-summary-body h5, .ai-summary-body h6 {
  margin: 10px 0 4px 0;
  font-size: 1.02em;
  line-height: 1.4;
  font-weight: 700;
}
.ai-summary-body ul, .ai-summary-body ol {
  margin: 6px 0;
  padding-left: 20px;
}
.ai-summary-body li { margin: 3px 0; }
.ai-summary-body blockquote {
  margin: 8px 0;
  padding: 6px 12px;
  border-left: 3px solid var(--ai-accent);
  background: var(--ai-accent-soft);
  border-radius: 0 8px 8px 0;
}
.ai-summary-body pre {
  margin: 8px 0;
  background: var(--code-bg);
  padding: 10px 12px;
  border-radius: 8px;
  overflow-x: auto;
  font-size: 0.9em;
  line-height: 1.5;
  border: 1px solid var(--border);
}
.ai-summary-body code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.92em;
  background: var(--code-bg);
  padding: 1px 5px;
  border-radius: 5px;
}
.ai-summary-body pre code { background: transparent; padding: 0; }
.ai-summary-body a {
  color: var(--ai-accent);
  text-decoration: none;
  border-bottom: 1px solid var(--ai-border);
}
.ai-summary-body hr {
  border: none;
  border-top: 1px solid var(--border);
  margin: 12px 0;
}
.ai-summary-body > :first-child { margin-top: 0; }
.ai-summary-body > :last-child { margin-bottom: 0; }
.ai-summary-placeholder {
  margin-top: 8px;
  font-size: 13px;
  color: var(--muted);
  display: flex;
  align-items: center;
  gap: 2px;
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
  min-height: 36px;
  padding: 7px 14px;
  font-size: 13px;
  font-weight: 600;
  background: var(--ai-btn-bg);
  color: var(--fg);
  cursor: pointer;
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
.pull-refresh-top {
  position: fixed;
  left: 50%;
  top: calc(var(--top-inset) + 6px);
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
  transform: translate(-50%, -10px) scale(0.94);
  transition: opacity 0.16s ease, transform 0.16s ease-out, visibility 0.16s ease, border-color 0.15s ease, background-color 0.15s ease;
}
.pull-refresh-top.is-pulling {
  visibility: visible;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}
.pull-refresh-top.is-armed {
  border-color: var(--accent);
  background: var(--pull-armed-bg);
}
.pull-refresh-top.is-armed .pull-open-icon {
  color: var(--accent);
  transform: scale(1.1);
}
.pull-refresh-top.is-armed .pull-open-label {
  color: var(--accent);
}
</style>
</head>
<body data-tr-mode="original">
<div class="status-bar-fade" aria-hidden="true"></div>
$pullRefreshTopHtml
<div class="article-meta">$metaHtml</div>
<h1 class="article-title" id="article-title">$safeTitle</h1>
<div class="article-title-tr" id="title-tr"></div>
$ruleHitHtml
$extractWarnHtml
<section class="ai-summary-inline" id="ai-summary-inline" aria-label="AI 摘要"></section>
<article class="article-body" id="content">${processedBody.ifBlank { "<p class=\"empty-hint\">当前内容为空，可在顶部下拉抓取原文，或上拉底部打开原文。</p>" }}</article>
$pullOpenFooterHtml
<script>
(function() {
  var bridge = window.RssBridge;

  // Detect & convert iframes, <video> tags, and video links into auto-loading inline players
  // (paused embeds show the platform cover; mounted lazily when near the viewport)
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
  function cleanTitleHint(raw) {
    var t = String(raw || '').trim();
    if (!t) return '';
    if (isUrlLikeText(t)) return '';
    if (/^bilibili$/i.test(t) || /^BV[0-9A-Za-z]+$/.test(t)) return '';
    return t;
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
    var titleHint = cleanTitleHint(fallbackTitle);

    if (host === 'www.bilibili.com' || host === 'bilibili.com' || host === 'm.bilibili.com') {
      var bv = p.match(/\/video\/(BV[0-9A-Za-z]+)/);
      if (bv) {
        var bvid = bv[1];
        var page = u.searchParams.get('p') || '1';
        return {
          platformLabel: 'Bilibili',
          title: titleHint || 'Bilibili 视频',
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
          title: titleHint || 'Bilibili 视频',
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
        title: titleHint || 'Bilibili 视频',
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

  var VIDEO_LOAD_TIMEOUT_MS = 10000;
  var videoObserver = (typeof IntersectionObserver === 'function')
    ? new IntersectionObserver(function(entries) {
        for (var i = 0; i < entries.length; i++) {
          if (entries[i].isIntersecting) {
            videoObserver.unobserve(entries[i].target);
            mountVideoEmbed(entries[i].target);
          }
        }
      }, { rootMargin: '320px 0px' })
    : null;

  function showVideoFallback(wrap, sourceUrl) {
    wrap.classList.remove('is-ready');
    wrap.classList.add('is-failed');
    var placeholder = wrap.querySelector('.video-embed-placeholder');
    if (!placeholder) return;
    placeholder.textContent = '';
    var text = document.createElement('span');
    text.className = 'video-embed-failed-text';
    text.textContent = '视频加载失败';
    placeholder.appendChild(text);
    if (/^https?:\/\//i.test(sourceUrl)) {
      var link = document.createElement('a');
      link.className = 'video-fallback-link';
      link.href = sourceUrl;
      link.rel = 'noopener noreferrer';
      link.textContent = '在浏览器中打开';
      placeholder.appendChild(link);
    }
  }

  function mountVideoEmbed(wrap) {
    if (wrap.getAttribute('data-mounted') === '1') return;
    wrap.setAttribute('data-mounted', '1');
    var embedUrl = String(wrap.getAttribute('data-embed-url') || '').trim();
    var embedType = wrap.getAttribute('data-embed-type') === 'video' ? 'video' : 'iframe';
    var title = wrap.getAttribute('data-video-title') || '视频';
    var sourceUrl = String(wrap.getAttribute('data-source-url') || '').trim();
    if (!/^https?:\/\//i.test(embedUrl)) {
      showVideoFallback(wrap, sourceUrl);
      return;
    }
    if (embedType === 'video') {
      var el = document.createElement('video');
      el.src = embedUrl;
      el.controls = true;
      el.playsInline = true;
      el.preload = 'metadata';
      el.setAttribute('playsinline', '');
      var vSettled = false;
      var vTimer = setTimeout(function() {
        if (vSettled) return;
        vSettled = true;
        if (el.parentNode) el.parentNode.removeChild(el);
        showVideoFallback(wrap, sourceUrl);
      }, VIDEO_LOAD_TIMEOUT_MS);
      el.addEventListener('loadeddata', function() {
        if (vSettled) return;
        vSettled = true;
        clearTimeout(vTimer);
        wrap.classList.add('is-ready');
      });
      el.addEventListener('error', function() {
        if (vSettled) return;
        vSettled = true;
        clearTimeout(vTimer);
        if (el.parentNode) el.parentNode.removeChild(el);
        showVideoFallback(wrap, sourceUrl);
      });
      wrap.appendChild(el);
      return;
    }
    var fr = document.createElement('iframe');
    fr.src = embedUrl;
    fr.title = title;
    fr.allowFullscreen = true;
    fr.setAttribute('allow', 'autoplay; fullscreen; picture-in-picture; encrypted-media');
    fr.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
    var settled = false;
    var timer = setTimeout(function() {
      if (settled) return;
      settled = true;
      if (fr.parentNode) fr.parentNode.removeChild(fr);
      showVideoFallback(wrap, sourceUrl);
    }, VIDEO_LOAD_TIMEOUT_MS);
    fr.addEventListener('load', function() {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      wrap.classList.add('is-ready');
    });
    wrap.appendChild(fr);
  }

  function createVideoEmbed(info) {
    var wrap = document.createElement('div');
    wrap.className = 'video-embed';
    wrap.setAttribute('data-embed-type', info.embedType || 'iframe');
    wrap.setAttribute('data-embed-url', info.embedUrl || '');
    wrap.setAttribute('data-video-title', info.title || info.platformLabel || '视频');
    wrap.setAttribute('data-source-url', info.sourceUrl || '');

    var placeholder = document.createElement('div');
    placeholder.className = 'video-embed-placeholder';
    var spinner = document.createElement('span');
    spinner.className = 'video-embed-spinner';
    spinner.setAttribute('aria-hidden', 'true');
    placeholder.appendChild(spinner);
    var label = document.createElement('span');
    label.textContent = '正在加载视频…';
    placeholder.appendChild(label);
    wrap.appendChild(placeholder);

    if (videoObserver) {
      videoObserver.observe(wrap);
    } else {
      mountVideoEmbed(wrap);
    }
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
      if (frame.parentNode) frame.parentNode.replaceChild(createVideoEmbed(parsed), frame);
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
      v.parentNode.replaceChild(createVideoEmbed(parsed), v);
    }
  });

  var links = Array.prototype.slice.call(document.querySelectorAll('#content a[href]'));
  links.forEach(function(a) {
    if (a.closest('.video-embed')) return;
    var href = a.getAttribute('href') || '';
    var linkText = (a.textContent || '').trim();
    var labelHint = isUrlLikeText(linkText) ? '' : linkText;
    var parsed = parseVideoUrl(href, labelHint);
    if (!parsed || !registerVideo(parsed)) return;
    var player = createVideoEmbed(parsed);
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
    return !im.closest('.video-embed');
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
    if (el.closest('pre, code, script, style, svg, .video-embed')) continue;
    if (el.querySelector('p, h1, h2, h3, h4, h5, h6, li, blockquote, table, pre, .video-embed')) continue;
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

  // Pull-down at the top of the article to re-extract full text (mirror of the bottom pull gesture)
  var pullTop = document.getElementById('pull-refresh-top');
  var pullTopLabel = document.getElementById('pull-refresh-label');
  var pullTopRing = document.getElementById('pull-refresh-ring');
  var PULL_TOP_RING_C = 59.69;
  var pullTopStartY = 0;
  var pullTopStartX = 0;
  var pullTopEligible = false;
  var pullTopArmed = false;
  function isNearTop(slackPx) {
    var y = window.scrollY || document.documentElement.scrollTop || 0;
    return y <= slackPx;
  }
  function resetPullTop() {
    pullTopArmed = false;
    if (pullTop) {
      pullTop.classList.remove('is-pulling');
      pullTop.classList.remove('is-armed');
      pullTop.style.opacity = '';
      pullTop.style.transform = '';
    }
    if (pullTopRing) pullTopRing.style.strokeDashoffset = String(PULL_TOP_RING_C);
    if (pullTopLabel) pullTopLabel.textContent = '下拉抓取原文';
  }
  if (pullTop) {
    document.addEventListener('touchstart', function(ev) {
      if (!ev.touches || ev.touches.length !== 1) {
        pullTopEligible = false;
        resetPullTop();
        return;
      }
      pullTopStartY = ev.touches[0].clientY;
      pullTopStartX = ev.touches[0].clientX;
      pullTopEligible = isNearTop(4);
    }, { passive: true });
    document.addEventListener('touchmove', function(ev) {
      if (!pullTopEligible) return;
      if (!ev.touches || ev.touches.length !== 1) {
        resetPullTop();
        return;
      }
      var t = ev.touches[0];
      var dy = t.clientY - pullTopStartY;
      var dx = Math.abs(t.clientX - pullTopStartX);
      if (dx > 20 && dx > Math.abs(dy)) {
        pullTopEligible = false;
        resetPullTop();
        return;
      }
      if (dy > 8 && isNearTop(8)) {
        var p = Math.min(1, (dy - 8) / 80);
        pullTop.classList.add('is-pulling');
        pullTop.style.opacity = String(Math.min(1, 0.25 + p * 0.75));
        var ty = Math.round((p - 1) * 10);
        var sc = (0.94 + p * 0.06).toFixed(3);
        pullTop.style.transform = 'translate(-50%, ' + ty + 'px) scale(' + sc + ')';
        if (pullTopRing) pullTopRing.style.strokeDashoffset = (PULL_TOP_RING_C * (1 - p)).toFixed(2);
        if (p >= 1 && !pullTopArmed) {
          pullTopArmed = true;
          pullTop.classList.add('is-armed');
          if (pullTopLabel) pullTopLabel.textContent = '松开抓取原文';
          if (bridge && typeof bridge.onPullOpenHaptic === 'function') {
            try { bridge.onPullOpenHaptic(); } catch (e) {}
          }
        } else if (p < 1 && pullTopArmed) {
          pullTopArmed = false;
          pullTop.classList.remove('is-armed');
          if (pullTopLabel) pullTopLabel.textContent = '下拉抓取原文';
        }
      } else if (dy <= 8) {
        resetPullTop();
      }
    }, { passive: true });
    function finishPullTop() {
      var wasArmed = pullTopArmed;
      pullTopEligible = false;
      resetPullTop();
      if (wasArmed && bridge && typeof bridge.onRetryExtract === 'function') {
        try { bridge.onRetryExtract(); } catch (e) {}
      }
    }
    function cancelPullTop() {
      pullTopEligible = false;
      resetPullTop();
    }
    document.addEventListener('touchend', finishPullTop, { passive: true });
    document.addEventListener('touchcancel', cancelPullTop, { passive: true });
  }

  // Inline Folo-style AI summary card. Native owns streaming state; this only renders the DOM.
  var summaryRoot = document.getElementById('ai-summary-inline');
  var SVG_NS = 'http://www.w3.org/2000/svg';
  var summaryChromeSig = '';
  var summaryBodySig = '';
  function makeSummaryIcon(name, size) {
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
      var node = document.createElementNS(SVG_NS, tag);
      for (var k in attrs) {
        if (Object.prototype.hasOwnProperty.call(attrs, k)) node.setAttribute(k, attrs[k]);
      }
      svg.appendChild(node);
    }
    if (name === 'sparkles') {
      add('path', { d: 'm12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z' });
    } else if (name === 'chevron-down') {
      add('path', { d: 'm6 9 6 6 6-6' });
    } else if (name === 'chevron-up') {
      add('path', { d: 'm18 15-6-6-6 6' });
    } else if (name === 'copy') {
      add('rect', { width: '14', height: '14', x: '8', y: '8', rx: '2', ry: '2' });
      add('path', { d: 'M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2' });
    } else if (name === 'refresh-cw') {
      add('path', { d: 'M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8' });
      add('path', { d: 'M21 3v5h-5' });
      add('path', { d: 'M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16' });
      add('path', { d: 'M8 16H3v5' });
    } else if (name === 'square') {
      add('rect', { width: '13', height: '13', x: '5.5', y: '5.5', rx: '2', ry: '2', fill: 'currentColor', stroke: 'none' });
    }
    return svg;
  }
  function emitSummaryAction(action) {
    if (bridge && typeof bridge.onSummaryAction === 'function') {
      try { bridge.onSummaryAction(action); } catch (e) {}
    }
  }
  function makeSummaryIconBtn(iconName, label, cls, action) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'ai-summary-btn' + (cls ? ' ' + cls : '');
    btn.setAttribute('aria-label', label);
    btn.appendChild(makeSummaryIcon(iconName, 15));
    btn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      emitSummaryAction(action);
    });
    return btn;
  }
  function makeSummaryPill(text, cls, action) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'ai-summary-pill' + (cls ? ' ' + cls : '');
    btn.textContent = text;
    btn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      emitSummaryAction(action);
    });
    return btn;
  }
  function renderSummaryBody(bodyEl, html, loading, err) {
    var sig = (loading ? '1' : '0') + '|' + err + '|' + html;
    if (sig === summaryBodySig) return;
    summaryBodySig = sig;
    while (bodyEl.firstChild) bodyEl.removeChild(bodyEl.firstChild);
    if (!html.length) {
      if (loading && !err) {
        var ph = document.createElement('div');
        ph.className = 'ai-summary-placeholder';
        ph.appendChild(document.createTextNode('正在生成摘要…'));
        var pcur = document.createElement('span');
        pcur.className = 'ai-summary-cursor';
        pcur.setAttribute('aria-hidden', 'true');
        ph.appendChild(pcur);
        bodyEl.appendChild(ph);
      }
      return;
    }
    var md = document.createElement('div');
    md.className = 'ai-summary-body';
    md.innerHTML = html;
    if (loading) {
      var cur = document.createElement('span');
      cur.className = 'ai-summary-cursor';
      cur.setAttribute('aria-hidden', 'true');
      md.appendChild(cur);
    }
    bodyEl.appendChild(md);
  }
  window.__applyAiSummary = function(state) {
    if (!summaryRoot) return;
    var s = state || {};
    var html = String(s.html || '');
    var model = String(s.model || '');
    var loading = Boolean(s.loading);
    var expanded = Boolean(s.expanded);
    var err = s.error ? String(s.error) : '';
    var hasText = html.length > 0;
    var chromeSig = [expanded ? '1' : '0', loading ? '1' : '0', hasText ? '1' : '0', model, err].join('|');
    if (chromeSig !== summaryChromeSig) {
      summaryChromeSig = chromeSig;
      summaryBodySig = '';
      while (summaryRoot.firstChild) summaryRoot.removeChild(summaryRoot.firstChild);
      if (!expanded) {
        summaryRoot.classList.remove('is-expanded');
        var trigger = document.createElement('button');
        trigger.type = 'button';
        trigger.className = 'ai-summary-trigger';
        trigger.setAttribute('aria-expanded', 'false');
        var left = document.createElement('span');
        left.className = 'ai-summary-left';
        left.appendChild(makeSummaryIcon('sparkles', 16));
        var title = document.createElement('span');
        title.className = 'ai-summary-title';
        title.textContent = 'AI 摘要';
        left.appendChild(title);
        var hint = document.createElement('span');
        hint.className = 'ai-summary-hint';
        var hintText = document.createElement('span');
        hintText.textContent = loading ? '生成中…' : (hasText ? '点击展开' : (err ? '点击重试' : '点击生成'));
        hint.appendChild(hintText);
        hint.appendChild(makeSummaryIcon('chevron-down', 15));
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
        hLeft.appendChild(makeSummaryIcon('sparkles', 16));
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
          actions.appendChild(makeSummaryIconBtn('square', '停止生成', 'is-danger', 'stop'));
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
              errBtns.appendChild(makeSummaryPill('前往配置 AI', 'is-accent', 'settings'));
            }
            errBtns.appendChild(makeSummaryPill('重试', '', 'retry'));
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
      if (bodyEl) renderSummaryBody(bodyEl, html, loading, err);
    }
  };
  window.__applyAiSummary({ expanded: false, loading: false, error: null, model: '', html: '' });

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
        val aiAccent = if (isDark) "#BF5AF2" else "#AF52DE"
        val aiAccentSoft = if (isDark) "rgba(191,90,242,0.22)" else "rgba(175,82,222,0.12)"
        val aiBorder = if (isDark) "rgba(191,90,242,0.36)" else "rgba(175,82,222,0.30)"
        val aiBorderActive = if (isDark) "rgba(191,90,242,0.62)" else "rgba(175,82,222,0.55)"
        val aiBg = if (isDark) "rgba(191,90,242,0.08)" else "rgba(175,82,222,0.05)"
        val aiBgActive = if (isDark) "rgba(191,90,242,0.13)" else "rgba(175,82,222,0.08)"
        val aiBtnBg = if (isDark) "rgba(120,120,128,0.32)" else "rgba(120,120,128,0.14)"
        val aiDanger = if (isDark) "#FF453A" else "#D70015"
        val aiDangerSoft = if (isDark) "rgba(255,69,58,0.18)" else "rgba(215,0,21,0.08)"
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
            "r.setProperty('--ai-accent','$aiAccent');" +
            "r.setProperty('--ai-accent-soft','$aiAccentSoft');" +
            "r.setProperty('--ai-border','$aiBorder');" +
            "r.setProperty('--ai-border-active','$aiBorderActive');" +
            "r.setProperty('--ai-bg','$aiBg');" +
            "r.setProperty('--ai-bg-active','$aiBgActive');" +
            "r.setProperty('--ai-btn-bg','$aiBtnBg');" +
            "r.setProperty('--ai-danger','$aiDanger');" +
            "r.setProperty('--ai-danger-soft','$aiDangerSoft');" +
            insetJs +
            "r.setProperty('--fs','${fontSizeSp}px');" +
            "r.setProperty('--lh','$lineHeight');" +
            "})();"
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
