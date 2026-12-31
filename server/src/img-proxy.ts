import crypto from 'node:crypto';
import type { Context } from 'hono';
import { Agent, ProxyAgent, fetch as undiciFetch } from 'undici';
import type { AppConfig } from './config.js';
import type { RssDatabase } from './db.js';
import { assertSafeUrl } from './ssrf.js';
import { safeEqualStr } from './auth.js';
import { fetchViaRelay, formatFetchError } from './net.js';
import { extractFirstThumbnailUrl } from './media-meta.js';

const MAX_REDIRECTS = 5;
const MAX_IMG_BYTES = 10 * 1024 * 1024;
const IMG_TIMEOUT_MS = 10_000;
const BROWSER_UA =
  'Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';

function normalizeBasePrefix(baseUrl?: string | null): string {
  const trimmed = (baseUrl ?? '').trim().replace(/\/+$/, '');
  if (!trimmed) return '';
  if (trimmed.endsWith('/img')) {
    return trimmed.slice(0, -4).replace(/\/+$/, '');
  }
  return trimmed;
}

export function signImageUrl(
  imgUrl: string,
  entryOrigin: string,
  secret: string,
  baseUrl?: string | null
): string {
  const u = Buffer.from(imgUrl, 'utf-8').toString('base64url');
  const r = Buffer.from(entryOrigin, 'utf-8').toString('base64url');
  const s = crypto.createHmac('sha256', secret).update(`img:${u}:${r}`).digest('base64url');
  const prefix = normalizeBasePrefix(baseUrl);
  return `${prefix}/img?u=${u}&r=${r}&s=${s}`;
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
const proxyAgentCache = new Map<string, ProxyAgent>();

function getProxyAgent(proxyUrl: string): ProxyAgent {
  let agent = proxyAgentCache.get(proxyUrl);
  if (!agent) {
    agent = new ProxyAgent(proxyUrl);
    proxyAgentCache.set(proxyUrl, agent);
  }
  return agent;
}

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
const IMG_SRCSET_ATTR_RE = /\bsrcset\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/i;
const IMG_SRCSET_REPLACE_RE = /\bsrcset\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;
const IMG_SRCSET_REMOVE_RE = /\s+\bsrcset\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;
const IMG_SIZES_REMOVE_RE = /\s+\bsizes\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;

function rewriteSrcsetForProxy(
  srcset: string,
  entryOrigin: string,
  secret: string,
  baseUrl?: string | null
): string {
  const rewritten: string[] = [];
  for (const part of srcset.split(',')) {
    const candidate = part.trim();
    if (!candidate) continue;
    const match = candidate.match(/^(\S+)(\s+.+)?$/);
    if (!match) continue;
    const rawUrl = match[1];
    if (rawUrl.startsWith('data:')) {
      rewritten.push(candidate);
      continue;
    }
    let absolute: string;
    try {
      absolute = new URL(rawUrl, entryOrigin || undefined).toString();
    } catch {
      continue;
    }
    if (!getHostLower(absolute)) continue;
    rewritten.push(`${signImageUrl(absolute, entryOrigin, secret, baseUrl)}${match[2] ?? ''}`);
  }
  return rewritten.join(', ');
}

export function rewriteHtmlImages(
  html: string,
  entryOrigin: string,
  db: RssDatabase,
  secret: string,
  baseUrl?: string | null
): string {
  if (!html) return '';
  const prefix = normalizeBasePrefix(baseUrl);
  const externalPrefix = prefix ? `${prefix}/img?` : '';
  return html.replace(/<img\b([^>]*)>/gi, (full, attrs: string) => {
    const srcMatch = attrs.match(IMG_SRC_ATTR_RE);
    const rawSrc = srcMatch?.[1] ?? srcMatch?.[2] ?? srcMatch?.[3] ?? '';
    if (!rawSrc || rawSrc.startsWith('data:') || rawSrc.startsWith('/img?') || (externalPrefix && rawSrc.startsWith(externalPrefix))) {
      return full;
    }

    const host = getHostLower(rawSrc);
    if (!host) return full;

    const srcsetMatch = attrs.match(IMG_SRCSET_ATTR_RE);
    const rawSrcset = srcsetMatch?.[1] ?? srcsetMatch?.[2] ?? srcsetMatch?.[3] ?? '';
    const proxyUrl = signImageUrl(rawSrc, entryOrigin, secret, baseUrl);
    if (shouldProxyHost(db, host)) {
      let updatedAttrs = attrs.replace(
        /\bsrc\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i,
        `src="${proxyUrl}" data-proxied="1" data-img-host="${host}"`
      );
      if (rawSrcset) {
        // Responsive candidates must go through the proxy too; otherwise the browser picks
        // srcset and bypasses the proxy (hotlink-protected hosts then return 403).
        const proxiedSrcset = rewriteSrcsetForProxy(rawSrcset, entryOrigin, secret, baseUrl);
        updatedAttrs = proxiedSrcset
          ? updatedAttrs.replace(IMG_SRCSET_REPLACE_RE, `srcset="${proxiedSrcset}"`)
          : updatedAttrs.replace(IMG_SRCSET_REMOVE_RE, '');
      }
      return `<img${updatedAttrs}>`;
    }

    // Direct-first: srcset would let the browser bypass src/fallback entirely, so drop it
    // and let the single direct src + onerror proxy fallback handle the image.
    const directAttrs = attrs
      .replace(IMG_SRCSET_REMOVE_RE, '')
      .replace(IMG_SIZES_REMOVE_RE, '');
    return `<img${directAttrs} data-proxy-src="${proxyUrl}" data-img-host="${host}">`;
  });
}

export function resolveThumbnailUrl(
  rawUrl: string | null | undefined,
  entryOrigin: string,
  db: RssDatabase,
  secret: string,
  baseUrl?: string | null
): { url: string | null; proxyUrl: string | null; host: string | null } {
  if (!rawUrl) return { url: null, proxyUrl: null, host: null };
  const host = getHostLower(rawUrl);
  if (!host) return { url: null, proxyUrl: null, host: null };
  const proxyUrl = signImageUrl(rawUrl, entryOrigin, secret, baseUrl);
  if (shouldProxyHost(db, host)) {
    return { url: proxyUrl, proxyUrl: null, host };
  }
  return { url: rawUrl, proxyUrl, host };
}

export function extractThumbnailFromHtml(
  html: string,
  entryOrigin: string,
  db: RssDatabase,
  secret: string,
  baseUrl?: string | null
): { url: string | null; proxyUrl: string | null; host: string | null } {
  return resolveThumbnailUrl(extractFirstThumbnailUrl(html), entryOrigin, db, secret, baseUrl);
}

const directAgent = new Agent({ connect: { timeout: 8000 } });

async function fetchWithSafeRedirects(
  targetUrl: string,
  referer: string | null,
  proxyUrl: string | null
): Promise<Response> {
  let current = targetUrl;
  const dispatcher = proxyUrl ? getProxyAgent(proxyUrl) : directAgent;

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
      const res = await fetchWithSafeRedirects(imgUrl, attempt.referer, null);
      if (res.ok) {
        const contentType = res.headers.get('content-type') || '';
        if (!contentType.toLowerCase().startsWith('image/')) {
          await res.body?.cancel();
          return c.text('Upstream is not an image', 415);
        }
        const bytes = await readImageWithLimit(res);
        // Remember winning fallback strategy automatically
        if (i > 0 || !policy) {
          saveRefererMode(db, host, attempt.mode, attempt.mode === 'custom' ? attempt.referer : null);
        }
        return new Response(bytes, {
          status: 200,
          headers: {
            'Content-Type': contentType,
            'Cache-Control': 'public, max-age=604800, immutable',
            'X-Content-Type-Options': 'nosniff'
          }
        });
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
        return c.text('Blocked by SSRF policy', 403);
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
          return c.text('Upstream is not an image', 415);
        }
        const bytes = await readImageWithLimit(res as unknown as Response);
        return new Response(bytes, {
          status: 200,
          headers: {
            'Content-Type': contentType,
            'Cache-Control': 'public, max-age=604800, immutable',
            'X-Content-Type-Options': 'nosniff'
          }
        });
      }
      lastStatus = res.status;
      lastError = `Relay HTTP ${res.status}`;
      await res.body?.cancel();
    } catch (err) {
      lastError = `Relay: ${formatFetchError(err)}`;
    }
  }

  return c.text(`Image fetch failed (${lastError || lastStatus})`, 502, {
    'Cache-Control': 'public, max-age=60'
  });
}
