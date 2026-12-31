import type { Hono } from 'hono';
import type { AppConfig } from '../config.js';
import { syncEntryMediaMeta, type RssDatabase } from '../db.js';
import { extractFullArticle } from '../extractor.js';
import { cleanArticleHtml, normalizeContentCleanupMode, DEFAULT_CONTENT_CLEANUP_MODE } from '../content-clean.js';
import { getOrigin, reportHostNeedsProxy, rewriteHtmlImages } from '../img-proxy.js';
import { applyRewrites, type StoredRuleActions } from '../rules.js';
import type {
  BatchEntryStateInput,
  BatchEntryStateResponse,
  EntryFilter,
  TimelineResponse
} from '../types.js';
import {
  escapeLikePattern,
  getUnreadTotal,
  loadEntryDetail,
  mapEntrySummary,
  parseCursor,
  parseJsonSafe,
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
    const limit = Math.max(1, Math.min(100, Number(c.req.query('limit') || 30)));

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
    for (const r of sliced) {
      if (Number(r.media_meta_synced) !== 1) {
        const synced = syncEntryMediaMeta(db, Number(r.id));
        r.has_video = synced.has_video;
        r.thumbnail_raw_url = synced.thumbnail_raw_url;
        r.extraction_status = synced.extraction_status;
        r.media_meta_synced = 1;
      }
    }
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
      SELECT e.url, e.rule_actions_json, f.site_url AS feed_site_url,
             f.content_cleanup_mode AS content_cleanup_mode,
             c.extracted_html, c.plain_text, c.extraction_status, c.extraction_error
      FROM entries e
      INNER JOIN feeds f ON f.id = e.feed_id
      LEFT JOIN contents c ON c.entry_id = e.id
      WHERE e.id = ?
    `).get(id) as Record<string, unknown> | undefined;

    if (!row) return c.json({ error: 'Entry not found' }, 404);
    const origin = getOrigin(String(row.url)) || getOrigin(String(row.feed_site_url || ''));
    const actions = parseJsonSafe<StoredRuleActions>(row.rule_actions_json, {});
    const cleanupMode =
      normalizeContentCleanupMode(row.content_cleanup_mode) ?? DEFAULT_CONTENT_CLEANUP_MODE;
    const rewrittenExtractedHtml = row.extracted_html
      ? cleanArticleHtml(
          applyRewrites(String(row.extracted_html), actions.rewrites, 'html'),
          cleanupMode
        )
      : null;
    return c.json({
      status: result.status,
      method: result.method,
      error: result.error ?? null,
      extracted_html: rewrittenExtractedHtml
        ? rewriteHtmlImages(rewrittenExtractedHtml, origin, db, config.hmacSecret)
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
    const body = (await c.req.json().catch(() => ({}))) as { feedId?: number; group?: string };
    const now = Date.now();
    let res;
    if (body.feedId && Number.isFinite(Number(body.feedId))) {
      res = db.prepare('UPDATE entries SET read = 1, updated_at = ? WHERE feed_id = ? AND read = 0').run(
        now,
        Number(body.feedId)
      );
    } else if (body.group && body.group.trim()) {
      res = db.prepare(`
        UPDATE entries SET read = 1, updated_at = ?
        WHERE read = 0 AND feed_id IN (SELECT id FROM feeds WHERE group_name = ?)
      `).run(now, body.group.trim());
    } else {
      res = db.prepare('UPDATE entries SET read = 1, updated_at = ? WHERE read = 0').run(now);
    }
    return c.json({ updated: Number(res.changes) });
  });

  app.post('/api/img-hosts/report', async (c) => {
    const body = (await c.req.json().catch(() => null)) as { host?: string } | null;
    const host = body?.host?.trim().toLowerCase();
    if (!host) return c.json({ error: 'Missing host' }, 400);
    reportHostNeedsProxy(db, host);
    return c.json({ ok: true, host });
  });
}
