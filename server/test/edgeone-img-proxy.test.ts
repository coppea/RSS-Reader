import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { loadConfig, normalizeImgProxyBaseUrl } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import {
  extractThumbnailFromHtml,
  resolveThumbnailUrl,
  rewriteHtmlImages,
  signImageUrl,
  verifyImageSignature
} from '../src/img-proxy.js';
import { FeedScheduler } from '../src/scheduler.js';
import { onRequest as edgeImgHandler } from '../../edgeone-img-proxy/edge-functions/img.js';
import { onRequest as edgeHealthHandler } from '../../edgeone-img-proxy/edge-functions/health.js';

const ORIGINAL_FETCH = globalThis.fetch;

afterEach(() => {
  globalThis.fetch = ORIGINAL_FETCH;
  vi.restoreAllMocks();
});

function createHarness(imgProxyBaseUrl: string | null) {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'secret-token',
    hmacSecret: 'shared-hmac-secret',
    imgProxyBaseUrl
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  return { app, db, config };
}

describe('IMG_PROXY_BASE_URL server support', () => {
  it('normalizes valid base URLs and rejects invalid or credentialed URLs', () => {
    expect(normalizeImgProxyBaseUrl(undefined)).toBeNull();
    expect(normalizeImgProxyBaseUrl('')).toBeNull();
    expect(normalizeImgProxyBaseUrl('   ')).toBeNull();
    expect(normalizeImgProxyBaseUrl('https://img.example.com')).toBe('https://img.example.com');
    expect(normalizeImgProxyBaseUrl('https://img.example.com/')).toBe('https://img.example.com');
    expect(normalizeImgProxyBaseUrl('https://img.example.com/img')).toBe('https://img.example.com');
    expect(normalizeImgProxyBaseUrl('https://img.example.com/img/')).toBe('https://img.example.com');
    expect(normalizeImgProxyBaseUrl('https://img.example.com/sub/')).toBe('https://img.example.com/sub');
    expect(normalizeImgProxyBaseUrl('https://img.example.com/sub/img')).toBe('https://img.example.com/sub');

    expect(() => normalizeImgProxyBaseUrl('not-a-url')).toThrow(/IMG_PROXY_BASE_URL/);
    expect(() => normalizeImgProxyBaseUrl('ftp://img.example.com')).toThrow(/IMG_PROXY_BASE_URL/);
    expect(() => normalizeImgProxyBaseUrl('https://user:pass@img.example.com')).toThrow(/IMG_PROXY_BASE_URL/);

    expect(loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: 'test-secret', imgProxyBaseUrl: 'https://img.example.com/img/' }).imgProxyBaseUrl)
      .toBe('https://img.example.com');
    expect(loadConfig({ dbPath: ':memory:', appToken: 'tok', imgProxyBaseUrl: '' }).imgProxyBaseUrl)
      .toBeNull();
    expect(() => loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: '', imgProxyBaseUrl: 'https://img.example.com' }))
      .toThrow(/HMAC_SECRET/);
  });

  it('rewrites srcset candidates through the proxy for hotlink hosts and drops srcset for direct-first hosts', () => {
    const db = openDatabase(':memory:');
    try {
      const secret = 'shared-hmac-secret';
      const base = 'https://img.example.com';
      const html = [
        '<p><img alt="1" src="https://assets.bohaishibei.com/a/1.webp" srcset="https://assets.bohaishibei.com/a/1-480w.webp 480w, https://assets.bohaishibei.com/a/1-800w.webp 800w" sizes="100vw"></p>',
        '<p><img alt="2" src="https://cdn.example.com/2.jpg" srcset="https://cdn.example.com/2-480w.jpg 480w, https://cdn.example.com/2-800w.jpg 800w" sizes="100vw"></p>'
      ].join('');
      const rewritten = rewriteHtmlImages(html, 'https://www.bohaishibei.com/', db, secret, base);

      // Hotlink host: src and every srcset candidate point at the external proxy.
      expect(rewritten).not.toContain('srcset="https://assets.bohaishibei.com');
      const hotTag = rewritten.match(/<img[^>]*alt="1"[^>]*>/)?.[0] ?? '';
      expect(hotTag).toContain('src="https://img.example.com/img?u=');
      const hotSrcset = hotTag.match(/srcset="([^"]+)"/)?.[1] ?? '';
      expect(hotSrcset).toContain('https://img.example.com/img?u=');
      expect(hotSrcset).toContain(' 480w');
      expect(hotSrcset).toContain(' 800w');
      expect(hotSrcset).not.toContain('https://assets.bohaishibei.com');
      // Each candidate carries its own signature that verifies.
      const candidates = hotSrcset.split(',').map((part) => part.trim().split(/\s+/)[0]);
      expect(candidates).toHaveLength(2);
      for (const candidate of candidates) {
        const url = new URL(candidate);
        expect(verifyImageSignature(url.searchParams.get('u')!, url.searchParams.get('r')!, url.searchParams.get('s')!, secret)).toBe(true);
      }

      // Direct-first host: no srcset left behind, direct src kept, proxy kept as onerror fallback.
      const directTag = rewritten.match(/<img[^>]*alt="2"[^>]*>/)?.[0] ?? '';
      expect(directTag).toContain('src="https://cdn.example.com/2.jpg"');
      expect(directTag).not.toContain('srcset=');
      expect(directTag).not.toContain('sizes=');
      expect(directTag).toContain('data-proxy-src="https://img.example.com/img?u=');
    } finally {
      db.close();
    }
  });

  it('signs, rewrites HTML, and resolves thumbnails with optional external base URL without double-wrapping', () => {
    const db = openDatabase(':memory:');
    try {
      const secret = 'shared-hmac-secret';
      const base = 'https://img.example.com';
      const signed = signImageUrl('https://assets.bohaishibei.com/a.webp', 'https://www.bohaishibei.com/', secret, base);
      expect(signed.startsWith('https://img.example.com/img?u=')).toBe(true);
      const parsed = new URL(signed);
      expect(verifyImageSignature(parsed.searchParams.get('u')!, parsed.searchParams.get('r')!, parsed.searchParams.get('s')!, secret)).toBe(true);

      const html = `<p><img src="https://assets.bohaishibei.com/hot.jpg"><img src="https://cdn.example.com/direct.jpg"><img src="${signed}"><img src="/img?u=abc&r=&s=def"></p>`;
      const rewritten = rewriteHtmlImages(html, 'https://www.bohaishibei.com/', db, secret, base);
      expect(rewritten).toContain('src="https://img.example.com/img?u=');
      expect(rewritten).toContain('data-proxy-src="https://img.example.com/img?u=');
      // Already proxied URLs must not be double-wrapped
      expect(rewritten.match(/data-proxy-src=/g)).toHaveLength(1);
      expect(rewritten.match(/data-proxied="1"/g)).toHaveLength(1);

      const hotThumb = resolveThumbnailUrl('https://assets.bohaishibei.com/t.jpg', 'https://www.bohaishibei.com/', db, secret, base);
      expect(hotThumb.url?.startsWith('https://img.example.com/img?')).toBe(true);
      expect(hotThumb.proxyUrl).toBeNull();

      const directThumb = extractThumbnailFromHtml('<img src="https://cdn.example.com/t.jpg">', 'https://example.com/', db, secret, base);
      expect(directThumb.url).toBe('https://cdn.example.com/t.jpg');
      expect(directThumb.proxyUrl?.startsWith('https://img.example.com/img?')).toBe(true);
    } finally {
      db.close();
    }
  });

  it('returns external proxy URLs in /api/timeline and /api/entries/:id when configured, and relative URLs otherwise', async () => {
    const seedDb = (db: ReturnType<typeof openDatabase>) => {
      const now = Date.now();
      const feedRes = db.prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://www.bohaishibei.com/feed', 'https://www.bohaishibei.com/', '博海拾贝', '精选', 0, ?)"
      ).run(now);
      const feedId = Number(feedRes.lastInsertRowid);
      const entryRes = db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, thumbnail_raw_url, media_meta_synced) VALUES (?, 'g1', 'https://www.bohaishibei.com/p1', '图文测试', '摘要', ?, ?, ?, 'h1', 'https://assets.bohaishibei.com/cover.jpg', 1)"
      ).run(feedId, now, now, now);
      const entryId = Number(entryRes.lastInsertRowid);
      db.prepare(
        "INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p><img src=\"https://assets.bohaishibei.com/cover.jpg\"><img src=\"https://cdn.example.com/pic.jpg\"></p>', '摘要', ?)"
      ).run(entryId, now);
      return entryId;
    };

    const headers = { Authorization: 'Bearer secret-token' };

    const ext = createHarness('https://img.example.com/');
    try {
      const entryId = seedDb(ext.db);
      const tl = await (await ext.app.request('/api/timeline?limit=10', { headers })).json() as {
        items: Array<{ thumbnail_url: string | null }>;
      };
      expect(tl.items[0].thumbnail_url?.startsWith('https://img.example.com/img?')).toBe(true);

      const detail = await (await ext.app.request(`/api/entries/${entryId}`, { headers })).json() as {
        thumbnail_url: string | null;
        feed_html: string;
      };
      expect(detail.thumbnail_url?.startsWith('https://img.example.com/img?')).toBe(true);
      expect(detail.feed_html).toContain('src="https://img.example.com/img?u=');
      expect(detail.feed_html).toContain('data-proxy-src="https://img.example.com/img?u=');
    } finally {
      ext.db.close();
    }

    const rel = createHarness(null);
    try {
      const entryId = seedDb(rel.db);
      const tl = await (await rel.app.request('/api/timeline?limit=10', { headers })).json() as {
        items: Array<{ thumbnail_url: string | null }>;
      };
      expect(tl.items[0].thumbnail_url?.startsWith('/img?')).toBe(true);

      const detail = await (await rel.app.request(`/api/entries/${entryId}`, { headers })).json() as {
        thumbnail_url: string | null;
        feed_html: string;
      };
      expect(detail.thumbnail_url?.startsWith('/img?')).toBe(true);
      expect(detail.feed_html).toContain('src="/img?u=');
      expect(detail.feed_html).toContain('data-proxy-src="/img?u=');
    } finally {
      rel.db.close();
    }
  });
});

describe('edgeone-img-proxy edge functions', () => {
  const SECRET = 'shared-hmac-secret-utf8';

  it('reports health status accurately', async () => {
    const unconfigured = edgeHealthHandler({
      request: new Request('https://img.example.com/health'),
      env: {}
    });
    expect(unconfigured.status).toBe(200);
    expect(await unconfigured.json()).toEqual({
      ok: true,
      service: 'rss-edgeone-img-proxy',
      configured: false,
      relayEnabled: false
    });

    const configured = edgeHealthHandler({
      request: new Request('https://img.example.com/health'),
      env: { HMAC_SECRET: SECRET, RELAY_URL: 'https://relay.example.com/fetch' }
    });
    expect(await configured.json()).toEqual({
      ok: true,
      service: 'rss-edgeone-img-proxy',
      configured: true,
      relayEnabled: true
    });

    const methodNotAllowed = edgeHealthHandler({
      request: new Request('https://img.example.com/health', { method: 'POST' }),
      env: { HMAC_SECRET: SECRET }
    });
    expect(methodNotAllowed.status).toBe(405);
  });

  it('accepts Node-signed UTF-8 image URLs and sets 7-day immutable cache headers', async () => {
    const imgUrl = 'https://cdn.example.com/图片/封面.webp';
    const signedUrl = signImageUrl(imgUrl, 'https://example.com/', SECRET, 'https://img.example.com');
    const sampleBytes = new Uint8Array([0x52, 0x49, 0x46, 0x46]);

    const fetchMock = vi.fn(async () => new Response(sampleBytes, {
      status: 200,
      headers: { 'Content-Type': 'image/webp' }
    }));
    globalThis.fetch = fetchMock as unknown as typeof fetch;

    const res = await edgeImgHandler({
      request: new Request(signedUrl, { method: 'GET' }),
      env: { HMAC_SECRET: SECRET }
    });

    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toBe('image/webp');
    expect(res.headers.get('cache-control')).toBe('public, max-age=604800, immutable');
    expect(res.headers.get('x-content-type-options')).toBe('nosniff');
    expect(res.headers.get('access-control-allow-origin')).toBe('*');
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(sampleBytes);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(decodeURI(String(fetchMock.mock.calls[0][0]))).toBe(imgUrl);
  });

  it('falls back across Referer strategies on hotlink 403', async () => {
    const signedUrl = signImageUrl('https://cdn.hotlink.example/photo.jpg', 'https://blog.example/', SECRET, 'https://img.example.com');
    const fetchMock = vi.fn(async (_url: string, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>;
      if (headers.Referer === 'https://blog.example/') {
        return new Response('Forbidden', { status: 403 });
      }
      return new Response(new Uint8Array([1, 2, 3]), {
        status: 200,
        headers: { 'Content-Type': 'image/jpeg' }
      });
    });
    globalThis.fetch = fetchMock as unknown as typeof fetch;

    const res = await edgeImgHandler({
      request: new Request(signedUrl),
      env: { HMAC_SECRET: SECRET }
    });

    expect(res.status).toBe(200);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const secondHeaders = (fetchMock.mock.calls[1][1]?.headers ?? {}) as Record<string, string>;
    expect(secondHeaders.Referer).toBeUndefined();
  });

  it('rejects missing secret, bad method, invalid signature, SSRF targets, non-images, and oversized images', async () => {
    const validSigned = signImageUrl('https://cdn.example.com/a.png', 'https://example.com/', SECRET, 'https://img.example.com');

    const noSecret = await edgeImgHandler({ request: new Request(validSigned), env: {} });
    expect(noSecret.status).toBe(503);

    const badMethod = await edgeImgHandler({ request: new Request(validSigned, { method: 'POST' }), env: { HMAC_SECRET: SECRET } });
    expect(badMethod.status).toBe(405);

    const badSig = await edgeImgHandler({ request: new Request(`${validSigned}x`), env: { HMAC_SECRET: SECRET } });
    expect(badSig.status).toBe(403);

    const ssrfSigned = signImageUrl('http://127.0.0.1/a.png', 'https://example.com/', SECRET, 'https://img.example.com');
    const ssrfRes = await edgeImgHandler({ request: new Request(ssrfSigned), env: { HMAC_SECRET: SECRET } });
    expect(ssrfRes.status).toBe(403);

    globalThis.fetch = vi.fn(async () => new Response('<html>not image</html>', {
      status: 200,
      headers: { 'Content-Type': 'text/html' }
    })) as unknown as typeof fetch;
    const nonImgRes = await edgeImgHandler({ request: new Request(validSigned), env: { HMAC_SECRET: SECRET } });
    expect(nonImgRes.status).toBe(415);

    globalThis.fetch = vi.fn(async () => new Response(new Uint8Array([1, 2]), {
      status: 200,
      headers: {
        'Content-Type': 'image/png',
        'Content-Length': String(11 * 1024 * 1024)
      }
    })) as unknown as typeof fetch;
    const bigRes = await edgeImgHandler({ request: new Request(validSigned), env: { HMAC_SECRET: SECRET } });
    expect(bigRes.status).toBe(413);
  });

  it('falls back to cf-relay on direct network failures when configured', async () => {
    const signedUrl = signImageUrl('https://overseas.example.com/pic.png', 'https://overseas.example.com/', SECRET, 'https://img.example.com');
    const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === 'https://relay.example.com/fetch') {
        const headers = (init?.headers ?? {}) as Record<string, string>;
        expect(headers['x-relay-secret']).toBe('relay-key');
        expect(init?.method).toBe('POST');
        return new Response(new Uint8Array([9, 8, 7]), {
          status: 200,
          headers: { 'Content-Type': 'image/png' }
        });
      }
      throw new TypeError('fetch failed');
    });
    globalThis.fetch = fetchMock as unknown as typeof fetch;

    const res = await edgeImgHandler({
      request: new Request(signedUrl),
      env: {
        HMAC_SECRET: SECRET,
        RELAY_URL: 'https://relay.example.com/fetch',
        RELAY_SECRET: 'relay-key'
      }
    });

    expect(res.status).toBe(200);
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(new Uint8Array([9, 8, 7]));
    expect(fetchMock.mock.calls.some((call) => call[0] === 'https://relay.example.com/fetch')).toBe(true);
  });
});
