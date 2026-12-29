import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { Hono } from 'hono';
import type { AppConfig } from './config.js';
import type { RssDatabase } from './db.js';
import { registerRoutes } from './routes.js';
import type { FeedScheduler } from './scheduler.js';

const MIME_MAP: Record<string, string> = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2'
};

const COMPRESSIBLE_EXTS = new Set(['.html', '.js', '.css', '.json', '.webmanifest', '.svg']);
const MIN_COMPRESS_BYTES = 1024;
const MAX_STATIC_CACHE_ENTRIES = 100;

interface CachedStaticAsset {
  body: Buffer;
  gzipBody: Buffer | null;
  etag: string;
  contentType: string;
  cacheControl: string;
}

const staticCache = new Map<string, CachedStaticAsset>();

function isCompressibleContentType(contentType: string): boolean {
  const ct = contentType.toLowerCase();
  if (
    ct.startsWith('text/event-stream') ||
    ct.startsWith('image/') ||
    ct.startsWith('audio/') ||
    ct.startsWith('video/') ||
    ct.startsWith('application/octet-stream')
  ) {
    return false;
  }
  return (
    ct.startsWith('text/') ||
    ct.includes('json') ||
    ct.includes('javascript') ||
    ct.includes('xml') ||
    ct.includes('svg')
  );
}

function loadStaticAsset(filePath: string, reqPath: string, enableCache: boolean): CachedStaticAsset | null {
  if (enableCache) {
    const cached = staticCache.get(filePath);
    if (cached) return cached;
  }

  let stat: fs.Stats;
  try {
    stat = fs.statSync(filePath);
    if (!stat.isFile()) return null;
  } catch {
    return null;
  }

  const ext = path.extname(filePath).toLowerCase();
  const contentType = MIME_MAP[ext] || 'application/octet-stream';
  const body = fs.readFileSync(filePath);
  const etag = `W/"${stat.size.toString(16)}-${Math.floor(stat.mtimeMs).toString(16)}"`;
  const gzipBody =
    COMPRESSIBLE_EXTS.has(ext) && body.byteLength >= MIN_COMPRESS_BYTES
      ? zlib.gzipSync(body, { level: 6 })
      : null;

  let cacheControl = 'public, max-age=3600';
  if (reqPath.startsWith('/assets/')) {
    cacheControl = 'public, max-age=31536000, immutable';
  } else if (
    ext === '.html' ||
    ext === '.webmanifest' ||
    reqPath === '/sw.js' ||
    reqPath === '/registerSW.js'
  ) {
    cacheControl = 'no-cache';
  }

  const asset: CachedStaticAsset = { body, gzipBody, etag, contentType, cacheControl };
  if (enableCache) {
    if (staticCache.size >= MAX_STATIC_CACHE_ENTRIES) {
      const oldestKey = staticCache.keys().next().value;
      if (oldestKey) staticCache.delete(oldestKey);
    }
    staticCache.set(filePath, asset);
  }
  return asset;
}

function serveStaticFile(
  filePath: string,
  reqPath: string,
  ifNoneMatch: string | undefined,
  acceptEncoding: string,
  enableCache: boolean
): Response | null {
  const asset = loadStaticAsset(filePath, reqPath, enableCache);
  if (!asset) return null;

  const baseHeaders: Record<string, string> = {
    'Content-Type': asset.contentType,
    'Cache-Control': asset.cacheControl,
    ETag: asset.etag
  };

  if (ifNoneMatch && ifNoneMatch === asset.etag) {
    return new Response(null, { status: 304, headers: baseHeaders });
  }

  if (asset.gzipBody && acceptEncoding.includes('gzip')) {
    return new Response(new Uint8Array(asset.gzipBody), {
      status: 200,
      headers: {
        ...baseHeaders,
        'Content-Encoding': 'gzip',
        Vary: 'Accept-Encoding'
      }
    });
  }

  return new Response(new Uint8Array(asset.body), {
    status: 200,
    headers: baseHeaders
  });
}

export function createApp(db: RssDatabase, config: AppConfig, scheduler: FeedScheduler): Hono {
  const app = new Hono();

  // Lightweight gzip/brotli compression middleware for API/text payloads (skips /img & SSE)
  app.use('*', async (c, next) => {
    const reqPath = c.req.path;
    const accept = c.req.header('accept-encoding') || '';
    const wantsBr = accept.includes('br');
    const wantsGzip = accept.includes('gzip');

    await next();

    if ((!wantsBr && !wantsGzip) || reqPath === '/img') return;
    const res = c.res;
    if (!res || res.status === 204 || res.status === 304) return;
    if (res.headers.get('content-encoding')) return;
    const contentType = res.headers.get('content-type') || '';
    if (!isCompressibleContentType(contentType)) return;

    const raw = Buffer.from(await res.arrayBuffer());
    if (raw.byteLength < MIN_COMPRESS_BYTES) {
      const headers = new Headers(res.headers);
      c.res = new Response(new Uint8Array(raw), { status: res.status, headers });
      return;
    }

    const headers = new Headers(res.headers);
    headers.delete('content-length');
    headers.set('Vary', 'Accept-Encoding');

    let compressed: Buffer;
    if (wantsBr) {
      compressed = zlib.brotliCompressSync(raw, {
        params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4 }
      });
      headers.set('Content-Encoding', 'br');
    } else {
      compressed = zlib.gzipSync(raw, { level: 6 });
      headers.set('Content-Encoding', 'gzip');
    }

    c.res = new Response(new Uint8Array(compressed), {
      status: res.status,
      headers
    });
  });

  registerRoutes(app, db, config, scheduler);

  // Serve compiled Vite PWA static assets & SPA fallback
  app.get('*', (c) => {
    const reqPath = new URL(c.req.url).pathname;
    if (reqPath.startsWith('/api/')) {
      return c.json({ error: 'Not Found' }, 404);
    }

    const ifNoneMatch = c.req.header('if-none-match');
    const acceptEncoding = c.req.header('accept-encoding') || '';
    const enableCache = config.isProduction;

    const safeRel = path.normalize(reqPath).replace(/^(\.\.(\/|\\|$))+/, '');
    const candidate = path.join(config.webDistDir, safeRel === '/' ? 'index.html' : safeRel);
    const resolved = path.resolve(candidate);
    if (resolved.startsWith(path.resolve(config.webDistDir))) {
      const staticRes = serveStaticFile(resolved, reqPath, ifNoneMatch, acceptEncoding, enableCache);
      if (staticRes) return staticRes;
    }

    const indexPath = path.join(config.webDistDir, 'index.html');
    const spaRes = serveStaticFile(indexPath, '/index.html', ifNoneMatch, acceptEncoding, enableCache);
    if (spaRes) return spaRes;

    return c.text('Frontend bundle not built yet. Run `npm run build`.', 404);
  });

  return app;
}
