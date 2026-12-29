import { parentPort } from 'node:worker_threads';
import { Readability } from '@mozilla/readability';
import { Defuddle } from 'defuddle/node';
import { parseHTML } from 'linkedom';
import sanitizeHtml from 'sanitize-html';

export interface ExtractTask {
  html: string;
  url: string;
  mode: 'extract' | 'sanitize';
}

export interface ExtractResult {
  html: string;
  plainText: string;
  method: 'defuddle' | 'readability' | 'sanitize' | 'raw';
  title?: string;
  author?: string | null;
}

const LAZY_IMG_ATTRS = ['data-src', 'data-original', 'data-actualsrc', 'data-lazy-src', 'data-original-src'];

function resolveRelativeUrl(raw: string, base: string): string {
  const s = raw.trim();
  if (!s) return '';
  if (s.startsWith('data:') || s.startsWith('#') || s.startsWith('mailto:')) return s;
  if (s.startsWith('//')) {
    try {
      return `${new URL(base).protocol}${s}`;
    } catch {
      return `https:${s}`;
    }
  }
  try {
    return new URL(s, base).toString();
  } catch {
    return s;
  }
}

function normalizeDomMedia(doc: Document, baseUrl: string): void {
  const imgs = doc.querySelectorAll('img');
  for (const img of imgs) {
    let bestSrc = img.getAttribute('src') || '';
    const looksPlaceholder = !bestSrc || bestSrc.startsWith('data:image/svg') || bestSrc.startsWith('data:image/gif');
    if (looksPlaceholder) {
      for (const attr of LAZY_IMG_ATTRS) {
        const cand = img.getAttribute(attr);
        if (cand && cand.trim()) {
          bestSrc = cand.trim();
          break;
        }
      }
    }
    // Strip 1x1 tracking pixels
    const w = img.getAttribute('width');
    const h = img.getAttribute('height');
    if (w === '1' && h === '1') {
      img.remove();
      continue;
    }
    if (bestSrc) {
      img.setAttribute('src', resolveRelativeUrl(bestSrc, baseUrl));
    }
    img.removeAttribute('srcset');
    img.removeAttribute('loading');
  }

  const links = doc.querySelectorAll('a');
  for (const a of links) {
    const href = a.getAttribute('href');
    if (href) {
      a.setAttribute('href', resolveRelativeUrl(href, baseUrl));
    }
  }
}

const ALLOWED_IFRAME_HOSTS = [
  'player.bilibili.com',
  'www.youtube.com',
  'www.youtube-nocookie.com',
  'youtube.com',
  'player.vimeo.com',
  'v.qq.com',
  'player.youku.com',
  'www.ixigua.com'
];

function disableAutoplayInUrl(rawUrl: string | undefined): string {
  if (!rawUrl) return '';
  try {
    const u = new URL(rawUrl);
    if (u.searchParams.has('autoplay')) {
      u.searchParams.set('autoplay', '0');
    }
    return u.toString();
  } catch {
    return rawUrl.replace(/([?&])autoplay=1\b/gi, '$1autoplay=0');
  }
}

const HTML_ENTITY_MAP: Record<string, string> = {
  nbsp: ' ',
  amp: '&',
  lt: '<',
  gt: '>',
  quot: '"',
  apos: "'",
  '#39': "'"
};

function htmlToPlainText(html: string): string {
  if (!html) return '';
  return html
    .replace(/<\/(?:p|div|li|h[1-6]|blockquote|tr|figcaption|td|th)\s*>/gi, ' ')
    .replace(/<br\s*\/?>/gi, ' ')
    .replace(/<[^>]+>/g, '')
    .replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (match, entity: string) => {
      const lower = entity.toLowerCase();
      if (lower in HTML_ENTITY_MAP) return HTML_ENTITY_MAP[lower];
      if (lower.startsWith('#x')) {
        const code = parseInt(lower.slice(2), 16);
        return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
      }
      if (lower.startsWith('#')) {
        const code = parseInt(lower.slice(1), 10);
        return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
      }
      return match;
    })
    .replace(/\s+/g, ' ')
    .trim();
}

export function sanitizeReaderHtml(dirtyHtml: string): { html: string; plainText: string } {
  const html = sanitizeHtml(dirtyHtml, {
    allowedTags: [
      'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
      'p', 'br', 'hr', 'div', 'span',
      'ul', 'ol', 'li',
      'blockquote', 'pre', 'code',
      'strong', 'b', 'em', 'i', 'u', 's', 'del', 'sub', 'sup', 'mark',
      'a', 'img', 'figure', 'figcaption',
      'table', 'thead', 'tbody', 'tfoot', 'tr', 'th', 'td',
      'iframe', 'video', 'audio', 'source'
    ],
    allowedIframeHostnames: ALLOWED_IFRAME_HOSTS,
    allowedAttributes: {
      a: ['href', 'title', 'target', 'rel'],
      img: ['src', 'alt', 'title', 'width', 'height'],
      code: ['class'],
      pre: ['class'],
      th: ['colspan', 'rowspan'],
      td: ['colspan', 'rowspan'],
      iframe: ['src', 'title', 'allow', 'allowfullscreen', 'loading', 'referrerpolicy'],
      video: ['src', 'poster', 'controls', 'playsinline', 'preload', 'width', 'height'],
      audio: ['src', 'controls', 'preload'],
      source: ['src', 'type']
    },
    allowedSchemes: ['http', 'https', 'mailto'],
    allowedSchemesByTag: {
      img: ['http', 'https'],
      iframe: ['http', 'https'],
      video: ['http', 'https'],
      audio: ['http', 'https'],
      source: ['http', 'https']
    },
    transformTags: {
      a: (tagName, attribs) => ({
        tagName,
        attribs: {
          ...attribs,
          target: '_blank',
          rel: 'noopener noreferrer'
        }
      }),
      iframe: (tagName, attribs) => ({
        tagName,
        attribs: {
          ...attribs,
          src: disableAutoplayInUrl(attribs.src),
          loading: 'lazy',
          allowfullscreen: 'true',
          referrerpolicy: 'strict-origin-when-cross-origin',
          allow: 'fullscreen; picture-in-picture; encrypted-media'
        }
      }),
      video: (tagName, attribs) => {
        const { autoplay: _drop, ...rest } = attribs;
        return {
          tagName,
          attribs: {
            ...rest,
            controls: '',
            playsinline: '',
            preload: 'metadata'
          }
        };
      },
      audio: (tagName, attribs) => {
        const { autoplay: _drop, ...rest } = attribs;
        return {
          tagName,
          attribs: {
            ...rest,
            controls: '',
            preload: 'metadata'
          }
        };
      }
    },
    disallowedTagsMode: 'discard'
  });

  const plainText = htmlToPlainText(html);

  return { html, plainText };
}

function hasEmbeddedMedia(html: string): boolean {
  return /<(?:iframe|video|img)\b/i.test(html);
}

export async function runExtraction(task: ExtractTask): Promise<ExtractResult> {
  const { html, url, mode } = task;
  if (!html || !html.trim()) {
    return { html: '', plainText: '', method: mode === 'sanitize' ? 'sanitize' : 'raw' };
  }

  if (mode === 'sanitize') {
    const wrapped = `<!doctype html><html><body>${html}</body></html>`;
    const { document } = parseHTML(wrapped);
    normalizeDomMedia(document as unknown as Document, url);
    const cleaned = sanitizeReaderHtml((document as unknown as Document).body.innerHTML);
    return { ...cleaned, method: 'sanitize' };
  }

  // Full-article extraction: defuddle (primary) -> Mozilla Readability (fallback)
  const docHtml = html.includes('<html') ? html : `<!doctype html><html><body>${html}</body></html>`;
  const { document } = parseHTML(docHtml);
  normalizeDomMedia(document as unknown as Document, url);
  const docTitle = ((document as unknown as Document).title || '').replace(/\s+/g, ' ').trim();

  // 1. Try Defuddle
  try {
    const result = await Defuddle(document as unknown as Document, url, {
      removeExactSelectors: true,
      removePartialSelectors: true
    });
    if (result && result.content) {
      const cleaned = sanitizeReaderHtml(result.content);
      if (cleaned.plainText.length >= 80 || hasEmbeddedMedia(cleaned.html)) {
        const title = (result.title || '').replace(/\s+/g, ' ').trim() || docTitle || undefined;
        const author = (result.author || '').replace(/\s+/g, ' ').trim() || null;
        return { ...cleaned, method: 'defuddle', title, author };
      }
    }
  } catch {
    // Fallback to Readability below
  }

  // 2. Fallback to Mozilla Readability on a fresh DOM
  try {
    const { document: doc2 } = parseHTML(docHtml);
    normalizeDomMedia(doc2 as unknown as Document, url);
    const reader = new Readability(doc2 as unknown as Document);
    const article = reader.parse();
    if (article && article.content) {
      const cleaned = sanitizeReaderHtml(article.content);
      if (cleaned.plainText.length >= 40) {
        const title = (article.title || '').replace(/\s+/g, ' ').trim() || docTitle || undefined;
        const author = (article.byline || '').replace(/\s+/g, ' ').trim() || null;
        return { ...cleaned, method: 'readability', title, author };
      }
    }
  } catch {
    // Fall through
  }

  // 3. Final fallback: sanitize body HTML directly
  const cleaned = sanitizeReaderHtml((document as unknown as Document).body?.innerHTML || html);
  return { ...cleaned, method: 'raw', title: docTitle || undefined, author: null };
}

if (parentPort) {
  parentPort.on('message', async (msg: ExtractTask | { taskId?: number; task?: ExtractTask }) => {
    const isWrapped = msg && typeof msg === 'object' && 'task' in msg && msg.task;
    const taskId = isWrapped ? msg.taskId : undefined;
    const task = (isWrapped ? msg.task : msg) as ExtractTask;
    try {
      const res = await runExtraction(task);
      parentPort!.postMessage(
        taskId !== undefined ? { taskId, ok: true, result: res } : { ok: true, result: res }
      );
    } catch (err) {
      const error = err instanceof Error ? err.message : String(err);
      parentPort!.postMessage(
        taskId !== undefined ? { taskId, ok: false, error } : { ok: false, error }
      );
    }
  });
}
