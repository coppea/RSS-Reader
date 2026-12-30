import type { Hono } from 'hono';
import type { AppConfig } from '../config.js';
import { syncEntryMediaMeta, type RssDatabase } from '../db.js';
import type { BatchEntryContentsInput, SyncResponse } from '../types.js';
import {
  getUnreadTotal,
  listFeedsWithCounts,
  loadEntryDetailsBatch,
  mapEntrySummary
} from './shared.js';

const MAX_SYNC_LIMIT = 300;
const MAX_BATCH_CONTENTS = 30;

function parseNonNegativeIntParam(raw: string | undefined, fallback: number): number | null {
  if (raw === undefined || raw.trim() === '') return fallback;
  if (!/^\d+$/.test(raw.trim())) return null;
  const n = Number(raw.trim());
  if (!Number.isSafeInteger(n) || n < 0) return null;
  return n;
}

export function registerSyncRoutes(app: Hono, db: RssDatabase, config: AppConfig): void {
  // Composite-cursor incremental sync: (updated_at ASC, id ASC)
  app.get('/api/sync', (c) => {
    const sinceTs = parseNonNegativeIntParam(c.req.query('since_ts'), 0);
    const sinceId = parseNonNegativeIntParam(c.req.query('since_id'), 0);
    const limitRaw = parseNonNegativeIntParam(c.req.query('limit'), MAX_SYNC_LIMIT);

    if (sinceTs === null || sinceId === null || limitRaw === null || limitRaw < 1 || limitRaw > MAX_SYNC_LIMIT) {
      return c.json({ error: '无效的同步参数（since_ts/since_id 须为非负整数，limit 须为 1..300）' }, 400);
    }

    const rows = db.prepare(`
      SELECT e.id, e.feed_id, f.title AS feed_title, f.site_url AS feed_site_url,
             e.url, e.title, e.author, e.snippet, e.published_at, e.fetched_at,
             e.updated_at, e.read, e.starred, e.rule_state,
             e.rule_hits_json, e.rule_labels_json, e.rule_actions_json,
             e.has_video, e.thumbnail_raw_url, e.extraction_status, e.media_meta_synced
      FROM entries e
      INNER JOIN feeds f ON f.id = e.feed_id
      WHERE (e.updated_at > ? OR (e.updated_at = ? AND e.id > ?))
      ORDER BY e.updated_at ASC, e.id ASC
      LIMIT ?
    `).all(sinceTs, sinceTs, sinceId, limitRaw + 1) as Record<string, unknown>[];

    const hasMore = rows.length > limitRaw;
    const sliced = hasMore ? rows.slice(0, limitRaw) : rows;
    for (const r of sliced) {
      if (Number(r.media_meta_synced) !== 1) {
        const synced = syncEntryMediaMeta(db, Number(r.id));
        r.has_video = synced.has_video;
        r.thumbnail_raw_url = synced.thumbnail_raw_url;
        r.extraction_status = synced.extraction_status;
        r.media_meta_synced = 1;
      }
    }

    const entries = sliced.map((r) => mapEntrySummary(r, db, config.hmacSecret, config.imgProxyBaseUrl).summary);
    const last = entries[entries.length - 1];
    const nextSinceTs = last ? last.updated_at : sinceTs;
    const nextSinceId = last ? last.id : sinceId;

    const payload: SyncResponse = {
      feeds: listFeedsWithCounts(db),
      entries,
      nextSinceTs,
      nextSinceId,
      hasMore,
      unreadTotal: getUnreadTotal(db),
      serverTime: Date.now()
    };
    return c.json(payload);
  });

  // Batch fetch full article contents (up to 30 IDs per request)
  app.post('/api/entries/contents', async (c) => {
    const body = (await c.req.json().catch(() => null)) as Partial<BatchEntryContentsInput> | null;
    if (!body || !Array.isArray(body.ids) || body.ids.length === 0) {
      return c.json({ error: '缺少 ids 数组' }, 400);
    }

    const uniqueIds: number[] = [];
    const seen = new Set<number>();
    for (const raw of body.ids) {
      if (typeof raw !== 'number' || !Number.isInteger(raw) || raw <= 0) {
        return c.json({ error: 'ids 必须全部为正整数' }, 400);
      }
      if (!seen.has(raw)) {
        seen.add(raw);
        uniqueIds.push(raw);
      }
    }

    if (uniqueIds.length > MAX_BATCH_CONTENTS) {
      return c.json({ error: `单次最多拉取 ${MAX_BATCH_CONTENTS} 篇文章正文` }, 400);
    }

    const payload = loadEntryDetailsBatch(db, config.hmacSecret, uniqueIds, config.imgProxyBaseUrl);
    return c.json(payload);
  });
}
