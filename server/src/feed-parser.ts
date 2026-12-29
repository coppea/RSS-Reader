import crypto from 'node:crypto';
import { XMLParser } from 'fast-xml-parser';
import iconv from 'iconv-lite';

export interface ParsedFeedItem {
  guid: string;
  url: string;
  title: string;
  author: string | null;
  publishedAt: number;
  rawHtml: string;
  contentHash: string;
}

export interface ParsedFeed {
  title: string;
  siteUrl: string;
  iconUrl: string | null;
  items: ParsedFeedItem[];
}

function normalizeCharset(raw: string | null | undefined): string | null {
  if (!raw) return null;
  const c = raw.trim().replace(/^["']|["']$/g, '').toLowerCase();
  if (!c) return null;
  if (c === 'utf8' || c === 'utf-8') return 'utf-8';
  if (c === 'gb2312' || c === 'gbk' || c === 'cp936' || c === 'x-gbk') return 'gbk';
  if (c === 'gb18030') return 'gb18030';
  if (c === 'big5' || c === 'big-5') return 'big5';
  if (c === 'iso-8859-1' || c === 'latin1') return 'latin1';
  return iconv.encodingExists(c) ? c : null;
}

export function decodeBufferWithCharset(buffer: Buffer, contentType?: string | null): string {
  // 1. Check HTTP Content-Type charset
  let charset: string | null = null;
  if (contentType) {
    const m = contentType.match(/charset\s*=\s*([^\s;]+)/i);
    charset = normalizeCharset(m?.[1]);
  }

  // 2. Peek first 256 ASCII bytes for XML encoding declaration
  const head = buffer.subarray(0, 256).toString('latin1');
  const xmlEnc = head.match(/<\?xml[^>]*encoding\s*=\s*["']([^"']+)["']/i);
  const declaredCharset = normalizeCharset(xmlEnc?.[1]);

  // XML declaration takes precedence when HTTP header omits charset or declares generic UTF-8 on GBK payload
  if (declaredCharset && (!charset || (charset === 'utf-8' && declaredCharset !== 'utf-8'))) {
    charset = declaredCharset;
  }

  // 3. Handle BOM
  if (buffer.length >= 3 && buffer[0] === 0xef && buffer[1] === 0xbb && buffer[2] === 0xbf) {
    return buffer.subarray(3).toString('utf-8');
  }

  const chosen = charset || 'utf-8';
  if (chosen === 'utf-8') {
    const utf8Text = buffer.toString('utf-8');
    // Fallback heuristic if UTF-8 produced replacement chars and GBK decodes cleanly
    const replacementCount = (utf8Text.match(/\uFFFD/g) || []).length;
    if (replacementCount > 2) {
      const gbkText = iconv.decode(buffer, 'gb18030');
      const gbkRepl = (gbkText.match(/\uFFFD/g) || []).length;
      if (gbkRepl < replacementCount) {
        return gbkText;
      }
    }
    return utf8Text;
  }

  if (iconv.encodingExists(chosen)) {
    return iconv.decode(buffer, chosen);
  }
  return buffer.toString('utf-8');
}

function asArray<T>(val: T | T[] | undefined | null): T[] {
  if (val == null) return [];
  return Array.isArray(val) ? val : [val];
}

function textOf(val: unknown): string {
  if (val == null) return '';
  if (typeof val === 'string') return val.trim();
  if (typeof val === 'number' || typeof val === 'boolean') return String(val);
  if (typeof val === 'object') {
    const obj = val as Record<string, unknown>;
    if ('#text' in obj) return textOf(obj['#text']);
    if ('__cdata' in obj) return textOf(obj['__cdata']);
    if ('name' in obj) return textOf(obj['name']);
  }
  return '';
}

function resolveUrl(raw: string, base: string): string {
  const s = raw.trim();
  if (!s) return base;
  try {
    return new URL(s, base).toString();
  } catch {
    return s;
  }
}

function parseTimestamp(raw: string | undefined | null, fetchedAt: number): number {
  if (!raw) return fetchedAt;
  const parsed = Date.parse(raw.trim());
  if (!Number.isFinite(parsed) || parsed <= 0) return fetchedAt;
  // Clamp future dates to fetchedAt so broken RSS clocks cannot pin articles to top forever
  return Math.min(parsed, fetchedAt);
}

function sha256(str: string): string {
  return crypto.createHash('sha256').update(str).digest('hex').slice(0, 32);
}

function pickAtomLink(links: unknown, preferredRel = 'alternate'): string {
  const arr = asArray(links);
  for (const l of arr) {
    if (typeof l === 'string' && l.trim()) return l.trim();
    if (l && typeof l === 'object') {
      const obj = l as Record<string, unknown>;
      const rel = String(obj['@_rel'] ?? 'alternate').toLowerCase();
      const href = String(obj['@_href'] ?? '').trim();
      if (href && rel === preferredRel) return href;
    }
  }
  for (const l of arr) {
    if (l && typeof l === 'object') {
      const href = String((l as Record<string, unknown>)['@_href'] ?? '').trim();
      if (href) return href;
    }
  }
  return '';
}

const xmlParser = new XMLParser({
  ignoreAttributes: false,
  attributeNamePrefix: '@_',
  textNodeName: '#text',
  cdataPropName: '__cdata',
  parseTagValue: false,
  trimValues: false,
  processEntities: true
});

export function parseFeed(buffer: Buffer, feedUrl: string, contentType?: string | null, now = Date.now()): ParsedFeed {
  const text = decodeBufferWithCharset(buffer, contentType).trim();
  if (!text) {
    throw new Error('Empty feed response');
  }

  // JSON Feed 1.0 / 1.1 support
  if (text.startsWith('{') || (contentType && contentType.toLowerCase().includes('json'))) {
    const json = JSON.parse(text) as Record<string, unknown>;
    const siteUrl = resolveUrl(String(json.home_page_url || feedUrl), feedUrl);
    const items: ParsedFeedItem[] = asArray(json.items as unknown[]).map((it) => {
      const item = it as Record<string, unknown>;
      const rawHtml = String(item.content_html || item.content_text || item.summary || '');
      const url = resolveUrl(String(item.url || item.external_url || siteUrl), siteUrl);
      const guid = String(item.id || url || sha256(`${item.title || ''}:${rawHtml.slice(0, 200)}`));
      const title = String(item.title || '').trim() || '(无标题)';
      const authors = asArray(item.authors as unknown[]);
      const firstAuthor = authors[0] && typeof authors[0] === 'object'
        ? String((authors[0] as Record<string, unknown>).name || '')
        : '';
      const author = firstAuthor || (item.author && typeof item.author === 'object' ? String((item.author as Record<string, unknown>).name || '') : '') || null;
      const publishedAt = parseTimestamp(String(item.date_published || item.date_modified || ''), now);
      return {
        guid,
        url,
        title,
        author: author || null,
        publishedAt,
        rawHtml,
        contentHash: sha256(`${title}\n${rawHtml}`)
      };
    });

    return {
      title: String(json.title || new URL(feedUrl).hostname).trim(),
      siteUrl,
      iconUrl: json.icon ? resolveUrl(String(json.icon), siteUrl) : null,
      items
    };
  }

  const doc = xmlParser.parse(text) as Record<string, unknown>;

  // RSS 2.0
  if (doc.rss && typeof doc.rss === 'object') {
    const rss = doc.rss as Record<string, unknown>;
    const channel = (rss.channel ?? {}) as Record<string, unknown>;
    const siteUrl = resolveUrl(textOf(channel.link) || feedUrl, feedUrl);
    const title = textOf(channel.title) || new URL(feedUrl).hostname;
    const imgObj = channel.image as Record<string, unknown> | undefined;
    const iconUrl = imgObj?.url ? resolveUrl(textOf(imgObj.url), siteUrl) : null;

    const items: ParsedFeedItem[] = asArray(channel.item as unknown[]).map((it) => {
      const item = it as Record<string, unknown>;
      const rawHtml =
        textOf(item['content:encoded']) ||
        textOf(item.description) ||
        textOf(item.summary) ||
        '';
      const itemLink = resolveUrl(textOf(item.link) || siteUrl, siteUrl);
      const rawGuid = textOf(item.guid);
      const guid = rawGuid || itemLink || sha256(`${textOf(item.title)}:${rawHtml.slice(0, 200)}`);
      const itemTitle = textOf(item.title) || '(无标题)';
      const author = textOf(item['dc:creator']) || textOf(item.author) || null;
      const pubRaw = textOf(item.pubDate) || textOf(item['dc:date']) || textOf(item.published) || textOf(item.updated);
      const publishedAt = parseTimestamp(pubRaw, now);
      return {
        guid,
        url: itemLink,
        title: itemTitle,
        author,
        publishedAt,
        rawHtml,
        contentHash: sha256(`${itemTitle}\n${rawHtml}`)
      };
    });

    return { title, siteUrl, iconUrl, items };
  }

  // Atom
  if (doc.feed && typeof doc.feed === 'object') {
    const feed = doc.feed as Record<string, unknown>;
    const rawSite = pickAtomLink(feed.link, 'alternate') || feedUrl;
    const siteUrl = resolveUrl(rawSite, feedUrl);
    const title = textOf(feed.title) || new URL(feedUrl).hostname;
    const iconRaw = textOf(feed.icon) || textOf(feed.logo);
    const iconUrl = iconRaw ? resolveUrl(iconRaw, siteUrl) : null;

    const items: ParsedFeedItem[] = asArray(feed.entry as unknown[]).map((it) => {
      const entry = it as Record<string, unknown>;
      const rawHtml =
        textOf(entry.content) ||
        textOf(entry.summary) ||
        '';
      const itemLink = resolveUrl(pickAtomLink(entry.link, 'alternate') || siteUrl, siteUrl);
      const rawId = textOf(entry.id);
      const guid = rawId || itemLink || sha256(`${textOf(entry.title)}:${rawHtml.slice(0, 200)}`);
      const itemTitle = textOf(entry.title) || '(无标题)';
      const author = textOf(entry.author) || null;
      const pubRaw = textOf(entry.published) || textOf(entry.updated);
      const publishedAt = parseTimestamp(pubRaw, now);
      return {
        guid,
        url: itemLink,
        title: itemTitle,
        author,
        publishedAt,
        rawHtml,
        contentHash: sha256(`${itemTitle}\n${rawHtml}`)
      };
    });

    return { title, siteUrl, iconUrl, items };
  }

  // RSS 1.0 / RDF
  const rdf = (doc['rdf:RDF'] ?? doc.RDF) as Record<string, unknown> | undefined;
  if (rdf) {
    const channel = (rdf.channel ?? {}) as Record<string, unknown>;
    const siteUrl = resolveUrl(textOf(channel.link) || feedUrl, feedUrl);
    const title = textOf(channel.title) || new URL(feedUrl).hostname;
    const items: ParsedFeedItem[] = asArray(rdf.item as unknown[]).map((it) => {
      const item = it as Record<string, unknown>;
      const rawHtml = textOf(item['content:encoded']) || textOf(item.description) || '';
      const itemLink = resolveUrl(textOf(item.link) || siteUrl, siteUrl);
      const guid = textOf(item['@_rdf:about']) || itemLink || sha256(`${textOf(item.title)}:${rawHtml.slice(0, 200)}`);
      const itemTitle = textOf(item.title) || '(无标题)';
      const author = textOf(item['dc:creator']) || null;
      const publishedAt = parseTimestamp(textOf(item['dc:date']), now);
      return {
        guid,
        url: itemLink,
        title: itemTitle,
        author,
        publishedAt,
        rawHtml,
        contentHash: sha256(`${itemTitle}\n${rawHtml}`)
      };
    });
    return { title, siteUrl, iconUrl: null, items };
  }

  throw new Error('Unrecognized feed format (expected RSS, Atom, RDF, or JSON Feed)');
}
