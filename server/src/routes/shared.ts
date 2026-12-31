import type { RssDatabase } from '../db.js';
import { syncEntryMediaMeta } from '../db.js';
import { cleanArticleHtml, normalizeContentCleanupMode, DEFAULT_CONTENT_CLEANUP_MODE } from '../content-clean.js';
import { getOrigin, resolveThumbnailUrl, rewriteHtmlImages } from '../img-proxy.js';
import { applyRewrites, type StoredRuleActions } from '../rules.js';
import type {
  BatchEntryContentsResponse,
  EntryDetail,
  EntrySummary,
  Feed,
  RuleHit
} from '../types.js';

export function mapFeedRow(row: Record<string, unknown>): Feed {
  return {
    id: Number(row.id),
    url: String(row.url),
    site_url: String(row.site_url || ''),
    title: String(row.title),
    group_name: String(row.group_name || '默认'),
    icon_url: row.icon_url ? String(row.icon_url) : null,
    enabled: Number(row.enabled) === 1,
    poll_interval_sec: Number(row.poll_interval_sec),
    fetch_fulltext_on_ingest: Number(row.fetch_fulltext_on_ingest) === 1,
    use_proxy: Number(row.use_proxy) === 1,
    content_cleanup_mode:
      normalizeContentCleanupMode(row.content_cleanup_mode) ?? DEFAULT_CONTENT_CLEANUP_MODE,
    etag: row.etag ? String(row.etag) : null,
    last_modified: row.last_modified ? String(row.last_modified) : null,
    last_fetched_at: row.last_fetched_at != null ? Number(row.last_fetched_at) : null,
    next_fetch_at: Number(row.next_fetch_at),
    consecutive_failures: Number(row.consecutive_failures),
    last_error: row.last_error ? String(row.last_error) : null,
    unread_count: Number(row.unread_count ?? 0),
    total_count: Number(row.total_count ?? 0),
    created_at: Number(row.created_at)
  };
}

export function listFeedsWithCounts(db: RssDatabase): Feed[] {
  const rows = db.prepare(`
    SELECT f.*,
      COALESCE(agg.unread_count, 0) AS unread_count,
      COALESCE(agg.total_count, 0) AS total_count
    FROM feeds f
    LEFT JOIN (
      SELECT feed_id,
             COUNT(*) AS total_count,
             SUM(CASE WHEN read = 0 AND rule_state != 'hidden' THEN 1 ELSE 0 END) AS unread_count
      FROM entries
      GROUP BY feed_id
    ) agg ON agg.feed_id = f.id
    ORDER BY f.group_name ASC, f.title ASC, f.id ASC
  `).all() as Record<string, unknown>[];
  return rows.map(mapFeedRow);
}

export function getFeedWithCounts(db: RssDatabase, id: number): Feed | null {
  const row = db.prepare(`
    SELECT f.*,
      (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id AND e.read = 0 AND e.rule_state != 'hidden') AS unread_count,
      (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id) AS total_count
    FROM feeds f WHERE f.id = ?
  `).get(id) as Record<string, unknown> | undefined;
  return row ? mapFeedRow(row) : null;
}

export function getUnreadTotal(db: RssDatabase): number {
  return Number(
    (db.prepare("SELECT COUNT(*) AS c FROM entries WHERE read = 0 AND rule_state != 'hidden'").get() as { c: number }).c
  );
}

export function parseJsonSafe<T>(raw: unknown, fallback: T): T {
  if (typeof raw !== 'string' || !raw) return fallback;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

export function mapEntrySummary(
  row: Record<string, unknown>,
  db: RssDatabase,
  hmacSecret: string
): { summary: EntrySummary; actions: StoredRuleActions } {
  const labels = parseJsonSafe<string[]>(row.rule_labels_json, []);
  const ruleHits = parseJsonSafe<RuleHit[]>(row.rule_hits_json, []);
  const actions = parseJsonSafe<StoredRuleActions>(row.rule_actions_json, {});
  const origin = getOrigin(String(row.url || '')) || getOrigin(String(row.feed_site_url || ''));
  const thumb = resolveThumbnailUrl(
    row.thumbnail_raw_url ? String(row.thumbnail_raw_url) : null,
    origin,
    db,
    hmacSecret
  );

  return {
    summary: {
      id: Number(row.id),
      feed_id: Number(row.feed_id),
      feed_title: String(row.feed_title),
      feed_site_url: String(row.feed_site_url || ''),
      url: String(row.url),
      title: applyRewrites(String(row.title), actions.rewrites, 'title'),
      author: row.author ? String(row.author) : null,
      snippet: String(row.snippet || ''),
      published_at: Number(row.published_at),
      fetched_at: Number(row.fetched_at),
      updated_at: Number(row.updated_at),
      read: Number(row.read) === 1,
      starred: Number(row.starred) === 1,
      rule_state: String(row.rule_state || 'normal'),
      labels: Array.isArray(labels) ? labels : [],
      rule_hits: Array.isArray(ruleHits) ? ruleHits : [],
      skip_ai: Boolean(actions.skip_ai),
      auto_summary: Boolean(actions.auto_summary),
      auto_translate: Boolean(actions.auto_translate),
      has_video: Number(row.has_video) === 1,
      thumbnail_url: thumb.url,
      thumbnail_proxy_url: thumb.proxyUrl,
      thumbnail_host: thumb.host,
      extraction_status: (String(row.extraction_status || 'none') as 'none' | 'ok' | 'failed')
    },
    actions
  };
}

export function parseCursor(raw: string | undefined): { publishedAt: number; id: number } | null {
  if (!raw) return null;
  const [pStr, idStr] = raw.split(':');
  const publishedAt = Number(pStr);
  const id = Number(idStr);
  if (!Number.isFinite(publishedAt) || !Number.isFinite(id)) return null;
  return { publishedAt, id };
}

export function sanitizeFtsQuery(q: string): string {
  return `"${q.replace(/"/g, '""')}"`;
}

export function escapeLikePattern(q: string): string {
  return q.replace(/[\\%_]/g, '\\$&');
}

function mapDetailRow(
  row: Record<string, unknown>,
  db: RssDatabase,
  hmacSecret: string
): EntryDetail {
  const entryId = Number(row.id);
  if (Number(row.media_meta_synced) !== 1) {
    const synced = syncEntryMediaMeta(db, entryId, {
      feedHtml: String(row.feed_html || ''),
      extractedHtml: row.extracted_html ? String(row.extracted_html) : null,
      extractionStatus: String(row.content_extraction_status || 'none')
    });
    row.has_video = synced.has_video;
    row.thumbnail_raw_url = synced.thumbnail_raw_url;
    row.extraction_status = synced.extraction_status;
    row.media_meta_synced = 1;
  }

  const { summary, actions } = mapEntrySummary(row, db, hmacSecret);
  const origin = getOrigin(String(row.url)) || getOrigin(String(row.feed_site_url || ''));
  const cleanupMode =
    normalizeContentCleanupMode(row.content_cleanup_mode) ?? DEFAULT_CONTENT_CLEANUP_MODE;
  const rewrittenFeedHtml = cleanArticleHtml(
    applyRewrites(String(row.feed_html || ''), actions.rewrites, 'html'),
    cleanupMode
  );
  const rewrittenExtractedHtml = row.extracted_html
    ? cleanArticleHtml(
        applyRewrites(String(row.extracted_html), actions.rewrites, 'html'),
        cleanupMode
      )
    : null;

  return {
    ...summary,
    feed_html: rewriteHtmlImages(rewrittenFeedHtml, origin, db, hmacSecret),
    extracted_html: rewrittenExtractedHtml
      ? rewriteHtmlImages(rewrittenExtractedHtml, origin, db, hmacSecret)
      : null,
    plain_text: String(row.plain_text || ''),
    extraction_error: row.extraction_error ? String(row.extraction_error) : null
  };
}

const ENTRY_DETAIL_SELECT = `
  SELECT e.id, e.feed_id, f.title AS feed_title, f.site_url AS feed_site_url,
         f.content_cleanup_mode AS content_cleanup_mode,
         e.url, e.title, e.author, e.snippet, e.published_at, e.fetched_at,
         e.updated_at, e.read, e.starred, e.rule_state,
         e.rule_hits_json, e.rule_labels_json, e.rule_actions_json,
         e.has_video, e.thumbnail_raw_url, e.extraction_status, e.media_meta_synced,
         COALESCE(c.feed_html, '') AS feed_html,
         c.extracted_html,
         COALESCE(c.plain_text, '') AS plain_text,
         COALESCE(c.extraction_status, 'none') AS content_extraction_status,
         c.extraction_error
  FROM entries e
  INNER JOIN feeds f ON f.id = e.feed_id
  LEFT JOIN contents c ON c.entry_id = e.id
`;

export function loadEntryDetail(
  db: RssDatabase,
  hmacSecret: string,
  id: number
): EntryDetail | null {
  const row = db.prepare(`${ENTRY_DETAIL_SELECT} WHERE e.id = ?`).get(id) as Record<string, unknown> | undefined;
  if (!row) return null;
  return mapDetailRow(row, db, hmacSecret);
}

export function loadEntryDetailsBatch(
  db: RssDatabase,
  hmacSecret: string,
  ids: number[]
): BatchEntryContentsResponse {
  if (ids.length === 0) return { items: [], missingIds: [] };
  const placeholders = ids.map(() => '?').join(', ');
  const rows = db
    .prepare(`${ENTRY_DETAIL_SELECT} WHERE e.id IN (${placeholders})`)
    .all(...ids) as Record<string, unknown>[];

  const byId = new Map<number, EntryDetail>();
  for (const row of rows) {
    const detail = mapDetailRow(row, db, hmacSecret);
    byId.set(detail.id, detail);
  }

  const items: EntryDetail[] = [];
  const missingIds: number[] = [];
  for (const id of ids) {
    const detail = byId.get(id);
    if (detail) items.push(detail);
    else missingIds.push(id);
  }
  return { items, missingIds };
}
