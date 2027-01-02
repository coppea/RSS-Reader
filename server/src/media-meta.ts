const HAS_VIDEO_RE =
  /(?:bilibili\.com\/video\/|player\.bilibili\.com|youtube\.com\/watch|youtu\.be\/|youtube\.com\/embed\/|vimeo\.com\/|<video|\.mp4|\.webm)/i;

const SKIP_THUMB_RE =
  /(?:zw\.png|blank\.gif|spacer|pixel|tracking|favicon|1x1|\.svg(?:\?|$))/i;

const EMOJI_URL_STRONG_RE =
  /(?:^|[/_.-])(?:emoji|emojis|twemoji|smiley|smilies|emoticon|emoticons|biaoqing)(?:[/_.-]|$)|face\.t\.sinajs\.cn|\/ugc\/images\/face\/|\/images\/smilies\/|\/images\/emoji\/|\/expression\//i;

const EMOJI_URL_WEAK_RE = /\/(?:face|faces|icon|icons)\//i;

const EMOJI_ALT_RE = /^(?:\[[^\]]{1,12}\]|:[a-z0-9_+-]{1,32}:)$/i;

const WIDTH_ATTR_RE = /(?:^|\s)width\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`/]+))/i;
const HEIGHT_ATTR_RE = /(?:^|\s)height\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`/]+))/i;
const ALT_ATTR_RE = /(?:^|\s)alt\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`/]+))/i;

function parseImgDim(attrs: string, name: 'width' | 'height'): number | null {
  const re = name === 'width' ? WIDTH_ATTR_RE : HEIGHT_ATTR_RE;
  const match = attrs.match(re);
  const raw = (match?.[1] ?? match?.[2] ?? match?.[3] ?? '').trim().toLowerCase();
  if (!raw || raw.endsWith('%')) return null;
  const normalized = raw.endsWith('px') ? raw.slice(0, -2).trim() : raw;
  const num = Number(normalized);
  return Number.isFinite(num) && num > 0 ? num : null;
}

function parseImgAlt(attrs: string): string {
  const match = attrs.match(ALT_ATTR_RE);
  return (match?.[1] ?? match?.[2] ?? match?.[3] ?? '').trim();
}

export function detectHasVideo(...htmls: Array<string | null | undefined>): boolean {
  for (const html of htmls) {
    if (html && HAS_VIDEO_RE.test(html)) return true;
  }
  return false;
}

export function extractFirstThumbnailUrl(html: string | null | undefined): string | null {
  if (!html) return null;
  const imgRe = /<img\b([^>]*)>/gi;
  let match: RegExpExecArray | null;

  while ((match = imgRe.exec(html)) !== null) {
    const attrs = match[1] || '';
    const srcMatch = attrs.match(/\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i);
    const rawSrc = (srcMatch?.[1] ?? srcMatch?.[2] ?? srcMatch?.[3] ?? '').trim();
    if (!rawSrc || rawSrc.startsWith('data:') || rawSrc.startsWith('/img?')) continue;
    if (!rawSrc.startsWith('http://') && !rawSrc.startsWith('https://')) continue;
    if (SKIP_THUMB_RE.test(rawSrc)) continue;

    // Skip tracking pixels, tiny icons, and inline emoji dimensions
    const w = parseImgDim(attrs, 'width');
    const h = parseImgDim(attrs, 'height');
    if ((w !== null && w <= 48) || (h !== null && h <= 48)) continue;

    // Skip known emoji image paths
    if (EMOJI_URL_STRONG_RE.test(rawSrc)) continue;
    if (EMOJI_URL_WEAK_RE.test(rawSrc) && EMOJI_ALT_RE.test(parseImgAlt(attrs))) continue;

    try {
      if (!new URL(rawSrc).hostname) continue;
    } catch {
      continue;
    }

    return rawSrc;
  }

  return null;
}

export function computeEntryMediaMeta(
  feedHtml: string | null | undefined,
  extractedHtml?: string | null
): { hasVideo: number; thumbnailRawUrl: string | null } {
  return {
    hasVideo: detectHasVideo(feedHtml, extractedHtml) ? 1 : 0,
    thumbnailRawUrl: extractFirstThumbnailUrl(extractedHtml) ?? extractFirstThumbnailUrl(feedHtml)
  };
}
