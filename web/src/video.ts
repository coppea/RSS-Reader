export interface DetectedVideo {
  id: string;
  platform: 'bilibili' | 'youtube' | 'vimeo' | 'embed' | 'direct';
  platformLabel: string;
  title: string;
  embedType: 'iframe' | 'video';
  embedUrl: string;
  sourceUrl: string;
}

const TRUSTED_EMBED_HOSTS = new Set([
  'player.bilibili.com',
  'www.youtube.com',
  'www.youtube-nocookie.com',
  'youtube.com',
  'player.vimeo.com',
  'v.qq.com',
  'player.youku.com',
  'www.ixigua.com'
]);

function normalizeEmbedSrc(rawUrl: string): string {
  try {
    const u = new URL(rawUrl);
    if (u.searchParams.has('autoplay')) u.searchParams.set('autoplay', '0');
    return u.toString();
  } catch {
    return rawUrl;
  }
}

export function parseVideoUrl(rawUrl: string, fallbackTitle = ''): Omit<DetectedVideo, 'id'> | null {
  let u: URL;
  try {
    u = new URL(rawUrl);
  } catch {
    return null;
  }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;

  const host = u.hostname.toLowerCase();
  const path = u.pathname;

  // Bilibili watch URL (BV / av)
  if (host === 'www.bilibili.com' || host === 'bilibili.com' || host === 'm.bilibili.com') {
    const bvMatch = path.match(/\/video\/(BV[0-9A-Za-z]+)/);
    if (bvMatch) {
      const bvid = bvMatch[1];
      const p = u.searchParams.get('p') || '1';
      return {
        platform: 'bilibili',
        platformLabel: 'Bilibili',
        title: fallbackTitle || bvid,
        embedType: 'iframe',
        embedUrl: `https://player.bilibili.com/player.html?bvid=${encodeURIComponent(bvid)}&p=${encodeURIComponent(p)}&autoplay=0&isOutside=true`,
        sourceUrl: rawUrl
      };
    }
    const avMatch = path.match(/\/video\/av(\d+)/i);
    if (avMatch) {
      const aid = avMatch[1];
      const p = u.searchParams.get('p') || '1';
      return {
        platform: 'bilibili',
        platformLabel: 'Bilibili',
        title: fallbackTitle || `av${aid}`,
        embedType: 'iframe',
        embedUrl: `https://player.bilibili.com/player.html?aid=${encodeURIComponent(aid)}&p=${encodeURIComponent(p)}&autoplay=0&isOutside=true`,
        sourceUrl: rawUrl
      };
    }
  }

  // Bilibili player iframe URL directly
  if (host === 'player.bilibili.com') {
    const bvid = u.searchParams.get('bvid') || u.searchParams.get('aid') || '';
    return {
      platform: 'bilibili',
      platformLabel: 'Bilibili',
      title: fallbackTitle || (bvid ? `视频 ${bvid}` : 'Bilibili 视频'),
      embedType: 'iframe',
      embedUrl: normalizeEmbedSrc(rawUrl),
      sourceUrl: bvid.startsWith('BV') ? `https://www.bilibili.com/video/${bvid}/` : rawUrl
    };
  }

  // YouTube
  if (host === 'www.youtube.com' || host === 'youtube.com' || host === 'm.youtube.com' || host === 'www.youtube-nocookie.com') {
    let vid = '';
    if (path === '/watch') vid = u.searchParams.get('v') || '';
    else {
      const m = path.match(/^\/(?:embed|shorts|live)\/([A-Za-z0-9_-]{6,})/);
      if (m) vid = m[1];
    }
    if (vid) {
      return {
        platform: 'youtube',
        platformLabel: 'YouTube',
        title: fallbackTitle || 'YouTube 视频',
        embedType: 'iframe',
        embedUrl: `https://www.youtube-nocookie.com/embed/${encodeURIComponent(vid)}?rel=0`,
        sourceUrl: `https://www.youtube.com/watch?v=${encodeURIComponent(vid)}`
      };
    }
  }
  if (host === 'youtu.be') {
    const vid = path.replace(/^\/+/, '').split('/')[0];
    if (vid && /^[A-Za-z0-9_-]{6,}$/.test(vid)) {
      return {
        platform: 'youtube',
        platformLabel: 'YouTube',
        title: fallbackTitle || 'YouTube 视频',
        embedType: 'iframe',
        embedUrl: `https://www.youtube-nocookie.com/embed/${encodeURIComponent(vid)}?rel=0`,
        sourceUrl: rawUrl
      };
    }
  }

  // Vimeo
  if (host === 'vimeo.com' || host === 'player.vimeo.com') {
    const m = path.match(/(?:\/video)?\/(\d{5,})/);
    if (m) {
      return {
        platform: 'vimeo',
        platformLabel: 'Vimeo',
        title: fallbackTitle || 'Vimeo 视频',
        embedType: 'iframe',
        embedUrl: `https://player.vimeo.com/video/${m[1]}`,
        sourceUrl: `https://vimeo.com/${m[1]}`
      };
    }
  }

  // Other whitelisted iframe hosts
  if (TRUSTED_EMBED_HOSTS.has(host)) {
    return {
      platform: 'embed',
      platformLabel: '内嵌视频',
      title: fallbackTitle || host,
      embedType: 'iframe',
      embedUrl: normalizeEmbedSrc(rawUrl),
      sourceUrl: rawUrl
    };
  }

  // Direct MP4 / WebM video links
  if (/\.(?:mp4|webm)$/i.test(path)) {
    const name = path.split('/').pop() || '视频文件';
    return {
      platform: 'direct',
      platformLabel: '视频',
      title: fallbackTitle || decodeURIComponent(name),
      embedType: 'video',
      embedUrl: rawUrl,
      sourceUrl: rawUrl
    };
  }

  return null;
}

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function createFacadeElement(doc: Document, video: DetectedVideo): HTMLElement {
  const wrapper = doc.createElement('div');
  wrapper.className = 'video-facade';
  wrapper.setAttribute('data-video-id', video.id);
  wrapper.setAttribute('role', 'group');
  wrapper.setAttribute('aria-label', `${video.platformLabel} 视频`);
  wrapper.innerHTML = `
    <div class="video-facade-info" data-video-action="inline">
      <span class="video-play-circle" aria-hidden="true">▶</span>
      <div class="video-facade-text">
        <span class="video-facade-badge">${escapeHtml(video.platformLabel)}</span>
        <span class="video-facade-title">${escapeHtml(video.title)}</span>
      </div>
    </div>
    <div class="video-facade-actions">
      <button type="button" class="video-act-btn video-act-primary" data-video-action="inline">页内播放</button>
      <button type="button" class="video-act-btn" data-video-action="modal">弹窗播</button>
      <a href="${escapeHtml(video.sourceUrl)}" target="_blank" rel="noopener noreferrer" class="video-act-btn">原站 ↗</a>
    </div>
  `;
  return wrapper;
}

function isUrlLikeText(text: string): boolean {
  const t = text.trim();
  return /^https?:\/\//i.test(t) || t.length === 0;
}

export function transformArticleVideos(html: string): { html: string; videos: DetectedVideo[] } {
  if (!html) return { html: '', videos: [] };
  if (typeof DOMParser === 'undefined') return { html, videos: [] };

  const parser = new DOMParser();
  const doc = parser.parseFromString(`<!doctype html><html><body>${html}</body></html>`, 'text/html');
  const videos: DetectedVideo[] = [];
  const seenEmbedUrls = new Set<string>();

  const registerVideo = (info: Omit<DetectedVideo, 'id'>): DetectedVideo | null => {
    if (seenEmbedUrls.has(info.embedUrl)) return null;
    seenEmbedUrls.add(info.embedUrl);
    const v: DetectedVideo = { ...info, id: `v-${videos.length}` };
    videos.push(v);
    return v;
  };

  // 1. Replace whitelisted <iframe> players with click-to-play facade cards
  const iframes = Array.from(doc.querySelectorAll('iframe'));
  for (const iframe of iframes) {
    const src = iframe.getAttribute('src') || '';
    const parsed = parseVideoUrl(src, iframe.getAttribute('title') || '');
    if (!parsed) continue;
    const video = registerVideo(parsed);
    if (video) {
      iframe.replaceWith(createFacadeElement(doc, video));
    } else {
      iframe.remove();
    }
  }

  // 2. Replace <video> tags with facade cards
  const videoEls = Array.from(doc.querySelectorAll('video'));
  for (const el of videoEls) {
    const src = el.getAttribute('src') || el.querySelector('source')?.getAttribute('src') || '';
    if (!src) continue;
    const parsed = parseVideoUrl(src) ?? {
      platform: 'direct' as const,
      platformLabel: '视频',
      title: '内嵌视频',
      embedType: 'video' as const,
      embedUrl: src,
      sourceUrl: src
    };
    const video = registerVideo(parsed);
    if (video) {
      el.replaceWith(createFacadeElement(doc, video));
    }
  }

  // 3. Detect video links (<a href="...">)
  const links = Array.from(doc.querySelectorAll('a[href]'));
  for (const a of links) {
    const href = a.getAttribute('href') || '';
    const linkText = (a.textContent || '').trim();
    const labelHint = isUrlLikeText(linkText) ? '' : linkText;
    const parsed = parseVideoUrl(href, labelHint);
    if (!parsed) continue;

    const video = registerVideo(parsed);
    if (!video) continue;

    const facade = createFacadeElement(doc, video);
    const parent = a.parentElement;
    const parentText = (parent?.textContent || '').trim();
    const isStandaloneInBlock =
      parent &&
      ['P', 'DIV', 'LI', 'BLOCKQUOTE'].includes(parent.tagName) &&
      parentText === linkText;

    if (isStandaloneInBlock || isUrlLikeText(linkText)) {
      if (isStandaloneInBlock) {
        parent.replaceWith(facade);
      } else {
        a.replaceWith(facade);
      }
    } else {
      const container = a.closest('p, li, blockquote, div') || a;
      container.insertAdjacentElement('afterend', facade);
    }
  }

  return { html: doc.body.innerHTML, videos };
}
