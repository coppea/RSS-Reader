import { promisify } from 'node:util';
import zlib from 'node:zlib';
import { Hono } from 'hono';

const brotliCompressAsync = promisify(zlib.brotliCompress);
const gzipAsync = promisify(zlib.gzip);
import type { AppConfig } from './config.js';
import type { RssDatabase } from './db.js';
import { registerRoutes } from './routes/index.js';
import type { FeedScheduler } from './scheduler.js';

const MIN_COMPRESS_BYTES = 1024;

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
      compressed = await brotliCompressAsync(raw, {
        params: { [zlib.constants.BROTLI_PARAM_QUALITY]: 4 }
      });
      headers.set('Content-Encoding', 'br');
    } else {
      compressed = await gzipAsync(raw, { level: 6 });
      headers.set('Content-Encoding', 'gzip');
    }

    c.res = new Response(new Uint8Array(compressed), {
      status: res.status,
      headers
    });
  });

  registerRoutes(app, db, config, scheduler);

  app.notFound((c) => c.json({ error: 'Not Found' }, 404));

  return app;
}
