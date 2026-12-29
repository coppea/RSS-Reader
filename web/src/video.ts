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

function createFacadeElement(doc: Document, video: DetectedVideo): HTMLElement {
  const wrapper = doc.createElement('div');
  wrapper.className = 'video-facade';
  wrapper.setAttribute('data-video-id', video.id);
  wrapper.setAttribute('data-embed-type', video.embedType);
  wrapper.setAttribute('data-embed-url', video.embedUrl);
  wrapper.setAttribute('data-video-title', video.title || `${video.platformLabel} 视频`);
  if (video.sourceUrl) {
    wrapper.setAttribute('data-source-url', video.sourceUrl);
  }

  const btn = doc.createElement('button');
  btn.type = 'button';
  btn.className = 'video-facade-btn';
  btn.setAttribute('aria-label', `点击播放 ${video.title || video.platformLabel}`);

  const play = doc.createElement('span');
  play.className = 'video-facade-play';
  play.setAttribute('aria-hidden', 'true');
  btn.appendChild(play);

  const meta = doc.createElement('span');
  meta.className = 'video-facade-meta';

  const badge = doc.createElement('span');
  badge.className = 'video-facade-badge';
  badge.textContent = video.platformLabel;
  meta.appendChild(badge);

  const title = doc.createElement('span');
  title.className = 'video-facade-title';
  title.textContent = video.title || `${video.platformLabel} 视频`;
  meta.appendChild(title);

  const hint = doc.createElement('span');
  hint.className = 'video-facade-hint';
  hint.textContent = '点击加载播放器';
  meta.appendChild(hint);

  btn.appendChild(meta);
  wrapper.appendChild(btn);

  if (video.sourceUrl) {
    const ext = doc.createElement('a');
    ext.className = 'video-facade-ext';
    ext.setAttribute('href', video.sourceUrl);
    ext.setAttribute('target', '_blank');
    ext.setAttribute('rel', 'noopener noreferrer');
    ext.textContent = '原站打开';
    wrapper.appendChild(ext);
  }

  return wrapper;
}

export function mountVideoPlayer(facade: HTMLElement): boolean {
  const embedUrl = (facade.getAttribute('data-embed-url') || '').trim();
  if (!/^https?:\/\//i.test(embedUrl)) return false;

  const doc = facade.ownerDocument;
  const embedType = facade.getAttribute('data-embed-type') === 'video' ? 'video' : 'iframe';
  const videoId = facade.getAttribute('data-video-id') || '';
  const title = facade.getAttribute('data-video-title') || '视频';

  const wrapper = doc.createElement('div');
  wrapper.className = 'video-inline-player';
  if (videoId) wrapper.setAttribute('data-video-id', videoId);

  if (embedType === 'video') {
    const vid = doc.createElement('video');
    vid.setAttribute('src', embedUrl);
    vid.setAttribute('controls', '');
    vid.setAttribute('playsinline', '');
    vid.setAttribute('preload', 'metadata');
    wrapper.appendChild(vid);
  } else {
    const iframe = doc.createElement('iframe');
    iframe.setAttribute('src', embedUrl);
    iframe.setAttribute('title', title);
    iframe.setAttribute('allowfullscreen', '');
    iframe.setAttribute('allow', 'autoplay; fullscreen; picture-in-picture; encrypted-media');
    iframe.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
    wrapper.appendChild(iframe);
  }

  facade.replaceWith(wrapper);
  return true;
}

function isUrlLikeText(text: string): boolean {
  const t = text.trim();
  return /^https?:\/\//i.test(t) || t.length === 0;
}

export function transformVideosInDocument(doc: Document): DetectedVideo[] {
  const videos: DetectedVideo[] = [];
  const seenEmbedUrls = new Set<string>();

  const registerVideo = (info: Omit<DetectedVideo, 'id'>): DetectedVideo | null => {
    if (seenEmbedUrls.has(info.embedUrl)) return null;
    seenEmbedUrls.add(info.embedUrl);
    const v: DetectedVideo = { ...info, id: `v-${videos.length}` };
    videos.push(v);
    return v;
  };

  // 1. Replace whitelisted <iframe> players with normalized inline embeds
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

  // 2. Replace <video> tags with native inline players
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
    if (a.closest('.video-facade')) continue;
    const href = a.getAttribute('href') || '';
    const linkText = (a.textContent || '').trim();
    const labelHint = isUrlLikeText(linkText) ? '' : linkText;
    const parsed = parseVideoUrl(href, labelHint);
    if (!parsed) continue;

    const video = registerVideo(parsed);
    if (!video) continue;

    const player = createFacadeElement(doc, video);
    const parent = a.parentElement;
    const parentText = (parent?.textContent || '').trim();
    const isStandaloneInBlock =
      parent &&
      ['P', 'DIV', 'LI', 'BLOCKQUOTE'].includes(parent.tagName) &&
      parentText === linkText;

    if (isStandaloneInBlock || isUrlLikeText(linkText)) {
      if (isStandaloneInBlock) {
        parent.replaceWith(player);
      } else {
        a.replaceWith(player);
      }
    } else {
      const container = a.closest('p, li, blockquote, div') || a;
      container.insertAdjacentElement('afterend', player);
    }
  }

  return videos;
}

export function transformArticleVideos(html: string): { html: string; videos: DetectedVideo[] } {
  if (!html) return { html: '', videos: [] };
  if (typeof DOMParser === 'undefined') return { html, videos: [] };

  const parser = new DOMParser();
  const doc = parser.parseFromString(`<!doctype html><html><body>${html}</body></html>`, 'text/html');
  const videos = transformVideosInDocument(doc);
  return { html: doc.body.innerHTML, videos };
}
