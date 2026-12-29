import fs from 'node:fs';
import path from 'node:path';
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

function serveStaticFile(filePath: string, reqPath: string): Response | null {
  if (!fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) {
    return null;
  }
  const ext = path.extname(filePath).toLowerCase();
  const contentType = MIME_MAP[ext] || 'application/octet-stream';
  const body = fs.readFileSync(filePath);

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

  return new Response(body, {
    status: 200,
    headers: {
      'Content-Type': contentType,
      'Cache-Control': cacheControl
    }
  });
}

export function createApp(db: RssDatabase, config: AppConfig, scheduler: FeedScheduler): Hono {
  const app = new Hono();
  registerRoutes(app, db, config, scheduler);

  // Serve compiled Vite PWA static assets & SPA fallback
  app.get('*', (c) => {
    const reqPath = new URL(c.req.url).pathname;
    if (reqPath.startsWith('/api/')) {
      return c.json({ error: 'Not Found' }, 404);
    }

    const safeRel = path.normalize(reqPath).replace(/^(\.\.(\/|\\|$))+/, '');
    const candidate = path.join(config.webDistDir, safeRel === '/' ? 'index.html' : safeRel);
    const resolved = path.resolve(candidate);
    if (resolved.startsWith(path.resolve(config.webDistDir))) {
      const staticRes = serveStaticFile(resolved, reqPath);
      if (staticRes) return staticRes;
    }

    const indexPath = path.join(config.webDistDir, 'index.html');
    const spaRes = serveStaticFile(indexPath, '/index.html');
    if (spaRes) return spaRes;

    return c.text('Frontend bundle not built yet. Run `npm run build`.', 404);
  });

  return app;
}
