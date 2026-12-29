import type { AiTranslateMode } from '@rss-reader/shared';
import { transformVideosInDocument } from './video';

export interface TranslatableBlock {
  id: string;
  text: string;
}

const CANDIDATE_SELECTOR = 'p, h1, h2, h3, h4, h5, h6, li, blockquote, figcaption, td, th';
const SKIP_ANCESTOR_SELECTOR = 'pre, code, script, style, svg, .video-inline-player, .video-facade';
const BLOCK_DESCENDANT_SELECTOR = 'p, h1, h2, h3, h4, h5, h6, li, blockquote, table, pre, .video-inline-player, .video-facade';
const MEDIA_TAGS = new Set(['IMG', 'PICTURE', 'VIDEO', 'IFRAME', 'FIGURE', 'AUDIO']);
const PURE_SYMBOL_RE = /^[\d\s.,:%$€¥£+\-*/=<>()[\]{}|\\/_~!?@#&^'"`·—–…]+$/;
const PURE_URL_RE = /^https?:\/\/\S+$/i;

function annotateDocumentInPlace(doc: Document): TranslatableBlock[] {
  // Force all external HTTP(S) links to open in a new tab so standalone PWA reading isn't hijacked
  for (const anchor of doc.body.querySelectorAll('a[href]')) {
    const href = (anchor.getAttribute('href') || '').trim();
    if (/^https?:\/\//i.test(href)) {
      anchor.setAttribute('target', '_blank');
      anchor.setAttribute('rel', 'noopener noreferrer');
    }
  }

  // Decode article images asynchronously; lazy-load all images after the first above-the-fold image
  doc.body.querySelectorAll('img').forEach((img, idx) => {
    img.setAttribute('decoding', 'async');
    if (idx >= 1 && !img.getAttribute('loading')) {
      img.setAttribute('loading', 'lazy');
    }
  });

  const candidates = doc.body.querySelectorAll(CANDIDATE_SELECTOR);
  const blocks: TranslatableBlock[] = [];
  let idx = 0;

  for (const el of candidates) {
    if (el.closest(SKIP_ANCESTOR_SELECTOR)) continue;
    if (el.querySelector(BLOCK_DESCENDANT_SELECTOR)) continue;

    const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
    if (text.length < 4) continue;
    if (PURE_URL_RE.test(text) || PURE_SYMBOL_RE.test(text)) continue;

    const id = `b${idx++}`;
    el.setAttribute('data-tr-id', id);
    blocks.push({ id, text: text.slice(0, 4000) });
  }

  return blocks;
}

/**
 * Single-pass HTML pipeline: transforms video links/embeds, hardens external links,
 * applies lazy image attributes, and annotates translatable leaf blocks in one DOMParser pass.
 */
export function prepareArticleHtml(html: string): { html: string; blocks: TranslatableBlock[] } {
  if (!html || typeof DOMParser === 'undefined') {
    return { html, blocks: [] };
  }
  const doc = new DOMParser().parseFromString(`<!doctype html><html><body>${html}</body></html>`, 'text/html');
  transformVideosInDocument(doc);
  const blocks = annotateDocumentInPlace(doc);
  return { html: doc.body.innerHTML, blocks };
}

export function annotateTranslatableHtml(html: string): { html: string; blocks: TranslatableBlock[] } {
  if (!html || typeof DOMParser === 'undefined') {
    return { html, blocks: [] };
  }
  const doc = new DOMParser().parseFromString(html, 'text/html');
  const blocks = annotateDocumentInPlace(doc);
  return { html: doc.body.innerHTML, blocks };
}

function applyTranslationToNode(el: HTMLElement, translated: string | undefined): void {
  if (!translated) {
    el.removeAttribute('data-tr-has');
    const existingTr = el.querySelector(':scope > .tr-text');
    if (existingTr) existingTr.remove();
    return;
  }

  el.setAttribute('data-tr-has', '1');

  // Wrap original non-media child nodes once so "translated" mode hides only text, never images/videos
  let origWrap = el.querySelector<HTMLElement>(':scope > .tr-orig');
  if (!origWrap) {
    origWrap = document.createElement('span');
    origWrap.className = 'tr-orig';
    const toMove: ChildNode[] = [];
    for (const child of Array.from(el.childNodes)) {
      if (child.nodeType === 1 && MEDIA_TAGS.has((child as Element).tagName)) {
        continue;
      }
      if (child.nodeType === 1 && (child as Element).classList.contains('tr-text')) {
        continue;
      }
      toMove.push(child);
    }
    if (toMove.length > 0) {
      const firstNonMedia = toMove[0];
      el.insertBefore(origWrap, firstNonMedia);
      for (const node of toMove) {
        origWrap.appendChild(node);
      }
    } else {
      el.appendChild(origWrap);
    }
  }

  let trEl = el.querySelector<HTMLElement>(':scope > .tr-text');
  if (!trEl) {
    trEl = document.createElement('span');
    trEl.className = 'tr-text';
    el.appendChild(trEl);
  }
  trEl.textContent = translated;
}

export function applySingleTranslationToContainer(
  container: HTMLElement | null,
  id: string,
  translated: string,
  mode: AiTranslateMode
): void {
  if (!container) return;
  container.dataset.trMode = mode;
  const safeId = typeof CSS !== 'undefined' && typeof CSS.escape === 'function'
    ? CSS.escape(id)
    : id.replace(/[^a-zA-Z0-9_-]/g, '');
  const el = container.querySelector<HTMLElement>(`[data-tr-id="${safeId}"]`);
  if (el) applyTranslationToNode(el, translated);
}

export function applyTranslationsToContainer(
  container: HTMLElement | null,
  translations: Record<string, string>,
  mode: AiTranslateMode
): void {
  if (!container) return;
  container.dataset.trMode = mode;

  const nodes = container.querySelectorAll<HTMLElement>('[data-tr-id]');
  for (const el of nodes) {
    const id = el.dataset.trId;
    applyTranslationToNode(el, id ? translations[id] : undefined);
  }
}
