import type { Hono } from 'hono';
import { createAuthMiddleware, isAuthenticated } from '../auth.js';
import type { AppConfig } from '../config.js';
import type { RssDatabase } from '../db.js';
import { handleImageProxy } from '../img-proxy.js';
import type { FeedScheduler } from '../scheduler.js';
import type { HealthResponse } from '../types.js';
import { registerAiRoutes } from './ai.js';
import { registerEntryRoutes } from './entries.js';
import { registerFeedRoutes } from './feeds.js';
import { registerRuleRoutes } from './rules.js';
import { registerSyncRoutes } from './sync.js';

const startedAt = Date.now();

export function registerRoutes(app: Hono, db: RssDatabase, config: AppConfig, scheduler: FeedScheduler): void {
  // Public image proxy (HMAC-protected; kept as fallback when IMG_PROXY_BASE_URL is unset)
  app.get('/img', (c) => handleImageProxy(c, db, config));

  // Public health check
  app.get('/api/health', (c) => {
    const now = Date.now();
    const feedCount = Number((db.prepare('SELECT COUNT(*) AS c FROM feeds').get() as { c: number }).c);
    const entryCount = Number((db.prepare('SELECT COUNT(*) AS c FROM entries').get() as { c: number }).c);
    const unreadCount = Number((db.prepare('SELECT COUNT(*) AS c FROM entries WHERE read = 0').get() as { c: number }).c);
    const dueFeedCount = Number((db.prepare('SELECT COUNT(*) AS c FROM feeds WHERE enabled = 1 AND next_fetch_at <= ?').get(now) as { c: number }).c);

    const payload: HealthResponse = {
      ok: true,
      uptimeSec: Math.round((now - startedAt) / 1000),
      feedCount,
      entryCount,
      unreadCount,
      dueFeedCount,
      timestamp: now
    };
    return c.json(payload);
  });

  // Bearer token probe used by Android client connection check
  app.get('/api/session', (c) => {
    return c.json({ authenticated: isAuthenticated(c, config) });
  });

  // Protected API middleware
  const authMw = createAuthMiddleware(config);
  app.use('/api/sync', authMw);
  app.use('/api/feeds', authMw);
  app.use('/api/feeds/*', authMw);
  app.use('/api/timeline', authMw);
  app.use('/api/entries', authMw);
  app.use('/api/entries/*', authMw);
  app.use('/api/img-hosts/*', authMw);
  app.use('/api/rules', authMw);
  app.use('/api/rules/*', authMw);
  app.use('/api/ai/*', authMw);
  app.use('/api/maintenance/*', authMw);

  registerSyncRoutes(app, db, config);
  registerFeedRoutes(app, db, config, scheduler);
  registerEntryRoutes(app, db, config);
  registerRuleRoutes(app, db);
  registerAiRoutes(app, db, config);
}
