import { parseHTML } from 'linkedom';
import type { ContentCleanupMode } from './types.js';

export const CONTENT_CLEANUP_MODES: readonly ContentCleanupMode[] = ['off', 'mark', 'remove'];
export const DEFAULT_CONTENT_CLEANUP_MODE: ContentCleanupMode = 'mark';
export const TAIL_MARK_CLASS = 'rs-tail-mark';

export function normalizeContentCleanupMode(raw: unknown): ContentCleanupMode | null {
  return raw === 'off' || raw === 'mark' || raw === 'remove' ? raw : null;
}

// B: built-in boilerplate templates matched against the text of a trailing block.
const TAIL_TEMPLATE_PATTERNS: RegExp[] = [
  /版权归原作者/,
  /本文(?:内容)?(?:来自|来源于|转载自|整理自)/,
  /转载请注明(?:出处|来源|作者)?/,
  /^原文[：:]\s*https?:\/\//i,
  /^相关链接[：:]?$/,
  /(?:扫码|扫描二维码|长按二维码|识别二维码)[\s\S]{0,24}(?:关注|公众号)/,
  /(?:关注|星标)[\s\S]{0,12}(?:公众号|我们)/,
  /^请务必在总结开头增加这段话/,
  /第三方\s*AI\s*基于[\s\S]{0,40}(?:观点和立场|总结|提炼)/,
  /^(?:分享|点赞|在看|转发|往期推荐|推荐阅读|延伸阅读|相关阅读)[\s:：]*$/
];

// C: heuristic signals for boilerplate that is not in the template list.
// A candidate must carry a strong "attribution / boilerplate" signal first, plus either a
// weak secondary signal or a URL. Plain phrases like "本文…AI…观点" must not trigger.
const TAIL_STRONG_SIGNAL =
  /版权|原作者|侵权|侵删|转载|出处|原文|公众号|扫码|二维码|星标|免责|声明|请务必在总结开头|观点和立场/;
const TAIL_WEAK_SIGNAL =
  /本文|来源|网络|关注|分享|点赞|在看|转发|AI|仅供|偏差|校验|推荐阅读|往期/;
const TAIL_URL_SIGNAL = /https?:\/\//i;
const QUICK_HINT =
  /版权|原作者|侵权|转载|出处|原文|本文|来源|网络|公众号|扫码|二维码|关注|星标|声明|免责|请务必|分享|点赞|在看|转发|往期|推荐阅读|AI/i;

const MAX_CANDIDATE_TEXT_LEN = 200;
const MAX_CANDIDATE_RATIO = 0.3;
const MIN_ARTICLE_TEXT_FOR_RATIO = 400;
const MAX_TAIL_MATCHES = 2;
const MAX_UNITS_INSPECTED = 6;

const CONTAINER_TAGS = new Set(['DIV', 'SECTION', 'ARTICLE', 'MAIN', 'ASIDE', 'BLOCKQUOTE', 'LI', 'FIGURE', 'TD']);
const NON_TEXT_BLOCK_TAGS = new Set([
  'UL', 'OL', 'TABLE', 'PRE', 'HR', 'H1', 'H2', 'H3', 'H4', 'H5', 'H6',
  'IMG', 'VIDEO', 'IFRAME', 'AUDIO', 'PICTURE', 'SVG', 'CANVAS', 'FIGURE'
]);
const INLINE_TAGS = new Set([
  'A', 'SPAN', 'STRONG', 'B', 'EM', 'I', 'U', 'S', 'DEL', 'INS', 'SUB', 'SUP', 'MARK',
  'SMALL', 'BIG', 'CODE', 'BR', 'FONT', 'LABEL', 'TIME', 'ABBR', 'CITE', 'Q'
]);
const MEDIA_OR_HEADING_SELECTOR =
  'img, video, iframe, audio, picture, svg, canvas, table, pre, h1, h2, h3, h4, h5, h6';

interface TailUnit {
  kind: 'element' | 'inline-run';
  nodes: any[];
  text: string;
}

function isIgnorable(node: any): boolean {
  if (!node) return true;
  if (node.nodeType === 3) return !String(node.textContent || '').trim();
  if (node.nodeType === 8) return true; // comment
  if (node.nodeType !== 1) return true;
  const tag = String(node.nodeName || '').toUpperCase();
  return tag === 'BR' || tag === 'SCRIPT' || tag === 'STYLE';
}

function isMarkedDel(node: any): boolean {
  if (!node || node.nodeType !== 1) return false;
  const tag = String(node.nodeName || '').toUpperCase();
  return tag === 'DEL' && Boolean(node.getAttribute && String(node.getAttribute('class') || '').includes(TAIL_MARK_CLASS));
}

function tagOf(node: any): string {
  return String(node?.nodeName || '').toUpperCase();
}

function isInlineNode(node: any): boolean {
  if (!node) return false;
  if (node.nodeType === 3) return true;
  if (node.nodeType !== 1) return false;
  return INLINE_TAGS.has(tagOf(node));
}

function hasBlockChild(el: any): boolean {
  const children = el?.childNodes || [];
  for (let i = 0; i < children.length; i += 1) {
    const ch = children[i];
    if (ch.nodeType === 1 && !INLINE_TAGS.has(tagOf(ch))) return true;
  }
  return false;
}

function pushTailUnits(parent: any, out: TailUnit[], depth = 0): void {
  const children = Array.from(parent?.childNodes || []) as any[];
  let i = children.length - 1;
  while (i >= 0 && out.length < MAX_UNITS_INSPECTED) {
    const node = children[i];
    if (isMarkedDel(node) || isIgnorable(node)) {
      i -= 1;
      continue;
    }
    if (isInlineNode(node)) {
      const run: any[] = [];
      let j = i;
      while (
        j >= 0 &&
        !isMarkedDel(children[j]) &&
        (isInlineNode(children[j]) || isIgnorable(children[j]))
      ) {
        run.unshift(children[j]);
        j -= 1;
      }
      out.push({
        kind: 'inline-run',
        nodes: run,
        text: run.map((n) => String(n.textContent || '')).join('')
      });
      i = j;
      continue;
    }
    const el = node;
    if (depth < 2 && CONTAINER_TAGS.has(tagOf(el)) && hasBlockChild(el)) {
      const before = out.length;
      pushTailUnits(el, out, depth + 1);
      if (out.length > before) {
        i -= 1;
        continue;
      }
    }
    out.push({ kind: 'element', nodes: [el], text: String(el.textContent || '') });
    i -= 1;
  }
}

export function isTailBoilerplateText(rawText: string, totalTextLen: number): boolean {
  const t = rawText.replace(/\s+/g, ' ').trim();
  if (!t) return false;
  if (t.length > MAX_CANDIDATE_TEXT_LEN) return false;
  if (totalTextLen >= MIN_ARTICLE_TEXT_FOR_RATIO && t.length > totalTextLen * MAX_CANDIDATE_RATIO) {
    return false;
  }
  if (TAIL_TEMPLATE_PATTERNS.some((re) => re.test(t))) return true;
  if (t.length > 160) return false;
  if (!TAIL_STRONG_SIGNAL.test(t)) return false;
  if (TAIL_WEAK_SIGNAL.test(t)) return true;
  if (TAIL_URL_SIGNAL.test(t)) return true;
  return false;
}

function unitHasStructuralRisk(unit: TailUnit): boolean {
  if (unit.kind !== 'element') {
    return unit.nodes.some(
      (n) => n.nodeType === 1 && ['IMG', 'VIDEO', 'IFRAME', 'AUDIO', 'PICTURE', 'TABLE', 'PRE'].includes(tagOf(n))
    );
  }
  const el = unit.nodes[0];
  if (NON_TEXT_BLOCK_TAGS.has(tagOf(el))) return true;
  if (el.querySelector && el.querySelector(MEDIA_OR_HEADING_SELECTOR)) return true;
  return false;
}

function wrapUnitWithMark(unit: TailUnit, doc: any): boolean {
  const first = unit.nodes.find((n) => n.parentNode);
  if (!first || !first.parentNode) return false;
  // Do not re-wrap content that already lives inside a previous mark.
  let ancestor = first.parentNode;
  while (ancestor) {
    if (isMarkedDel(ancestor)) return false;
    ancestor = ancestor.parentNode;
  }
  const del = doc.createElement('del');
  del.setAttribute('class', TAIL_MARK_CLASS);
  first.parentNode.insertBefore(del, first);
  for (const node of unit.nodes) {
    del.appendChild(node);
  }
  return true;
}

function removeUnit(unit: TailUnit): boolean {
  let removed = false;
  for (const node of unit.nodes) {
    if (node.parentNode) {
      node.parentNode.removeChild(node);
      removed = true;
    }
  }
  return removed;
}

export function cleanArticleHtml(html: string, mode: ContentCleanupMode): string {
  if (!html || !html.trim() || mode === 'off') return html;
  // Cheap pre-check: most articles never mention any trailer vocabulary at all.
  if (!QUICK_HINT.test(html)) return html;
  try {
    const wrapped = `<!doctype html><html><body>${html}</body></html>`;
    const { document } = parseHTML(wrapped) as unknown as { document: any };
    const body = document.body;
    if (!body) return html;
    const totalTextLen = String(body.textContent || '').replace(/\s+/g, ' ').trim().length;
    const units: TailUnit[] = [];
    pushTailUnits(body, units);

    let matched = 0;
    let changed = false;
    for (const unit of units) {
      const normalized = unit.text.replace(/\s+/g, ' ').trim();
      if (!normalized) continue;
      if (unitHasStructuralRisk(unit)) break;
      if (!isTailBoilerplateText(normalized, totalTextLen)) break;
      const ok = mode === 'mark' ? wrapUnitWithMark(unit, document) : removeUnit(unit);
      if (ok) {
        matched += 1;
        changed = true;
      }
      if (matched >= MAX_TAIL_MATCHES) break;
    }
    if (!changed) return html;
    return String(body.innerHTML || html);
  } catch {
    return html;
  }
}
