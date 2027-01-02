import type { Hono } from 'hono';
import type { AppConfig } from '../config.js';
import { deleteEntryFts, seedDefaultFeeds, type RssDatabase } from '../db.js';
import { getRetentionStatus, purgeExpiredEntries, saveRetentionDays } from '../maintenance.js';
import { generateOpml, parseOpml } from '../opml.js';
import { normalizeRsshubUrl } from '../rsshub.js';
import { fetchFeedById, type FeedScheduler } from '../scheduler.js';
import type { CreateFeedInput, GroupRenameInput, GroupRenameResponse, OpmlImportResult, UpdateFeedInput } from '../types.js';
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
    const rawUrl = typeof body?.url === 'string' ? body.url.trim() : '';
    const rsshubUrl = normalizeRsshubUrl(rawUrl);
    const url = rsshubUrl ?? rawUrl;
    if (!url || (!rsshubUrl && !url.startsWith('http://') && !url.startsWith('https://'))) {
      return c.json({ error: '请输入有效的 http/https 或 rsshub:// 订阅源地址' }, 400);
    }
    if (rsshubUrl && url.length > 2000) {
      return c.json({ error: 'RSSHub 路由过长' }, 400);
    }

    let fallbackTitle = typeof body?.title === 'string' ? body.title.trim() : '';
    if (!fallbackTitle) {
      // rsshub:// 源用规范化地址占位，isPlaceholderFeedTitle 会在首次成功抓取后用真实标题替换
      if (rsshubUrl) fallbackTitle = url;
      else {
        try {
          fallbackTitle = new URL(url).hostname;
        } catch {
          fallbackTitle = url;
        }
      }
    }

    const rawPollInterval = Number(body?.poll_interval_sec ?? 1800);
    const pollInterval = Number.isFinite(rawPollInterval) ? Math.max(300, Math.trunc(rawPollInterval)) : 1800;
    const groupName = typeof body?.group_name === 'string' ? body.group_name.trim() || '默认' : '默认';
    const now = Date.now();
    try {
      const res = db.prepare(`
        INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, fetch_fulltext_on_ingest, use_proxy, next_fetch_at, created_at)
        VALUES (?, '', ?, ?, ?, ?, ?, 0, ?)
      `).run(
        url,
        fallbackTitle,
        groupName,
        Math.trunc(pollInterval),
        body?.fetch_fulltext_on_ingest ? 1 : 0,
        body?.use_proxy ? 1 : 0,
        now
      );
      const id = Number(res.lastInsertRowid);
      if (body?.async_fetch === true) {
        const feed = getFeedWithCounts(db, id);
        setImmediate(() => {
          void fetchFeedById(db, config, id).catch(() => {});
        });
        return c.json(
          { feed, refresh: { feedId: id, status: 'queued', added: 0, skipped: 0 } },
          201
        );
      }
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

    const existing = db.prepare('SELECT id FROM feeds WHERE id = ?').get(id) as
      | { id: number }
      | undefined;
    if (!existing) return c.json({ error: 'Feed not found' }, 404);

    const nextTitle = body.title !== undefined
      ? (typeof body.title === 'string' ? body.title.trim() : '')
      : null;
    if (nextTitle !== null && !nextTitle) {
      return c.json({ error: '订阅名称不能为空' }, 400);
    }
    let nextGroupName: string | null = null;
    if (body.group_name !== undefined) {
      if (typeof body.group_name !== 'string') {
        return c.json({ error: '分组名称无效' }, 400);
      }
      nextGroupName = body.group_name.trim() || '默认';
    }
    let nextPollInterval: number | null = null;
    if (body.poll_interval_sec !== undefined) {
      const rawPollInterval = Number(body.poll_interval_sec);
      if (!Number.isFinite(rawPollInterval)) {
        return c.json({ error: '轮询间隔无效' }, 400);
      }
      nextPollInterval = Math.max(300, Math.trunc(rawPollInterval));
    }

    if (nextTitle !== null) {
      db.prepare('UPDATE feeds SET title = ? WHERE id = ?').run(nextTitle, id);
    }
    if (nextGroupName !== null) {
      db.prepare('UPDATE feeds SET group_name = ? WHERE id = ?').run(nextGroupName, id);
    }
    if (body.enabled !== undefined) {
      db.prepare('UPDATE feeds SET enabled = ? WHERE id = ?').run(body.enabled ? 1 : 0, id);
    }
    if (nextPollInterval !== null) {
      db.prepare('UPDATE feeds SET poll_interval_sec = ? WHERE id = ?').run(nextPollInterval, id);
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
    const body = (await c.req.json().catch(() => null)) as { xml?: unknown } | null;
    const xml = typeof body?.xml === 'string' ? body.xml : '';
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
    const raw = (await c.req.json().catch(() => null)) as { retentionDays?: number } | null;
    const body = raw && typeof raw === 'object' ? raw : {};
    return c.json(purgeExpiredEntries(db, body.retentionDays));
  });

  app.post('/api/groups/rename', async (c) => {
    const body = (await c.req.json().catch(() => null)) as Partial<GroupRenameInput> | null;
    if (!body || typeof body !== 'object') {
      return c.json({ error: 'Invalid JSON' }, 400);
    }
    const from = typeof body.from === 'string' ? body.from.trim() : '';
    const to = typeof body.to === 'string' ? body.to.trim() : '';
    if (!from || !to) {
      return c.json({ error: '分组名称不能为空' }, 400);
    }
    if (from === '默认') {
      return c.json({ error: '默认分组不能重命名或解散' }, 400);
    }
    if (from === to) {
      const payload: GroupRenameResponse = {
        feedsUpdated: 0,
        rulesUpdated: 0,
        feeds: listFeedsWithCounts(db)
      };
      return c.json(payload);
    }

    const updateRules = body.updateRules !== false;
    let feedsUpdated = 0;
    let rulesUpdated = 0;
    db.exec('BEGIN');
    try {
      const feedRes = db.prepare('UPDATE feeds SET group_name = ? WHERE group_name = ?').run(to, from);
      feedsUpdated = Number(feedRes.changes);
      if (updateRules) {
        const ruleRes = db
          .prepare("UPDATE rules SET group_name = ?, updated_at = ? WHERE scope = 'group' AND group_name = ?")
          .run(to, Date.now(), from);
        rulesUpdated = Number(ruleRes.changes);
      }
      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }

    const payload: GroupRenameResponse = {
      feedsUpdated,
      rulesUpdated,
      feeds: listFeedsWithCounts(db)
    };
    return c.json(payload);
  });
}
