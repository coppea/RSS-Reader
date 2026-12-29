const HAS_VIDEO_RE =
  /(?:bilibili\.com\/video\/|player\.bilibili\.com|youtube\.com\/watch|youtu\.be\/|youtube\.com\/embed\/|vimeo\.com\/|<video|\.mp4|\.webm)/i;

const SKIP_THUMB_RE =
  /(?:zw\.png|blank\.gif|spacer|pixel|tracking|favicon|1x1|\.svg(?:\?|$))/i;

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

    // Skip 1px tracking pixels
    if (/\b(?:width|height)\s*=\s*["']?1(?:px)?["']?(?:\s|\/|$)/i.test(attrs)) continue;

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
