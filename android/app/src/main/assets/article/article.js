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

  var imgs = [];
  var blocks = [];
  var MEDIA_TAGS = { IMG: 1, PICTURE: 1, VIDEO: 1, IFRAME: 1, FIGURE: 1, AUDIO: 1 };
  var PURE_SYMBOL = /^[\d\s.,:%$€¥£+\-*/=<>()[\]{}|\\/_~!?@#&^'"`·—–…]+$/;
  var PURE_URL = /^https?:\/\/\S+$/i;

  // Per-article DOM enhancement: run once on initial load and again after each in-place swap
  function enhanceContent() {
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

    imgs = Array.prototype.slice.call(document.querySelectorAll('#content img')).filter(function(im) {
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
    var candidates = document.querySelectorAll('#content p, #content h1, #content h2, #content h3, #content h4, #content h5, #content h6, #content li, #content blockquote, #content figcaption, #content td, #content th');
    blocks = [];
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

  // Inline retry button on extraction failure banner (delegated: the banner node is replaced on article swap)
  document.addEventListener('click', function(ev) {
    var t = ev.target;
    var btn = t && t.closest ? t.closest('#warn-retry-btn') : null;
    if (btn && bridge && typeof bridge.onRetryExtract === 'function') {
      try { bridge.onRetryExtract(); } catch (e) {}
    }
  });

  // Preserve in-page anchor jumps inside content even when <base> points at another article after a swap
  document.addEventListener('click', function(ev) {
    var t = ev.target;
    var a = t && t.closest ? t.closest('#content a[href^="#"]') : null;
    if (!a) return;
    var href = a.getAttribute('href') || '';
    if (href.length < 2) return;
    ev.preventDefault();
    var id = href.slice(1);
    var target = null;
    try {
      target = document.getElementById(id) || document.getElementsByName(id)[0];
    } catch (e) {}
    if (target && target.scrollIntoView) target.scrollIntoView();
  });

  // Inoreader-style compact pull-up indicator at bottom of article to open original page
  var pullFooter = null;
  var pullLabel = null;
  var pullRing = null;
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
  document.addEventListener('touchstart', function(ev) {
    if (!pullFooter || !ev.touches || ev.touches.length !== 1) {
      pullEligible = false;
      return;
    }
    pullStartY = ev.touches[0].clientY;
    pullStartX = ev.touches[0].clientX;
    pullEligible = isNearBottom(16);
  }, { passive: true });
  document.addEventListener('touchmove', function(ev) {
    if (!pullFooter || !pullEligible || !ev.touches || ev.touches.length !== 1) return;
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

  // Pull-down at the top of the article to re-extract full text (mirror of the bottom pull gesture)
  var pullTop = null;
  var pullTopLabel = null;
  var pullTopRing = null;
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
  document.addEventListener('touchstart', function(ev) {
    if (!pullTop) {
      pullTopEligible = false;
      return;
    }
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
    if (!pullTop || !pullTopEligible) return;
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

  // Inline Folo-style AI summary card. Native owns streaming state; this only renders the DOM.
  var summaryRoot = null;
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

  // ---- In-place article swap -------------------------------------------------
  function refreshRefs() {
    pullFooter = document.getElementById('pull-open-footer');
    pullLabel = document.getElementById('pull-open-label');
    pullRing = document.getElementById('pull-open-ring');
    pullTop = document.getElementById('pull-refresh-top');
    pullTopLabel = document.getElementById('pull-refresh-label');
    pullTopRing = document.getElementById('pull-refresh-ring');
    summaryRoot = document.getElementById('ai-summary-inline');
  }

  function resetSummaryCard() {
    summaryChromeSig = '';
    summaryBodySig = '';
    window.__applyAiSummary({ expanded: false, loading: false, error: null, model: '', html: '' });
  }

  function updateDocumentBase(baseUrl) {
    var clean = String(baseUrl || '').trim();
    if (!clean) return;
    var baseEl = document.getElementById('article-base');
    if (!baseEl) {
      var head = document.head || document.getElementsByTagName('head')[0];
      if (!head) return;
      baseEl = document.createElement('base');
      baseEl.id = 'article-base';
      head.insertBefore(baseEl, head.firstChild);
    }
    if (baseEl.getAttribute('href') !== clean) baseEl.setAttribute('href', clean);
  }

  function replaceSlot(id, html, anchor, placeAfter) {
    var existing = document.getElementById(id);
    var nextHtml = String(html || '');
    if (!nextHtml) {
      if (existing && existing.parentNode) existing.parentNode.removeChild(existing);
      return;
    }
    if (existing) {
      existing.outerHTML = nextHtml;
      return;
    }
    if (!anchor || !anchor.parentNode) return;
    var holder = document.createElement('div');
    holder.innerHTML = nextHtml;
    var node = holder.firstElementChild;
    if (!node) return;
    if (placeAfter) {
      anchor.parentNode.insertBefore(node, anchor.nextSibling);
    } else {
      anchor.parentNode.insertBefore(node, anchor);
    }
  }

  window.__applyArticle = function(payload) {
    if (!payload) return;
    if (videoObserver) {
      try { videoObserver.disconnect(); } catch (e) {}
    }
    seenEmbedUrls = {};
    blocks = [];
    imgs = [];
    pullEligible = false;
    pullArmed = false;
    pullTopEligible = false;
    pullTopArmed = false;

    window.scrollTo(0, 0);
    updateDocumentBase(payload.baseUrl);
    document.body.setAttribute('data-tr-mode', 'original');

    var content = document.getElementById('content');
    var meta = document.querySelector('.article-meta');
    if (meta) meta.innerHTML = String(payload.metaHtml || '');
    var titleEl = document.getElementById('article-title');
    if (titleEl) {
      titleEl.innerHTML = String(payload.titleHtml || '');
      titleEl.removeAttribute('data-tr-hide');
    }
    var titleTrEl = document.getElementById('title-tr');
    if (titleTrEl) {
      titleTrEl.textContent = '';
      titleTrEl.removeAttribute('data-has');
    }
    replaceSlot('pull-refresh-top', payload.pullTopHtml, meta, false);
    replaceSlot('rule-hit-note', payload.ruleHitHtml, summaryRoot || content, false);
    replaceSlot('warn-note', payload.warnHtml, summaryRoot || content, false);
    if (content) content.innerHTML = String(payload.bodyHtml || '');
    replaceSlot('pull-open-footer', payload.pullFooterHtml, content, true);

    refreshRefs();
    resetPullFooter();
    resetPullTop();
    resetSummaryCard();
    enhanceContent();
    lastAtBottom = null;
    scheduleReport();
  };

  refreshRefs();
  enhanceContent();
  window.__applyAiSummary({ expanded: false, loading: false, error: null, model: '', html: '' });
  scheduleReport();

})();
