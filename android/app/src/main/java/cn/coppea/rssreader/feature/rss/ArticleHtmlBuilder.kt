package cn.coppea.rssreader.feature.rss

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

    fun rewriteRelativeProxyUrls(html: String, baseOrigin: String): String {
        val cleanBase = baseOrigin.trimEnd('/')
        if (cleanBase.isEmpty()) return html
        return html
            .replace(Regex("""(src|data-proxy-src|data-proxy|data-fallback|poster)=(["'])/img\?"""), "$1=$2$cleanBase/img?")
            .replace(Regex("""(src|data-proxy-src|data-proxy|data-fallback|poster)=(["'])/api/"""), "$1=$2$cleanBase/api/")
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
        val trFg = if (isDark) "#D1D1D6" else "#3A3A3C"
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
  --tr-fg: $trFg;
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
  margin: 14px 0;
  padding: 12px 14px;
  border-radius: 14px;
  background: var(--quote-bg);
  border: 1px solid var(--border);
}
.video-facade-info {
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
}
.video-play-circle {
  flex: 0 0 40px;
  width: 40px;
  height: 40px;
  border-radius: 999px;
  background: var(--accent);
  color: #FFFFFF;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  padding-left: 2px;
}
.video-facade-text {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.video-facade-badge {
  display: inline-block;
  align-self: flex-start;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.4;
  padding: 1px 7px;
  border-radius: 999px;
  background: ${if (isDark) "rgba(255,159,10,0.20)" else "rgba(230,119,0,0.12)"};
  color: var(--accent);
}
.video-facade-title {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--fg);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.video-facade-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}
.video-act-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: transparent;
  color: var(--fg);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  text-decoration: none;
  cursor: pointer;
}
.video-act-primary {
  background: var(--accent);
  border-color: var(--accent);
  color: #FFFFFF;
}
.article-body a.video-act-btn {
  color: var(--fg);
  border-bottom: 1px solid var(--border);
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
</style>
</head>
<body data-tr-mode="original">
<div class="article-meta">$metaHtml</div>
<h1 class="article-title" id="article-title">$safeTitle</h1>
<div class="article-title-tr" id="title-tr"></div>
<article class="article-body" id="content">${processedBody.ifBlank { "<p class=\"empty-hint\">当前内容为空，可切换「全文」或「原页」查看。</p>" }}</article>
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
  function escVideoHtml(str) {
    return String(str || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }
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

  function mountInlinePlayer(facade, info) {
    var wrap = document.createElement('div');
    wrap.className = 'video-inline-player';
    if (info.embedType === 'video') {
      var el = document.createElement('video');
      el.src = info.embedUrl;
      el.controls = true;
      el.playsInline = true;
      el.autoplay = true;
      wrap.appendChild(el);
    } else {
      var fr = document.createElement('iframe');
      fr.src = info.embedUrl;
      fr.title = info.title || info.platformLabel;
      fr.allowFullscreen = true;
      fr.setAttribute('allow', 'autoplay; fullscreen; picture-in-picture; encrypted-media');
      fr.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
      wrap.appendChild(fr);
    }
    if (facade.parentNode) facade.parentNode.replaceChild(wrap, facade);
  }

  function createVideoFacade(info) {
    var wrapper = document.createElement('div');
    wrapper.className = 'video-facade';
    wrapper.setAttribute('role', 'group');
    wrapper.innerHTML =
      '<div class="video-facade-info" data-video-action="inline">' +
        '<span class="video-play-circle">&#9654;</span>' +
        '<div class="video-facade-text">' +
          '<span class="video-facade-badge">' + escVideoHtml(info.platformLabel) + '</span>' +
          '<span class="video-facade-title">' + escVideoHtml(info.title) + '</span>' +
        '</div>' +
      '</div>' +
      '<div class="video-facade-actions">' +
        '<button type="button" class="video-act-btn video-act-primary" data-video-action="inline">页内播放</button>' +
        '<button type="button" class="video-act-btn" data-video-action="modal">弹窗播放</button>' +
        '<a href="' + escVideoHtml(info.sourceUrl) + '" class="video-act-btn">原站 &#8599;</a>' +
      '</div>';

    var infoEl = wrapper.querySelector('.video-facade-info');
    if (infoEl) {
      infoEl.addEventListener('click', function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        mountInlinePlayer(wrapper, info);
      });
    }
    var inlineBtn = wrapper.querySelector('button[data-video-action="inline"]');
    if (inlineBtn) {
      inlineBtn.addEventListener('click', function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        mountInlinePlayer(wrapper, info);
      });
    }
    var modalBtn = wrapper.querySelector('button[data-video-action="modal"]');
    if (modalBtn) {
      modalBtn.addEventListener('click', function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        if (bridge) {
          try { bridge.onVideoClick(info.embedUrl, info.embedType === 'video'); } catch (e) {}
        }
      });
    }
    return wrapper;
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
    if (a.closest('.video-facade')) return;
    var href = a.getAttribute('href') || '';
    var linkText = (a.textContent || '').trim();
    var labelHint = isUrlLikeText(linkText) ? '' : linkText;
    var parsed = parseVideoUrl(href, labelHint);
    if (!parsed || !registerVideo(parsed)) return;
    var facade = createVideoFacade(parsed);
    var parent = a.parentElement;
    var parentText = (parent && parent.textContent ? parent.textContent : '').trim();
    var blockTags = { P: 1, DIV: 1, LI: 1, BLOCKQUOTE: 1 };
    var isStandaloneInBlock = Boolean(parent && blockTags[parent.tagName] && parentText === linkText);
    if (isStandaloneInBlock && parent.parentNode) {
      parent.parentNode.replaceChild(facade, parent);
    } else if (isUrlLikeText(linkText) && a.parentNode) {
      a.parentNode.replaceChild(facade, a);
    } else {
      var container = a.closest('p, li, blockquote, div') || a;
      if (container.parentNode) {
        container.parentNode.insertBefore(facade, container.nextSibling);
      }
    }
  });

  var imgs = Array.prototype.slice.call(document.querySelectorAll('#content img')).filter(function(im) {
    return !im.closest('.video-facade');
  });
  imgs.forEach(function(img, idx) {
    img.setAttribute('decoding', 'async');
    if (idx >= 2) img.setAttribute('loading', 'lazy');
    var proxyUrl = img.getAttribute('data-proxy-src') || img.getAttribute('data-proxy') || img.getAttribute('data-fallback');
    var host = img.getAttribute('data-img-host') || img.getAttribute('data-host') || '';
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

  // Annotate translatable leaf blocks matching web/src/translate.ts
  var MEDIA_TAGS = { IMG: 1, PICTURE: 1, VIDEO: 1, IFRAME: 1, FIGURE: 1, AUDIO: 1 };
  var PURE_SYMBOL = /^[\d\s.,:%$€¥£+\-*/=<>()[\]{}|\\/_~!?@#&^'"`·—–…]+$/;
  var PURE_URL = /^https?:\/\/\S+$/i;
  var candidates = document.querySelectorAll('#content p, #content h1, #content h2, #content h3, #content h4, #content h5, #content h6, #content li, #content blockquote, #content figcaption, #content td, #content th');
  var blocks = [];
  var bIdx = 0;
  for (var i = 0; i < candidates.length; i++) {
    var el = candidates[i];
    if (el.closest('pre, code, script, style, svg, .video-facade, .video-inline-player')) continue;
    if (el.querySelector('p, h1, h2, h3, h4, h5, h6, li, blockquote, table, pre, .video-facade, .video-inline-player')) continue;
    var text = (el.textContent || '').replace(/\s+/g, ' ').trim();
    if (text.length < 4 || PURE_URL.test(text) || PURE_SYMBOL.test(text)) continue;
    var id = 'b' + (bIdx++);
    el.setAttribute('data-tr-id', id);
    blocks.push({ id: id, text: text.slice(0, 4000) });
  }
  if (bridge) {
    try { bridge.onBlocksReady(JSON.stringify(blocks)); } catch (e) {}
  }

  window.__applyTranslation = function(titleTr, blocksMap, mode) {
    document.body.setAttribute('data-tr-mode', mode || 'original');
    var titleEl = document.getElementById('article-title');
    var titleTrEl = document.getElementById('title-tr');
    if (titleTrEl) {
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
    var map = blocksMap || {};
    var nodes = document.querySelectorAll('[data-tr-id]');
    for (var j = 0; j < nodes.length; j++) {
      var node = nodes[j];
      var tid = node.getAttribute('data-tr-id');
      var tr = tid ? map[tid] : null;
      if (!tr) {
        node.removeAttribute('data-tr-has');
        var oldTr = node.querySelector(':scope > .tr-text');
        if (oldTr) oldTr.remove();
        continue;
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
  };

  window.__scrollByViewport = function(down) {
    var step = Math.round(window.innerHeight * 0.8);
    window.scrollBy({ top: down ? step : -step, behavior: 'smooth' });
  };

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
        val trFg = if (isDark) "#D1D1D6" else "#3A3A3C"
        val muted = if (isDark) "#98989D" else "#6E6E73"
        val accent = if (isDark) "#FF9F0A" else "#E67700"
        val quoteBg = if (isDark) "#1C1C1E" else "#F2F2F7"
        val border = if (isDark) "#2C2C2E" else "#E5E5EA"
        val codeBg = if (isDark) "#1C1C1E" else "#F5F5F7"
        return "(function(){var r=document.documentElement.style;" +
            "r.setProperty('--bg','$bg');" +
            "r.setProperty('--fg','$fg');" +
            "r.setProperty('--tr-fg','$trFg');" +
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
