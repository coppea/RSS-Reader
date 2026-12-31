import type { Hono } from 'hono';
import type { AppConfig } from '../config.js';
import { DEFAULT_CONTENT_CLEANUP_MODE, normalizeContentCleanupMode } from '../content-clean.js';
import { deleteEntryFts, seedDefaultFeeds, type RssDatabase } from '../db.js';
import { getRetentionStatus, purgeExpiredEntries, saveRetentionDays } from '../maintenance.js';
import { generateOpml, parseOpml } from '../opml.js';
import { fetchFeedById, type FeedScheduler } from '../scheduler.js';
import type { CreateFeedInput, OpmlImportResult, UpdateFeedInput } from '../types.js';
import { getFeedWithCounts, listFeedsWithCounts } from './shared.js';

export function registerFeedRoutes(
  app: Hono,
  db: RssDatabase,
  config: AppConfig,
  scheduler: FeedScheduler
): void {
  app.get('/api/feeds', (c) => {
    return c.json(listFeedsWithCounts(db));
  });

  app.post('/api/feeds', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateFeedInput | null;
    const url = body?.url?.trim();
    if (!url || (!url.startsWith('http://') && !url.startsWith('https://'))) {
      return c.json({ error: '请输入有效的 http/https 订阅源地址' }, 400);
    }

    let fallbackTitle = body?.title?.trim() || '';
    if (!fallbackTitle) {
      try {
        fallbackTitle = new URL(url).hostname;
      } catch {
        fallbackTitle = url;
      }
    }

    const now = Date.now();
    const cleanupMode =
      body?.content_cleanup_mode === undefined
        ? DEFAULT_CONTENT_CLEANUP_MODE
        : normalizeContentCleanupMode(body.content_cleanup_mode);
    if (!cleanupMode) {
      return c.json({ error: '无效的文末声明清理档位' }, 400);
    }
    try {
      const res = db.prepare(`
        INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, fetch_fulltext_on_ingest, use_proxy, content_cleanup_mode, next_fetch_at, created_at)
        VALUES (?, '', ?, ?, ?, ?, ?, ?, 0, ?)
      `).run(
        url,
        fallbackTitle,
        body?.group_name?.trim() || '默认',
        Math.max(300, Number(body?.poll_interval_sec ?? 1800)),
        body?.fetch_fulltext_on_ingest ? 1 : 0,
        body?.use_proxy ? 1 : 0,
        cleanupMode,
        now
      );
      const id = Number(res.lastInsertRowid);
      const refresh = await fetchFeedById(db, config, id);
      const feed = getFeedWithCounts(db, id);
      return c.json({ feed, refresh }, 201);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.includes('UNIQUE')) {
        return c.json({ error: '该订阅源已存在' }, 409);
      }
      return c.json({ error: msg }, 400);
    }
  });

  app.patch('/api/feeds/:id', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const body = (await c.req.json().catch(() => null)) as UpdateFeedInput | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);

    const existing = db.prepare('SELECT id, content_cleanup_mode FROM feeds WHERE id = ?').get(id) as
      | { id: number; content_cleanup_mode: string | null }
      | undefined;
    if (!existing) return c.json({ error: 'Feed not found' }, 404);

    if (body.content_cleanup_mode !== undefined) {
      const nextMode = normalizeContentCleanupMode(body.content_cleanup_mode);
      if (!nextMode) return c.json({ error: '无效的文末声明清理档位' }, 400);
      if (nextMode !== existing.content_cleanup_mode) {
        db.prepare('UPDATE feeds SET content_cleanup_mode = ? WHERE id = ?').run(nextMode, id);
        // Cached article details carry the old cleaned html: bump entries so clients refetch.
        db.prepare('UPDATE entries SET updated_at = ? WHERE feed_id = ?').run(Date.now(), id);
      }
    }

    if (body.title !== undefined) {
      const trimmedTitle = body.title.trim();
      if (!trimmedTitle) return c.json({ error: '订阅名称不能为空' }, 400);
      db.prepare('UPDATE feeds SET title = ? WHERE id = ?').run(trimmedTitle, id);
    }
    if (body.group_name !== undefined) {
      db.prepare('UPDATE feeds SET group_name = ? WHERE id = ?').run(body.group_name.trim() || '默认', id);
    }
    if (body.enabled !== undefined) {
      db.prepare('UPDATE feeds SET enabled = ? WHERE id = ?').run(body.enabled ? 1 : 0, id);
    }
    if (body.poll_interval_sec !== undefined) {
      db.prepare('UPDATE feeds SET poll_interval_sec = ? WHERE id = ?').run(Math.max(300, Number(body.poll_interval_sec)), id);
    }
    if (body.fetch_fulltext_on_ingest !== undefined) {
      db.prepare('UPDATE feeds SET fetch_fulltext_on_ingest = ? WHERE id = ?').run(body.fetch_fulltext_on_ingest ? 1 : 0, id);
    }
    if (body.use_proxy !== undefined) {
      db.prepare('UPDATE feeds SET use_proxy = ? WHERE id = ?').run(body.use_proxy ? 1 : 0, id);
    }

    return c.json(getFeedWithCounts(db, id));
  });

  app.delete('/api/feeds/:id', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const existing = db.prepare('SELECT id FROM feeds WHERE id = ?').get(id) as
      | { id: number }
      | undefined;
    if (!existing) return c.json({ error: 'Feed not found' }, 404);
    const entryIds = db.prepare('SELECT id FROM entries WHERE feed_id = ?').all(id) as Array<{ id: number }>;
    for (const e of entryIds) {
      deleteEntryFts(db, e.id);
    }
    db.prepare('DELETE FROM feeds WHERE id = ?').run(id);
    return c.json({ ok: true });
  });

  app.post('/api/feeds/:id/refresh', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const result = await fetchFeedById(db, config, id);
    return c.json(result, result.status === 'error' && result.error === 'Feed not found' ? 404 : 200);
  });

  app.post('/api/feeds/refresh-all', async (c) => {
    const results = await scheduler.refreshAll();
    return c.json({ results });
  });

  app.post('/api/feeds/seed-defaults', (c) => {
    return c.json(seedDefaultFeeds(db));
  });

  app.post('/api/feeds/import-opml', async (c) => {
    const body = (await c.req.json().catch(() => null)) as { xml?: string } | null;
    const xml = body?.xml || '';
    if (!xml.trim()) return c.json({ error: 'OPML 内容为空' }, 400);

    let parsed;
    try {
      parsed = parseOpml(xml);
    } catch (err) {
      return c.json({ error: err instanceof Error ? err.message : 'OPML 解析失败' }, 400);
    }

    const now = Date.now();
    const stmt = db.prepare(`
      INSERT OR IGNORE INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at)
      VALUES (?, ?, ?, ?, 0, ?)
    `);

    const result: OpmlImportResult = { added: 0, skipped: 0, total: parsed.length, errors: [] };
    for (const f of parsed) {
      try {
        const res = stmt.run(f.url, f.siteUrl, f.title, f.groupName, now);
        if (Number(res.changes) > 0) result.added += 1;
        else result.skipped += 1;
      } catch (err) {
        result.errors.push(`${f.url}: ${err instanceof Error ? err.message : String(err)}`);
      }
    }
    return c.json(result);
  });

  app.get('/api/feeds/export-opml', () => {
    const rows = db.prepare(`
      SELECT title, url, site_url, group_name
      FROM feeds
      ORDER BY group_name ASC, title ASC, id ASC
    `).all() as Array<{ title: string; url: string; site_url: string; group_name: string }>;

    const xml = generateOpml(rows);
    return new Response(xml, {
      status: 200,
      headers: {
        'Content-Type': 'application/xml; charset=utf-8',
        'Content-Disposition': 'attachment; filename="rss-reader-feeds.opml"',
        'Cache-Control': 'no-store'
      }
    });
  });

  // Data Governance / Retention Maintenance
  app.get('/api/maintenance/retention', (c) => {
    return c.json(getRetentionStatus(db));
  });

  app.put('/api/maintenance/retention', async (c) => {
    const body = (await c.req.json().catch(() => null)) as { retentionDays?: number } | null;
    if (!body || body.retentionDays === undefined) {
      return c.json({ error: '缺少 retentionDays 参数' }, 400);
    }
    try {
      return c.json(saveRetentionDays(db, Number(body.retentionDays)));
    } catch (err) {
      return c.json({ error: err instanceof Error ? err.message : '参数无效' }, 400);
    }
  });

  app.post('/api/maintenance/purge', async (c) => {
    const body = (await c.req.json().catch(() => ({}))) as { retentionDays?: number };
    return c.json(purgeExpiredEntries(db, body.retentionDays));
  });
}
