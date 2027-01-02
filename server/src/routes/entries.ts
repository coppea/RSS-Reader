import type { Hono } from 'hono';
import type { AppConfig } from '../config.js';
import { syncEntriesMediaMeta, type RssDatabase } from '../db.js';
import { extractFullArticle } from '../extractor.js';
import { getOrigin, reportHostNeedsProxy, rewriteHtmlImages } from '../img-proxy.js';
import type {
  BatchEntryStateInput,
  BatchEntryStateResponse,
  EntryFilter,
  MarkAllReadResponse,
  TimelineResponse
} from '../types.js';
import {
  escapeLikePattern,
  getUnreadTotal,
  loadEntryDetail,
  mapEntrySummary,
  parseCursor,
  sanitizeFtsQuery
} from './shared.js';

export function registerEntryRoutes(app: Hono, db: RssDatabase, config: AppConfig): void {
  // Timeline with Keyset cursor + FTS5 trigram search + group/label/hidden filters
  app.get('/api/timeline', (c) => {
    const feedIdRaw = c.req.query('feedId');
    const group = (c.req.query('group') || '').trim();
    const label = (c.req.query('label') || '').trim();
    const filter = (c.req.query('filter') || 'all') as EntryFilter;
    const q = (c.req.query('q') || '').trim();
    const cursor = parseCursor(c.req.query('cursor'));
    const rawLimit = Number(c.req.query('limit') || 30);
    const limit = Number.isFinite(rawLimit) ? Math.max(1, Math.min(100, Math.trunc(rawLimit))) : 30;

    const where: string[] = [filter === 'hidden' ? "e.rule_state = 'hidden'" : "e.rule_state != 'hidden'"];
    const params: (string | number)[] = [];

    if (feedIdRaw && Number.isFinite(Number(feedIdRaw))) {
      where.push('e.feed_id = ?');
      params.push(Number(feedIdRaw));
    } else if (group) {
      where.push('f.group_name = ?');
      params.push(group);
    }
    if (label) {
      where.push('EXISTS (SELECT 1 FROM json_each(e.rule_labels_json) WHERE value = ?)');
      params.push(label);
    }
    if (filter === 'unread') {
      where.push('e.read = 0');
    } else if (filter === 'starred') {
      where.push('e.starred = 1');
    }
    if (cursor) {
      where.push('(e.published_at < ? OR (e.published_at = ? AND e.id < ?))');
      params.push(cursor.publishedAt, cursor.publishedAt, cursor.id);
    }

    let joinFts = '';
    if (q) {
      if (q.length >= 3) {
        joinFts = 'INNER JOIN entries_fts fts ON fts.rowid = e.id';
        where.push('entries_fts MATCH ?');
        params.push(sanitizeFtsQuery(q));
      } else {
        const like = `%${escapeLikePattern(q)}%`;
        where.push("(e.title LIKE ? ESCAPE '\\' OR e.snippet LIKE ? ESCAPE '\\')");
        params.push(like, like);
      }
    }

    const sql = `
      SELECT e.id, e.feed_id, f.title AS feed_title, f.site_url AS feed_site_url,
             e.url, e.title, e.author, e.snippet, e.published_at, e.fetched_at,
             e.updated_at, e.read, e.starred, e.rule_state,
             e.rule_hits_json, e.rule_labels_json, e.rule_actions_json,
             e.has_video, e.thumbnail_raw_url, e.extraction_status, e.media_meta_synced
      FROM entries e
      INNER JOIN feeds f ON f.id = e.feed_id
      ${joinFts}
      WHERE ${where.join(' AND ')}
      ORDER BY e.published_at DESC, e.id DESC
      LIMIT ?
    `;

    const rows = db.prepare(sql).all(...params, limit + 1) as Record<string, unknown>[];
    const hasMore = rows.length > limit;
    const sliced = hasMore ? rows.slice(0, limit) : rows;
    syncEntriesMediaMeta(db, sliced);
    const items = sliced.map((r) => mapEntrySummary(r, db, config.hmacSecret).summary);
    const last = items[items.length - 1];
    const nextCursor = hasMore && last ? `${last.published_at}:${last.id}` : null;

    const payload: TimelineResponse = { items, nextCursor, hasMore, unreadTotal: getUnreadTotal(db) };
    return c.json(payload);
  });

  app.get('/api/entries/:id', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const detail = loadEntryDetail(db, config.hmacSecret, id);
    if (!detail) return c.json({ error: 'Entry not found' }, 404);
    return c.json(detail);
  });

  app.post('/api/entries/batch-state', async (c) => {
    const body = (await c.req.json().catch(() => null)) as BatchEntryStateInput | null;
    if (!body || !Array.isArray(body.ids) || body.ids.length === 0) {
      return c.json({ error: '缺少 ids 数组' }, 400);
    }
    if (body.read === undefined && body.starred === undefined) {
      return c.json({ error: '至少需要提供 read 或 starred 字段' }, 400);
    }
    const cleanIds = Array.from(
      new Set(
        body.ids
          .map((n) => Number(n))
          .filter((n) => Number.isInteger(n) && n > 0)
      )
    ).slice(0, 500);
    if (cleanIds.length === 0) {
      return c.json({ error: '没有有效的文章 ID' }, 400);
    }

    const sets: string[] = ['updated_at = ?'];
    const baseParams: Array<number> = [Date.now()];
    if (body.read !== undefined) {
      sets.push('read = ?');
      baseParams.push(body.read ? 1 : 0);
    }
    if (body.starred !== undefined) {
      sets.push('starred = ?');
      baseParams.push(body.starred ? 1 : 0);
    }

    const placeholders = cleanIds.map(() => '?').join(', ');
    let updated = 0;
    db.exec('BEGIN');
    try {
      const res = db
        .prepare(`UPDATE entries SET ${sets.join(', ')} WHERE id IN (${placeholders})`)
        .run(...baseParams, ...cleanIds);
      updated = Number(res.changes);
      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }

    const payload: BatchEntryStateResponse = { updated, ids: cleanIds };
    return c.json(payload);
  });

  app.post('/api/entries/:id/extract', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const result = await extractFullArticle(db, config, id);

    const row = db.prepare(`
      SELECT e.url, f.site_url AS feed_site_url, c.extracted_html, c.plain_text, c.extraction_status, c.extraction_error
      FROM entries e
      INNER JOIN feeds f ON f.id = e.feed_id
      LEFT JOIN contents c ON c.entry_id = e.id
      WHERE e.id = ?
    `).get(id) as Record<string, unknown> | undefined;

    if (!row) return c.json({ error: 'Entry not found' }, 404);
    const origin = getOrigin(String(row.url)) || getOrigin(String(row.feed_site_url || ''));
    return c.json({
      status: result.status,
      method: result.method,
      error: result.error ?? null,
      extracted_html: row.extracted_html
        ? rewriteHtmlImages(String(row.extracted_html), origin, db, config.hmacSecret)
        : null,
      plain_text: String(row.plain_text || '')
    });
  });

  app.post('/api/entries/:id/state', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const body = (await c.req.json().catch(() => null)) as { read?: boolean; starred?: boolean } | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);

    const existing = db.prepare('SELECT id, read, starred FROM entries WHERE id = ?').get(id) as
      | { id: number; read: number; starred: number }
      | undefined;
    if (!existing) return c.json({ error: 'Entry not found' }, 404);

    const nextRead = body.read !== undefined ? (body.read ? 1 : 0) : existing.read;
    const nextStarred = body.starred !== undefined ? (body.starred ? 1 : 0) : existing.starred;
    const now = Date.now();
    db.prepare('UPDATE entries SET read = ?, starred = ?, updated_at = ? WHERE id = ?').run(
      nextRead,
      nextStarred,
      now,
      id
    );
    return c.json({ id, read: nextRead === 1, starred: nextStarred === 1, updated_at: now });
  });

  app.post('/api/entries/mark-all-read', async (c) => {
    const raw = (await c.req.json().catch(() => null)) as { feedId?: unknown; group?: unknown } | null;
    const body = raw && typeof raw === 'object' ? raw : {};
    const where: string[] = ['read = 0'];
    const whereParams: Array<string | number> = [];

    if (body.feedId !== undefined && body.feedId !== null) {
      const feedId = Number(body.feedId);
      if (!Number.isFinite(feedId) || feedId <= 0) {
        return c.json({ error: '无效的订阅源 ID' }, 400);
      }
      where.push('feed_id = ?');
      whereParams.push(feedId);
    } else if (body.group !== undefined && body.group !== null && typeof body.group !== 'string') {
      return c.json({ error: '无效的分组名称' }, 400);
    } else if (typeof body.group === 'string' && body.group.trim()) {
      where.push('feed_id IN (SELECT id FROM feeds WHERE group_name = ?)');
      whereParams.push(body.group.trim());
    }

    const whereSql = where.join(' AND ');
    const now = Date.now();
    let updated = 0;
    let ids: number[] = [];
    db.exec('BEGIN');
    try {
      const rows = db
        .prepare(`SELECT id FROM entries WHERE ${whereSql} ORDER BY published_at DESC, id DESC LIMIT 2000`)
        .all(...whereParams) as Array<{ id: number }>;
      ids = rows.map((r) => Number(r.id));
      const res = db
        .prepare(`UPDATE entries SET read = 1, updated_at = ? WHERE ${whereSql}`)
        .run(now, ...whereParams);
      updated = Number(res.changes);
      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }

    const payload: MarkAllReadResponse = { updated, ids };
    return c.json(payload);
  });

  app.post('/api/img-hosts/report', async (c) => {
    const body = (await c.req.json().catch(() => null)) as { host?: unknown } | null;
    const host = typeof body?.host === 'string' ? body.host.trim().toLowerCase() : '';
    if (!host) return c.json({ error: 'Missing host' }, 400);
    reportHostNeedsProxy(db, host);
    return c.json({ ok: true, host });
  });
}
