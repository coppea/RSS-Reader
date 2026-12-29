package cn.coppea.rssreader.feature.rss

/**
 * Builds self-contained HTML for the article WebView matching the app's OLED dark/light theme
 * and connecting images, videos, link clicks, and scroll progress to the native Compose shell.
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

    fun rewriteRelativeProxyUrls(html: String, baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        if (cleanBase.isEmpty()) return html
        return html
            .replace(Regex("""(src|data-proxy|data-fallback|poster)=(["'])/img\?"""), "$1=$2$cleanBase/img?")
            .replace(Regex("""(src|data-proxy|data-fallback|poster)=(["'])/api/"""), "$1=$2$cleanBase/api/")
    }

    fun buildDocument(
        entry: EntryDetailDto,
        bodyHtml: String,
        serverBase: String,
        isDark: Boolean,
        fontSizeSp: Int,
        lineHeight: Float,
    ): String {
        val bg = if (isDark) "#000000" else "#FFFFFF"
        val fg = if (isDark) "#F2F2F7" else "#1C1C1E"
        val muted = if (isDark) "#98989D" else "#6E6E73"
        val accent = if (isDark) "#FF9F0A" else "#E67700"
        val quoteBg = if (isDark) "#1C1C1E" else "#F2F2F7"
        val border = if (isDark) "#2C2C2E" else "#E5E5EA"
        val codeBg = if (isDark) "#1C1C1E" else "#F5F5F7"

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

        return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover" />
<style>
:root {
  --bg: $bg;
  --fg: $fg;
  --muted: $muted;
  --accent: $accent;
  --quote-bg: $quoteBg;
  --border: $border;
  --code-bg: $codeBg;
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
  padding: 78px 18px 112px 18px;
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
  margin: 0 0 18px 0;
  font-size: 1.45em;
  line-height: 1.32;
  font-weight: 700;
  letter-spacing: -0.01em;
}
.article-body {
  font-size: 1em;
  line-height: var(--lh);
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
.video-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  padding: 16px;
  margin: 14px 0;
  border-radius: 14px;
  background: var(--quote-bg);
  color: var(--fg);
  font-weight: 600;
  font-size: 15px;
  border: none;
}
.video-chip .play-dot {
  display: inline-block;
  width: 0;
  height: 0;
  border-left: 11px solid var(--accent);
  border-top: 7px solid transparent;
  border-bottom: 7px solid transparent;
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
</style>
</head>
<body>
<div class="article-meta">$metaHtml</div>
<h1 class="article-title">$safeTitle</h1>
<article class="article-body" id="content">${processedBody.ifBlank { "<p class=\"empty-hint\">当前内容为空，可切换「全文」或「原页」查看。</p>" }}</article>
<script>
(function() {
  var bridge = window.RssBridge;
  var imgs = Array.prototype.slice.call(document.querySelectorAll('#content img'));
  imgs.forEach(function(img, idx) {
    img.setAttribute('decoding', 'async');
    if (idx >= 2) img.setAttribute('loading', 'lazy');
    var proxyUrl = img.getAttribute('data-proxy') || img.getAttribute('data-fallback');
    var host = img.getAttribute('data-host') || '';
    img.addEventListener('error', function() {
      if (proxyUrl && img.getAttribute('data-retried') !== '1') {
        img.setAttribute('data-retried', '1');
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

  // Replace heavy iframes/videos with crisp tap-to-play buttons opening native frameless modal
  var iframes = Array.prototype.slice.call(document.querySelectorAll('#content iframe'));
  iframes.forEach(function(frame) {
    var src = frame.getAttribute('src') || '';
    if (!src) return;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'video-chip';
    btn.innerHTML = '<span class="play-dot"></span><span>播放内嵌视频</span>';
    btn.addEventListener('click', function() {
      if (bridge) {
        try { bridge.onVideoClick(src, false); } catch (e) {}
      }
    });
    frame.parentNode.replaceChild(btn, frame);
  });

  var videos = Array.prototype.slice.call(document.querySelectorAll('#content video'));
  videos.forEach(function(v) {
    var src = v.getAttribute('src') || (v.querySelector('source') ? v.querySelector('source').getAttribute('src') : '');
    if (!src) return;
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'video-chip';
    btn.innerHTML = '<span class="play-dot"></span><span>播放视频</span>';
    btn.addEventListener('click', function() {
      if (bridge) {
        try { bridge.onVideoClick(src, true); } catch (e) {}
      }
    });
    v.parentNode.replaceChild(btn, v);
  });

  // Scroll direction & progress reporting throttled via rAF
  var lastY = 0;
  var hidden = false;
  var ticking = false;
  function report() {
    ticking = false;
    var y = window.scrollY || document.documentElement.scrollTop || 0;
    var maxScroll = Math.max(1, (document.documentElement.scrollHeight || 1) - window.innerHeight);
    var progress = Math.max(0, Math.min(1, y / maxScroll));
    var dy = y - lastY;
    if (y < 60) {
      hidden = false;
    } else if (dy > 14) {
      hidden = true;
    } else if (dy < -10) {
      hidden = false;
    }
    lastY = y;
    if (bridge) {
      try { bridge.onScroll(progress, hidden); } catch (e) {}
    }
  }
  window.addEventListener('scroll', function() {
    if (!ticking) {
      ticking = true;
      window.requestAnimationFrame(report);
    }
  }, { passive: true });
})();
</script>
</body>
</html>"""
    }

    fun buildStyleUpdateJs(isDark: Boolean, fontSizeSp: Int, lineHeight: Float): String {
        val bg = if (isDark) "#000000" else "#FFFFFF"
        val fg = if (isDark) "#F2F2F7" else "#1C1C1E"
        val muted = if (isDark) "#98989D" else "#6E6E73"
        val accent = if (isDark) "#FF9F0A" else "#E67700"
        val quoteBg = if (isDark) "#1C1C1E" else "#F2F2F7"
        val border = if (isDark) "#2C2C2E" else "#E5E5EA"
        val codeBg = if (isDark) "#1C1C1E" else "#F5F5F7"
        return "(function(){var r=document.documentElement.style;" +
            "r.setProperty('--bg','$bg');" +
            "r.setProperty('--fg','$fg');" +
            "r.setProperty('--muted','$muted');" +
            "r.setProperty('--accent','$accent');" +
            "r.setProperty('--quote-bg','$quoteBg');" +
            "r.setProperty('--border','$border');" +
            "r.setProperty('--code-bg','$codeBg');" +
            "r.setProperty('--fs','${fontSizeSp}px');" +
            "r.setProperty('--lh','$lineHeight');" +
            "})();"
    }

    fun buildVideoModalHtml(url: String, isDirect: Boolean): String {
        val safeUrl = escapeHtml(url)
        val playerHtml = if (isDirect) {
            """<video src="$safeUrl" controls playsinline autoplay style="width:100%;height:100%;background:#000;object-fit:contain;"></video>"""
        } else {
            """<iframe src="$safeUrl" allowfullscreen allow="autoplay; fullscreen; picture-in-picture; encrypted-media" referrerpolicy="strict-origin-when-cross-origin" style="width:100%;height:100%;border:0;background:#000;"></iframe>"""
        }
        return """<!doctype html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<style>html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}</style>
</head>
<body>$playerHtml</body>
</html>"""
    }
}
