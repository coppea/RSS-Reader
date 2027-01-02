import crypto from 'node:crypto';
import type { Context } from 'hono';
import { Agent, fetch as undiciFetch } from 'undici';
import type { AppConfig } from './config.js';
import type { RssDatabase } from './db.js';
import { assertSafeUrl } from './ssrf.js';
import { safeEqualStr } from './auth.js';
import { ImgDiskCache } from './img-cache.js';
import { fetchViaRelay, formatFetchError } from './net.js';

const MAX_REDIRECTS = 5;
const MAX_IMG_BYTES = 10 * 1024 * 1024;
const IMG_TIMEOUT_MS = 10_000;
const BROWSER_UA =
  'Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';

export function signImageUrl(imgUrl: string, entryOrigin: string, secret: string): string {
  const u = Buffer.from(imgUrl, 'utf-8').toString('base64url');
  const r = Buffer.from(entryOrigin, 'utf-8').toString('base64url');
  const s = crypto.createHmac('sha256', secret).update(`img:${u}:${r}`).digest('base64url');
  return `/img?u=${u}&r=${r}&s=${s}`;
}

export function verifyImageSignature(u: string, r: string, s: string, secret: string): boolean {
  if (!u || !s) return false;
  const expected = crypto.createHmac('sha256', secret).update(`img:${u}:${r}`).digest('base64url');
  return safeEqualStr(s, expected);
}

export function getOrigin(rawUrl: string): string {
  try {
    return new URL(rawUrl).origin + '/';
  } catch {
    return '';
  }
}

export function getHostLower(rawUrl: string): string | null {
  try {
    return new URL(rawUrl).hostname.toLowerCase();
  } catch {
    return null;
  }
}

interface CachedHostPolicy {
  need_proxy: number;
  referer_mode: string;
  custom_referer: string | null;
}

const policyCache = new WeakMap<RssDatabase, Map<string, CachedHostPolicy>>();

function getPolicyMap(db: RssDatabase): Map<string, CachedHostPolicy> {
  let map = policyCache.get(db);
  if (!map) {
    map = new Map<string, CachedHostPolicy>();
    const rows = db
      .prepare('SELECT host, need_proxy, referer_mode, custom_referer FROM img_host_policies')
      .all() as Array<{ host: string; need_proxy: number; referer_mode: string; custom_referer: string | null }>;
    for (const r of rows) {
      map.set(r.host.toLowerCase(), {
        need_proxy: r.need_proxy,
        referer_mode: r.referer_mode,
        custom_referer: r.custom_referer ?? null
      });
    }
    policyCache.set(db, map);
  }
  return map;
}

export function invalidateImgPolicyCache(db: RssDatabase): void {
  policyCache.delete(db);
}

export function shouldProxyHost(db: RssDatabase, host: string): boolean {
  const entry = getPolicyMap(db).get(host.toLowerCase());
  return entry ? entry.need_proxy === 1 : false;
}

export function reportHostNeedsProxy(db: RssDatabase, rawHost: string): void {
  const host = rawHost.trim().toLowerCase();
  if (!host || host.includes('/') || host.length > 253) return;
  const now = Date.now();
  db.prepare(`
    INSERT INTO img_host_policies (host, need_proxy, referer_mode, custom_referer, updated_at)
    VALUES (?, 1, 'entry_origin', NULL, ?)
    ON CONFLICT(host) DO UPDATE SET need_proxy = 1, updated_at = excluded.updated_at
  `).run(host, now);
  const map = getPolicyMap(db);
  const prev = map.get(host);
  map.set(host, {
    need_proxy: 1,
    referer_mode: prev?.referer_mode ?? 'entry_origin',
    custom_referer: prev?.custom_referer ?? null
  });
}

function saveRefererMode(db: RssDatabase, host: string, mode: string, customReferer?: string | null): void {
  const key = host.toLowerCase();
  const now = Date.now();
  db.prepare(`
    INSERT INTO img_host_policies (host, need_proxy, referer_mode, custom_referer, updated_at)
    VALUES (?, 1, ?, ?, ?)
    ON CONFLICT(host) DO UPDATE SET
      need_proxy = 1,
      referer_mode = excluded.referer_mode,
      custom_referer = COALESCE(excluded.custom_referer, img_host_policies.custom_referer),
      updated_at = excluded.updated_at
  `).run(key, mode, customReferer ?? null, now);
  const map = getPolicyMap(db);
  const prev = map.get(key);
  map.set(key, {
    need_proxy: 1,
    referer_mode: mode,
    custom_referer: customReferer ?? prev?.custom_referer ?? null
  });
}

const IMG_SRC_ATTR_RE = /\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i;
const IMG_SRCSET_REMOVE_RE = /\s+\bsrcset\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;
const IMG_SIZES_REMOVE_RE = /\s+\bsizes\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;

export function rewriteHtmlImages(
  html: string,
  entryOrigin: string,
  db: RssDatabase,
  secret: string
): string {
  if (!html) return '';
  return html.replace(/<img\b([^>]*)>/gi, (full, attrs: string) => {
    const srcMatch = attrs.match(IMG_SRC_ATTR_RE);
    const rawSrc = srcMatch?.[1] ?? srcMatch?.[2] ?? srcMatch?.[3] ?? '';
    if (!rawSrc || rawSrc.startsWith('data:') || rawSrc.startsWith('/img?')) {
      return full;
    }

    const host = getHostLower(rawSrc);
    if (!host) return full;

    const proxyUrl = signImageUrl(rawSrc, entryOrigin, secret);
    // srcset would let the browser bypass src / the onerror proxy fallback entirely
    // (and hotlink-protected hosts would then return 403), so keep the single src path.
    const baseAttrs = attrs
      .replace(IMG_SRCSET_REMOVE_RE, '')
      .replace(IMG_SIZES_REMOVE_RE, '');
    if (shouldProxyHost(db, host)) {
      const updatedAttrs = baseAttrs.replace(
        /\bsrc\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i,
        `src="${proxyUrl}" data-proxied="1" data-img-host="${host}"`
      );
      return `<img${updatedAttrs}>`;
    }

    // Direct-first for zero-bandwidth savings, with automatic onerror proxy fallback
    return `<img${baseAttrs} data-proxy-src="${proxyUrl}" data-img-host="${host}">`;
  });
}

export function resolveThumbnailUrl(
  rawUrl: string | null | undefined,
  entryOrigin: string,
  db: RssDatabase,
  secret: string
): { url: string | null; proxyUrl: string | null; host: string | null } {
  if (!rawUrl) return { url: null, proxyUrl: null, host: null };
  const host = getHostLower(rawUrl);
  if (!host) return { url: null, proxyUrl: null, host: null };
  const proxyUrl = signImageUrl(rawUrl, entryOrigin, secret);
  if (shouldProxyHost(db, host)) {
    return { url: proxyUrl, proxyUrl: null, host };
  }
  return { url: rawUrl, proxyUrl, host };
}

const directAgent = new Agent({ connect: { timeout: 8000 } });

async function fetchWithSafeRedirects(
  targetUrl: string,
  referer: string | null
): Promise<Response> {
  let current = targetUrl;
  const dispatcher = directAgent;

  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    await assertSafeUrl(current);
    const headers: Record<string, string> = {
      'User-Agent': BROWSER_UA,
      Accept: 'image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8'
    };
    if (referer) {
      headers.Referer = referer;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), IMG_TIMEOUT_MS);
    let res: Awaited<ReturnType<typeof undiciFetch>>;
    try {
      res = await undiciFetch(current, {
        method: 'GET',
        headers,
        redirect: 'manual',
        signal: controller.signal,
        dispatcher
      });
    } finally {
      clearTimeout(timer);
    }

    if (res.status >= 300 && res.status < 400) {
      const loc = res.headers.get('location');
      if (!loc) throw new Error('Redirect without Location header');
      await res.body?.cancel();
      current = new URL(loc, current).toString();
      continue;
    }
    return res as unknown as Response;
  }
  throw new Error('Too many redirects');
}

async function readImageWithLimit(res: Response): Promise<Uint8Array<ArrayBuffer>> {
  const contentLength = Number(res.headers.get('content-length') || '0');
  if (contentLength > MAX_IMG_BYTES) {
    throw new Error('Image exceeds maximum allowed size');
  }
  if (!res.body) {
    return new Uint8Array(new ArrayBuffer(0));
  }
  const reader = res.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (!value) continue;
    total += value.byteLength;
    if (total > MAX_IMG_BYTES) {
      await reader.cancel();
      throw new Error('Image exceeds maximum allowed size');
    }
    chunks.push(value);
  }
  const merged = new Uint8Array(new ArrayBuffer(total));
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return merged;
}

interface ImgFetchSuccess {
  ok: true;
  contentType: string;
  etag: string;
  bytes: Uint8Array<ArrayBuffer>;
}

interface ImgFetchError {
  ok: false;
  status: number;
  body: string;
  cacheControl?: string;
}

type ImgFetchOutcome = ImgFetchSuccess | ImgFetchError;

const cacheInstances = new Map<string, ImgDiskCache>();
const inflightFetches = new Map<string, Promise<ImgFetchOutcome>>();

function getImgDiskCache(config: AppConfig): ImgDiskCache | null {
  if (!config.imgCacheDir || config.imgCacheMaxBytes <= 0) return null;
  const key = `${config.imgCacheDir}|${config.imgCacheMaxBytes}`;
  let instance = cacheInstances.get(key);
  if (!instance) {
    instance = new ImgDiskCache(config.imgCacheDir, config.imgCacheMaxBytes);
    cacheInstances.set(key, instance);
  }
  return instance;
}

async function fetchImageUpstream(
  imgUrl: string,
  entryOrigin: string,
  host: string,
  db: RssDatabase,
  config: AppConfig,
  diskCache: ImgDiskCache | null
): Promise<ImgFetchOutcome> {
  const policy = getPolicyMap(db).get(host);

  const hostRoot = getOrigin(imgUrl);
  const candidates: Array<{ mode: string; referer: string | null }> = [];
  const pushCandidate = (mode: string, referer: string | null) => {
    if (candidates.some((item) => item.mode === mode && item.referer === referer)) return;
    candidates.push({ mode, referer });
  };

  if (policy?.referer_mode === 'custom' && policy.custom_referer) {
    pushCandidate('custom', policy.custom_referer);
  } else if (policy?.referer_mode === 'empty') {
    pushCandidate('empty', null);
  } else if (policy?.referer_mode === 'host_root' && hostRoot) {
    pushCandidate('host_root', hostRoot);
  } else if (entryOrigin) {
    pushCandidate('entry_origin', entryOrigin);
  }

  if (entryOrigin) pushCandidate('entry_origin', entryOrigin);
  pushCandidate('empty', null);
  if (hostRoot) pushCandidate('host_root', hostRoot);

  let lastStatus = 502;
  let lastError = '';
  let sawNetworkError = false;
  for (let i = 0; i < candidates.length; i++) {
    const attempt = candidates[i];
    try {
      const res = await fetchWithSafeRedirects(imgUrl, attempt.referer);
      if (res.ok) {
        const contentType = res.headers.get('content-type') || '';
        if (!contentType.toLowerCase().startsWith('image/')) {
          await res.body?.cancel();
          return { ok: false, status: 415, body: 'Upstream is not an image' };
        }
        const bytes = await readImageWithLimit(res);
        // Remember winning fallback strategy automatically
        if (i > 0 || !policy) {
          saveRefererMode(db, host, attempt.mode, attempt.mode === 'custom' ? attempt.referer : null);
        }
        const etag = diskCache
          ? diskCache.set(imgUrl, contentType, bytes)
          : `"${crypto.createHash('sha256').update(bytes).digest('hex').slice(0, 16)}"`;
        return { ok: true, contentType, etag, bytes };
      }
      lastStatus = res.status;
      lastError = `HTTP ${res.status}`;
      await res.body?.cancel();
      if (res.status !== 403 && res.status !== 401 && res.status !== 404) {
        break;
      }
    } catch (err) {
      const msg = formatFetchError(err);
      if (msg.includes('Disallowed')) {
        return { ok: false, status: 403, body: 'Blocked by SSRF policy' };
      }
      sawNetworkError = true;
      lastStatus = 502;
      lastError = msg;
    }
  }

  // Optional single fallback via Cloudflare Worker relay on direct network/timeout failures
  if (sawNetworkError && config.relayUrl) {
    const attempt = candidates[0] ?? { mode: 'empty', referer: null };
    try {
      const relayHeaders: Record<string, string> = {
        'User-Agent': BROWSER_UA,
        Accept: 'image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8'
      };
      if (attempt.referer) relayHeaders.Referer = attempt.referer;
      const res = await fetchViaRelay(imgUrl, relayHeaders, IMG_TIMEOUT_MS, config);
      if (res.ok) {
        const contentType = res.headers.get('content-type') || '';
        if (!contentType.toLowerCase().startsWith('image/')) {
          await res.body?.cancel();
          return { ok: false, status: 415, body: 'Upstream is not an image' };
        }
        const bytes = await readImageWithLimit(res as unknown as Response);
        const etag = diskCache
          ? diskCache.set(imgUrl, contentType, bytes)
          : `"${crypto.createHash('sha256').update(bytes).digest('hex').slice(0, 16)}"`;
        return { ok: true, contentType, etag, bytes };
      }
      lastStatus = res.status;
      lastError = `Relay HTTP ${res.status}`;
      await res.body?.cancel();
    } catch (err) {
      lastError = `Relay: ${formatFetchError(err)}`;
    }
  }

  return {
    ok: false,
    status: 502,
    body: `Image fetch failed (${lastError || lastStatus})`,
    cacheControl: 'public, max-age=60'
  };
}

export async function handleImageProxy(c: Context, db: RssDatabase, config: AppConfig): Promise<Response> {
  const u = c.req.query('u') || '';
  const r = c.req.query('r') || '';
  const s = c.req.query('s') || '';

  if (!verifyImageSignature(u, r, s, config.hmacSecret)) {
    return c.text('Forbidden', 403);
  }

  let imgUrl = '';
  let entryOrigin = '';
  try {
    imgUrl = Buffer.from(u, 'base64url').toString('utf-8');
    entryOrigin = r ? Buffer.from(r, 'base64url').toString('utf-8') : '';
  } catch {
    return c.text('Bad Request', 400);
  }

  const host = getHostLower(imgUrl);
  if (!host) {
    return c.text('Bad Request', 400);
  }

  const diskCache = getImgDiskCache(config);
  const cached = diskCache?.get(imgUrl);
  if (cached) {
    if (c.req.header('if-none-match') === cached.etag) {
      return new Response(null, {
        status: 304,
        headers: {
          ETag: cached.etag,
          'Cache-Control': 'public, max-age=604800, immutable',
          'X-Img-Cache': 'HIT'
        }
      });
    }
    return new Response(cached.bytes, {
      status: 200,
      headers: {
        'Content-Type': cached.contentType,
        ETag: cached.etag,
        'Cache-Control': 'public, max-age=604800, immutable',
        'X-Content-Type-Options': 'nosniff',
        'X-Img-Cache': 'HIT'
      }
    });
  }

  const inflightKey = `${imgUrl}|${entryOrigin}`;
  let pending = inflightFetches.get(inflightKey);
  if (!pending) {
    pending = fetchImageUpstream(imgUrl, entryOrigin, host, db, config, diskCache).finally(() => {
      inflightFetches.delete(inflightKey);
    });
    inflightFetches.set(inflightKey, pending);
  }

  const outcome = await pending;
  if (!outcome.ok) {
    const headers: Record<string, string> = {};
    if (outcome.cacheControl) headers['Cache-Control'] = outcome.cacheControl;
    return c.text(outcome.body, outcome.status as 403 | 415 | 502, headers);
  }

  if (c.req.header('if-none-match') === outcome.etag) {
    return new Response(null, {
      status: 304,
      headers: {
        ETag: outcome.etag,
        'Cache-Control': 'public, max-age=604800, immutable',
        'X-Img-Cache': 'MISS'
      }
    });
  }

  return new Response(outcome.bytes, {
    status: 200,
    headers: {
      'Content-Type': outcome.contentType,
      ETag: outcome.etag,
      'Cache-Control': 'public, max-age=604800, immutable',
      'X-Content-Type-Options': 'nosniff',
      'X-Img-Cache': 'MISS'
    }
  });
}
