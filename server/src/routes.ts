import crypto from 'node:crypto';
import type { Hono } from 'hono';
import { streamSSE } from 'hono/streaming';
import {
  READ_LATER_FEED_URL,
  type AiSummaryPayload,
  type AiTranslationPayload,
  type BatchEntryStateInput,
  type BatchEntryStateResponse,
  type CreateFeedInput,
  type CreateRuleInput,
  type EntryDetail,
  type EntryFilter,
  type EntrySummary,
  type Feed,
  type HealthResponse,
  type OpmlImportResult,
  type Rule,
  type RuleHit,
  type SaveUrlInput,
  type SaveUrlResponse,
  type TimelineResponse,
  type UpdateAiSettingsInput,
  type UpdateFeedInput,
  type UpdateRuleInput
} from '@rss-reader/shared';
import type { AppConfig } from './config.js';
import { deleteEntryFts, ensureReadLaterFeed, seedDefaultFeeds, syncEntryFts, syncEntryMediaMeta, type RssDatabase } from './db.js';
import { computeEntryMediaMeta } from './media-meta.js';
import {
  loadEffectiveAiSettings,
  saveAiSettings,
  toPublicAiSettings
} from './ai-settings.js';
import {
  buildBatchTranslateMessages,
  buildSummaryMessages,
  buildTranslateMessages,
  completeChatWithEndpoints,
  computeAiHash,
  getExactCachedAiResult,
  getLatestEntryAiCache,
  groupTranslateBlocks,
  isAlreadyTargetLang,
  parseBatchTranslateOutput,
  resolveSummaryEndpoint,
  resolveTranslateEndpoints,
  saveCachedAiResult,
  streamChatCompletion,
  stripHtmlToText,
  SUMMARY_PROMPT_VERSION,
  testAiChannel,
  TRANSLATE_PROMPT_VERSION
} from './ai.js';
import {
  checkLoginRateLimit,
  clearLoginFailures,
  clearSessionCookie,
  createAuthMiddleware,
  getClientIp,
  isAuthenticated,
  recordLoginFailure,
  safeEqualStr,
  setSessionCookie
} from './auth.js';
import { extractFullArticle, extractPageFromUrl } from './extractor.js';
import {
  getOrigin,
  handleImageProxy,
  reportHostNeedsProxy,
  resolveThumbnailUrl,
  rewriteHtmlImages
} from './img-proxy.js';
import { getRetentionStatus, purgeExpiredEntries, saveRetentionDays } from './maintenance.js';
import { generateOpml, parseOpml } from './opml.js';
import {
  applyRewrites,
  listRules,
  mapRuleRow,
  previewRule,
  replayAllEntries,
  validateRuleDefinition,
  type StoredRuleActions
} from './rules.js';
import { fetchFeedById, type FeedScheduler } from './scheduler.js';

const startedAt = Date.now();

function mapFeedRow(row: Record<string, unknown>): Feed {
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

function parseJsonSafe<T>(raw: unknown, fallback: T): T {
  if (typeof raw !== 'string' || !raw) return fallback;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

function mapEntrySummary(
  row: Record<string, unknown>,
  db: RssDatabase,
  hmacSecret: string
): { summary: EntrySummary; actions: StoredRuleActions } {
  const labels = parseJsonSafe<string[]>(row.rule_labels_json, []);
  const ruleHits = parseJsonSafe<RuleHit[]>(row.rule_hits_json, []);
  const actions = parseJsonSafe<StoredRuleActions>(row.rule_actions_json, {});
  const displayTitle = applyRewrites(String(row.title), actions.rewrites, 'title');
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
      title: displayTitle,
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
      prefer_iframe: Boolean(actions.prefer_iframe),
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

function parseCursor(raw: string | undefined): { publishedAt: number; id: number } | null {
  if (!raw) return null;
  const [pStr, idStr] = raw.split(':');
  const publishedAt = Number(pStr);
  const id = Number(idStr);
  if (!Number.isFinite(publishedAt) || !Number.isFinite(id)) return null;
  return { publishedAt, id };
}

function sanitizeFtsQuery(q: string): string {
  return `"${q.replace(/"/g, '""')}"`;
}

function escapeLikePattern(q: string): string {
  return q.replace(/[\\%_]/g, '\\$&');
}

function escapeHtmlAttr(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function loadEntryDetail(db: RssDatabase, hmacSecret: string, id: number): EntryDetail | null {
  const row = db.prepare(`
    SELECT e.id, e.feed_id, f.title AS feed_title, f.site_url AS feed_site_url,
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
    WHERE e.id = ?
  `).get(id) as Record<string, unknown> | undefined;

  if (!row) return null;

  if (Number(row.media_meta_synced) !== 1) {
    const synced = syncEntryMediaMeta(db, id, {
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
  const rewrittenFeedHtml = applyRewrites(String(row.feed_html || ''), actions.rewrites, 'html');
  const rewrittenExtractedHtml = row.extracted_html
    ? applyRewrites(String(row.extracted_html), actions.rewrites, 'html')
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

export function registerRoutes(app: Hono, db: RssDatabase, config: AppConfig, scheduler: FeedScheduler): void {
  // Public image proxy (HMAC-protected)
  app.get('/img', (c) => handleImageProxy(c, db, config));

  // Public health check
  app.get('/api/health', (c) => {
    const now = Date.now();
    const feedCount = Number(
      (db.prepare('SELECT COUNT(*) AS c FROM feeds WHERE url != ?').get(READ_LATER_FEED_URL) as { c: number }).c
    );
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

  // Session login/logout
  app.post('/api/session', async (c) => {
    const ip = getClientIp(c);
    if (!checkLoginRateLimit(ip)) {
      return c.json({ error: '尝试次数过多，请 15 分钟后再试' }, 429);
    }
    let body: { token?: string } = {};
    try {
      body = await c.req.json();
    } catch {
      return c.json({ error: 'Invalid JSON' }, 400);
    }
    const token = String(body.token || '').trim();
    if (!token || !safeEqualStr(token, config.appToken)) {
      recordLoginFailure(ip);
      return c.json({ error: 'Token 错误' }, 401);
    }
    clearLoginFailures(ip);
    setSessionCookie(c, config);
    return c.json({ authenticated: true });
  });

  app.delete('/api/session', (c) => {
    clearSessionCookie(c);
    return c.json({ authenticated: false });
  });

  app.get('/api/session', (c) => {
    return c.json({ authenticated: isAuthenticated(c, config) });
  });

  // Protected API middleware
  const authMw = createAuthMiddleware(config);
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

  // Feeds CRUD
  app.get('/api/feeds', (c) => {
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
    return c.json(rows.map(mapFeedRow));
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
    try {
      const res = db.prepare(`
        INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, fetch_fulltext_on_ingest, use_proxy, next_fetch_at, created_at)
        VALUES (?, '', ?, ?, ?, ?, ?, 0, ?)
      `).run(
        url,
        fallbackTitle,
        body?.group_name?.trim() || '默认',
        Math.max(300, Number(body?.poll_interval_sec ?? 1800)),
        body?.fetch_fulltext_on_ingest ? 1 : 0,
        body?.use_proxy ? 1 : 0,
        now
      );
      const id = Number(res.lastInsertRowid);
      const refresh = await fetchFeedById(db, config, id);
      const row = db.prepare(`
        SELECT f.*,
          (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id AND e.read = 0 AND e.rule_state != 'hidden') AS unread_count,
          (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id) AS total_count
        FROM feeds f WHERE f.id = ?
      `).get(id) as Record<string, unknown>;
      return c.json({ feed: mapFeedRow(row), refresh }, 201);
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

    const existing = db.prepare('SELECT id, url FROM feeds WHERE id = ?').get(id) as
      | { id: number; url: string }
      | undefined;
    if (!existing) return c.json({ error: 'Feed not found' }, 404);
    if (existing.url === READ_LATER_FEED_URL) {
      return c.json({ error: '稍后阅读为内置列表，不可修改' }, 400);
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

    const row = db.prepare(`
      SELECT f.*,
        (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id AND e.read = 0 AND e.rule_state != 'hidden') AS unread_count,
        (SELECT COUNT(*) FROM entries e WHERE e.feed_id = f.id) AS total_count
      FROM feeds f WHERE f.id = ?
    `).get(id) as Record<string, unknown>;
    return c.json(mapFeedRow(row));
  });

  app.delete('/api/feeds/:id', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const existing = db.prepare('SELECT id, url FROM feeds WHERE id = ?').get(id) as
      | { id: number; url: string }
      | undefined;
    if (!existing) return c.json({ error: 'Feed not found' }, 404);
    if (existing.url === READ_LATER_FEED_URL) {
      return c.json({ error: '稍后阅读为内置列表，不可删除' }, 400);
    }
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
    const res = seedDefaultFeeds(db);
    return c.json(res);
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

  app.get('/api/feeds/export-opml', (c) => {
    const rows = db.prepare(`
      SELECT title, url, site_url, group_name
      FROM feeds
      WHERE url != ?
      ORDER BY group_name ASC, title ASC, id ASC
    `).all(READ_LATER_FEED_URL) as Array<{ title: string; url: string; site_url: string; group_name: string }>;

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
    const result = purgeExpiredEntries(db, body.retentionDays);
    return c.json(result);
  });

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
    const unreadTotal = Number((db.prepare("SELECT COUNT(*) AS c FROM entries WHERE read = 0 AND rule_state != 'hidden'").get() as { c: number }).c);

    const payload: TimelineResponse = { items, nextCursor, hasMore, unreadTotal };
    return c.json(payload);
  });

  app.get('/api/entries/:id', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const detail = loadEntryDetail(db, config.hmacSecret, id);
    if (!detail) return c.json({ error: 'Entry not found' }, 404);
    return c.json(detail);
  });

  app.post('/api/entries/save-url', async (c) => {
    const body = (await c.req.json().catch(() => null)) as SaveUrlInput | null;
    const rawUrl = body?.url?.trim() || '';
    let parsedUrl: URL;
    try {
      parsedUrl = new URL(rawUrl);
    } catch {
      return c.json({ error: '请输入有效的网页链接' }, 400);
    }
    if (parsedUrl.protocol !== 'http:' && parsedUrl.protocol !== 'https:') {
      return c.json({ error: '仅支持 http/https 网页链接' }, 400);
    }

    parsedUrl.hash = '';
    const normalizedUrl = parsedUrl.toString();
    const feedId = ensureReadLaterFeed(db);
    const now = Date.now();

    const existing = db.prepare(`
      SELECT e.id, e.title, e.starred, COALESCE(c.extraction_status, 'none') AS extraction_status
      FROM entries e
      LEFT JOIN contents c ON c.entry_id = e.id
      WHERE e.feed_id = ? AND e.guid = ?
    `).get(feedId, normalizedUrl) as
      | { id: number; title: string; starred: number; extraction_status: string }
      | undefined;

    if (existing) {
      if (body?.star && existing.starred === 0) {
        db.prepare('UPDATE entries SET starred = 1, updated_at = ? WHERE id = ?').run(now, existing.id);
      }
      if (existing.extraction_status !== 'ok') {
        const retried = await extractPageFromUrl(normalizedUrl, config, Boolean(body?.use_proxy));
        if (retried.ok) {
          const userTitle = body?.title?.trim() || '';
          const shouldReplaceTitle = Boolean(userTitle) || existing.title === parsedUrl.hostname;
          const nextTitle = userTitle || retried.title || existing.title;
          const cleanedSnippet = retried.plainText.replace(/\s+/g, ' ').trim();
          const nextSnippet = cleanedSnippet.length > 160
            ? cleanedSnippet.slice(0, 160) + '…'
            : cleanedSnippet || normalizedUrl;
          db.prepare(`
            UPDATE contents
            SET feed_html = ?,
                extracted_html = ?,
                plain_text = ?,
                extraction_status = 'ok',
                extraction_error = NULL,
                updated_at = ?
            WHERE entry_id = ?
          `).run(retried.html, retried.html, retried.plainText, now, existing.id);
          db.prepare(`
            UPDATE entries
            SET title = ?,
                author = COALESCE(?, author),
                snippet = ?,
                updated_at = ?
            WHERE id = ?
          `).run(
            shouldReplaceTitle ? nextTitle : existing.title,
            retried.author ?? null,
            nextSnippet,
            now,
            existing.id
          );
          syncEntryFts(db, existing.id, shouldReplaceTitle ? nextTitle : existing.title, retried.plainText);
          syncEntryMediaMeta(db, existing.id, {
            feedHtml: retried.html,
            extractedHtml: retried.html,
            extractionStatus: 'ok'
          });
        }
      }
      const detail = loadEntryDetail(db, config.hmacSecret, existing.id);
      if (!detail) return c.json({ error: 'Entry not found' }, 404);
      const payload: SaveUrlResponse = { entry: detail, created: false, feedId };
      return c.json(payload, 200);
    }

    const extracted = await extractPageFromUrl(normalizedUrl, config, Boolean(body?.use_proxy));
    const userTitle = body?.title?.trim() || '';
    const finalTitle = userTitle || (extracted.ok ? extracted.title : undefined) || parsedUrl.hostname;
    const author = extracted.ok ? (extracted.author ?? null) : null;
    const plainText = extracted.ok ? extracted.plainText : '';
    const cleanedSnippet = plainText.replace(/\s+/g, ' ').trim();
    const snippet = cleanedSnippet.length > 160
      ? cleanedSnippet.slice(0, 160) + '…'
      : cleanedSnippet || normalizedUrl;
    const escapedUrl = escapeHtmlAttr(normalizedUrl);
    const feedHtml = extracted.ok
      ? extracted.html
      : `<p>未能自动抓取正文，可点击 <a href="${escapedUrl}" target="_blank" rel="noopener noreferrer">打开原文链接</a> 浏览。</p>`;
    const extractedHtml = extracted.ok ? extracted.html : null;
    const extractionStatus = extracted.ok ? 'ok' : 'failed';
    const extractionError = extracted.ok ? null : extracted.error.slice(0, 300);
    const contentHash = crypto
      .createHash('sha256')
      .update(`${normalizedUrl}\n${plainText}`)
      .digest('hex')
      .slice(0, 32);

    const media = computeEntryMediaMeta(feedHtml, extractedHtml);
    const insertRes = db.prepare(`
      INSERT INTO entries (
        feed_id, guid, url, title, author, snippet, published_at, fetched_at, updated_at, content_hash,
        has_video, thumbnail_raw_url, extraction_status, media_meta_synced, read, starred
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
    `).run(
      feedId,
      normalizedUrl,
      normalizedUrl,
      finalTitle,
      author,
      snippet,
      now,
      now,
      now,
      contentHash,
      media.hasVideo,
      media.thumbnailRawUrl,
      extractionStatus,
      body?.read ? 1 : 0,
      body?.star ? 1 : 0
    );
    const entryId = Number(insertRes.lastInsertRowid);
    db.prepare(`
      INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, extraction_error, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).run(entryId, feedHtml, extractedHtml, plainText, extractionStatus, extractionError, now);
    syncEntryFts(db, entryId, finalTitle, plainText);

    const detail = loadEntryDetail(db, config.hmacSecret, entryId);
    if (!detail) return c.json({ error: 'Entry not found' }, 404);
    const payload: SaveUrlResponse = { entry: detail, created: true, feedId };
    return c.json(payload, 201);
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

  // Rules Engine CRUD + preview + reversible replay
  app.get('/api/rules', (c) => {
    return c.json(listRules(db));
  });

  app.post('/api/rules', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body || !body.name?.trim()) {
      return c.json({ error: '请填写规则名称' }, 400);
    }
    const validation = validateRuleDefinition(body.scope, body.match, body.actions || {});
    if (!validation.ok) {
      return c.json({ error: validation.error }, 400);
    }
    if (body.scope === 'feed' && !body.feed_id) {
      return c.json({ error: '按单源生效时请选择订阅源' }, 400);
    }
    if (body.scope === 'group' && !body.group_name?.trim()) {
      return c.json({ error: '按分组生效时请选择分组' }, 400);
    }

    const now = Date.now();
    const res = db.prepare(`
      INSERT INTO rules (name, scope, feed_id, group_name, priority, enabled, match_json, actions_json, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      body.name.trim(),
      body.scope,
      body.scope === 'feed' ? Number(body.feed_id) : null,
      body.scope === 'group' ? body.group_name!.trim() : null,
      Number(body.priority ?? 100),
      body.enabled === false ? 0 : 1,
      JSON.stringify(body.match),
      JSON.stringify(body.actions || {}),
      now
    );

    const row = db.prepare('SELECT * FROM rules WHERE id = ?').get(Number(res.lastInsertRowid)) as Record<string, unknown>;
    const rule: Rule = mapRuleRow(row);
    const replay = body.replayAfter ? replayAllEntries(db) : null;
    return c.json({ rule, replay }, 201);
  });

  app.patch('/api/rules/:id', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const existingRow = db.prepare('SELECT * FROM rules WHERE id = ?').get(id) as Record<string, unknown> | undefined;
    if (!existingRow) return c.json({ error: 'Rule not found' }, 404);
    const existing = mapRuleRow(existingRow);

    const body = (await c.req.json().catch(() => null)) as UpdateRuleInput | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);

    const nextScope = body.scope ?? existing.scope;
    const nextMatch = body.match ?? existing.match;
    const nextActions = body.actions ?? existing.actions;
    const validation = validateRuleDefinition(nextScope, nextMatch, nextActions);
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const nextName = body.name !== undefined ? body.name.trim() : existing.name;
    if (!nextName) return c.json({ error: '规则名称不能为空' }, 400);
    const nextFeedId = nextScope === 'feed' ? (body.feed_id !== undefined ? body.feed_id : existing.feed_id) : null;
    const nextGroupName = nextScope === 'group' ? (body.group_name !== undefined ? body.group_name?.trim() || null : existing.group_name) : null;
    if (nextScope === 'feed' && !nextFeedId) return c.json({ error: '请选择订阅源' }, 400);
    if (nextScope === 'group' && !nextGroupName) return c.json({ error: '请选择分组' }, 400);

    const nextPriority = body.priority !== undefined ? Number(body.priority) : existing.priority;
    const nextEnabled = body.enabled !== undefined ? (body.enabled ? 1 : 0) : (existing.enabled ? 1 : 0);

    db.prepare(`
      UPDATE rules
      SET name = ?, scope = ?, feed_id = ?, group_name = ?, priority = ?, enabled = ?,
          match_json = ?, actions_json = ?, updated_at = ?
      WHERE id = ?
    `).run(
      nextName,
      nextScope,
      nextFeedId,
      nextGroupName,
      nextPriority,
      nextEnabled,
      JSON.stringify(nextMatch),
      JSON.stringify(nextActions),
      Date.now(),
      id
    );

    const updated = mapRuleRow(db.prepare('SELECT * FROM rules WHERE id = ?').get(id) as Record<string, unknown>);
    const replay = body.replayAfter ? replayAllEntries(db) : null;
    return c.json({ rule: updated, replay });
  });

  app.delete('/api/rules/:id', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const res = db.prepare('DELETE FROM rules WHERE id = ?').run(id);
    if (Number(res.changes) === 0) return c.json({ error: 'Rule not found' }, 404);
    const shouldReplay = c.req.query('replay') === '1';
    const replay = shouldReplay ? replayAllEntries(db) : null;
    return c.json({ ok: true, replay });
  });

  app.post('/api/rules/preview', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);
    const validation = validateRuleDefinition(body.scope, body.match, body.actions || {});
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const result = previewRule(db, {
      name: body.name?.trim() || '预览规则',
      scope: body.scope,
      feed_id: body.scope === 'feed' ? (body.feed_id ?? null) : null,
      group_name: body.scope === 'group' ? (body.group_name?.trim() ?? null) : null,
      priority: Number(body.priority ?? 100),
      enabled: true,
      match: body.match,
      actions: body.actions || {}
    });
    return c.json(result);
  });

  app.post('/api/rules/replay', (c) => {
    const result = replayAllEntries(db);
    return c.json(result);
  });

  // M3: AI Settings, Connectivity Test, Streaming Summary & Bilingual Translation
  app.get('/api/ai/settings', (c) => {
    return c.json(toPublicAiSettings(loadEffectiveAiSettings(db, config)));
  });

  app.put('/api/ai/settings', async (c) => {
    const body = (await c.req.json().catch(() => null)) as UpdateAiSettingsInput | null;
    if (!body || typeof body !== 'object') {
      return c.json({ error: 'Invalid JSON' }, 400);
    }
    const updated = saveAiSettings(db, config, body);
    return c.json(updated);
  });

  app.post('/api/ai/test', async (c) => {
    const body = (await c.req.json().catch(() => ({}))) as { channel?: 'summary' | 'translate' };
    const channel = body.channel === 'translate' ? 'translate' : 'summary';
    const result = await testAiChannel(db, config, channel);
    return c.json(result);
  });

  app.get('/api/entries/:id/ai/cache', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const sourceMode = c.req.query('sourceMode') === 'extracted' ? 'extracted' : 'feed';
    const settings = loadEffectiveAiSettings(db, config);
    const lang = (c.req.query('lang') || settings.targetLang || 'zh-CN').trim();
    return c.json(getLatestEntryAiCache(db, id, sourceMode, lang));
  });

  app.post('/api/entries/:id/ai/summary', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);

    const body = (await c.req.json().catch(() => ({}))) as {
      sourceMode?: 'feed' | 'extracted';
      lang?: string;
      force?: boolean;
    };
    const sourceMode: 'feed' | 'extracted' = body.sourceMode === 'extracted' ? 'extracted' : 'feed';
    const force = Boolean(body.force);

    const row = db.prepare(`
      SELECT e.id, e.title, e.rule_actions_json,
             COALESCE(c.feed_html, '') AS feed_html,
             c.extracted_html,
             COALESCE(c.plain_text, '') AS plain_text
      FROM entries e
      LEFT JOIN contents c ON c.entry_id = e.id
      WHERE e.id = ?
    `).get(id) as Record<string, unknown> | undefined;

    if (!row) return c.json({ error: 'Entry not found' }, 404);

    const settings = loadEffectiveAiSettings(db, config);
    const lang = (body.lang || settings.targetLang || 'zh-CN').trim();
    const actions = parseJsonSafe<StoredRuleActions>(row.rule_actions_json, {});
    const title = applyRewrites(String(row.title || ''), actions.rewrites, 'title');
    const sourceText =
      sourceMode === 'extracted' && row.extracted_html
        ? stripHtmlToText(String(row.extracted_html)) || String(row.plain_text || '')
        : stripHtmlToText(String(row.feed_html || '')) || String(row.plain_text || '');

    if (!sourceText.trim()) {
      return c.json({ error: '该文章暂无可供总结的正文内容，请先尝试「全文」抽取' }, 400);
    }

    const contentHash = computeAiHash(sourceMode, [title, sourceText]);

    c.header('Cache-Control', 'no-cache, no-transform');
    c.header('X-Accel-Buffering', 'no');

    return streamSSE(c, async (stream) => {
      const abortController = new AbortController();
      stream.onAbort(() => abortController.abort());

      try {
        if (!force) {
          const cached = getExactCachedAiResult<{ markdown: string }>(
            db,
            id,
            'summary',
            lang,
            contentHash,
            SUMMARY_PROMPT_VERSION
          );
          if (cached?.data?.markdown) {
            const payload: AiSummaryPayload = {
              markdown: cached.data.markdown,
              provider: cached.provider,
              model: cached.model,
              cached: true,
              createdAt: cached.createdAt
            };
            await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
            return;
          }
        }

        const endpoint = resolveSummaryEndpoint(settings);
        await stream.writeSSE({
          event: 'meta',
          data: JSON.stringify({ provider: endpoint.providerLabel, model: endpoint.models[0], lang })
        });

        const messages = buildSummaryMessages(title, sourceText, lang, settings.summaryPromptExtra);
        const result = await streamChatCompletion(endpoint, messages, {
          signal: abortController.signal,
          maxTokens: 1200,
          temperature: 0.3,
          onDelta: async (delta) => {
            if (!abortController.signal.aborted) {
              await stream.writeSSE({ event: 'delta', data: JSON.stringify({ text: delta }) });
            }
          }
        });

        if (abortController.signal.aborted) return;

        const createdAt = saveCachedAiResult(db, {
          entryId: id,
          kind: 'summary',
          lang,
          contentHash,
          provider: result.provider,
          model: result.model,
          promptVersion: SUMMARY_PROMPT_VERSION,
          result: { markdown: result.text }
        });

        const payload: AiSummaryPayload = {
          markdown: result.text,
          provider: result.provider,
          model: result.model,
          cached: false,
          createdAt
        };
        await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
      } catch (err) {
        if (!abortController.signal.aborted) {
          const message = err instanceof Error ? err.message : String(err);
          await stream.writeSSE({ event: 'error', data: JSON.stringify({ error: message }) });
        }
      }
    });
  });

  app.post('/api/entries/:id/ai/translate', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);

    const body = (await c.req.json().catch(() => null)) as {
      sourceMode?: 'feed' | 'extracted';
      lang?: string;
      force?: boolean;
      title?: string;
      blocks?: Array<{ id: string; text: string }>;
    } | null;

    if (!body || !Array.isArray(body.blocks)) {
      return c.json({ error: '缺少待翻译段落列表' }, 400);
    }

    const exists = db.prepare('SELECT id FROM entries WHERE id = ?').get(id);
    if (!exists) return c.json({ error: 'Entry not found' }, 404);

    const sourceMode: 'feed' | 'extracted' = body.sourceMode === 'extracted' ? 'extracted' : 'feed';
    const force = Boolean(body.force);
    const settings = loadEffectiveAiSettings(db, config);
    const lang = (body.lang || settings.targetLang || 'zh-CN').trim();
    const rawTitle = typeof body.title === 'string' ? body.title.trim().slice(0, 500) : '';
    const blocks = body.blocks
      .filter((b) => b && typeof b.id === 'string' && typeof b.text === 'string' && b.text.trim().length > 0)
      .slice(0, 150)
      .map((b) => ({ id: b.id.slice(0, 32), text: b.text.trim().slice(0, 4000) }));

    const contentHash = computeAiHash(
      sourceMode,
      [rawTitle, ...blocks.map((b) => `${b.id}:${b.text}`)]
    );

    c.header('Cache-Control', 'no-cache, no-transform');
    c.header('X-Accel-Buffering', 'no');

    return streamSSE(c, async (stream) => {
      const abortController = new AbortController();
      stream.onAbort(() => abortController.abort());

      try {
        if (!force) {
          const cached = getExactCachedAiResult<{
            title: string | null;
            blocks: Record<string, string>;
          }>(db, id, 'translate', lang, contentHash, TRANSLATE_PROMPT_VERSION);
          if (cached?.data?.blocks) {
            const payload: AiTranslationPayload = {
              title: cached.data.title ?? null,
              blocks: cached.data.blocks,
              provider: cached.provider,
              model: cached.model,
              lang: cached.lang,
              cached: true,
              createdAt: cached.createdAt
            };
            await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
            return;
          }
        }

        const shouldTranslateTitle = Boolean(rawTitle) && (force || !isAlreadyTargetLang(rawTitle, lang));
        const pendingBlocks = force ? blocks : blocks.filter((b) => !isAlreadyTargetLang(b.text, lang));
        const skipped = blocks.length - pendingBlocks.length;
        const total = pendingBlocks.length + (shouldTranslateTitle ? 1 : 0);

        if (total === 0) {
          const payload: AiTranslationPayload = {
            title: null,
            blocks: {},
            provider: '',
            model: '',
            lang,
            cached: false,
            skippedSameLang: true,
            createdAt: Date.now()
          };
          await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
          return;
        }

        const endpoints = resolveTranslateEndpoints(settings);
        await stream.writeSSE({
          event: 'start',
          data: JSON.stringify({ total, skipped, lang, provider: endpoints[0].providerLabel, model: endpoints[0].models[0] })
        });

        type Task =
          | { kind: 'title'; text: string }
          | { kind: 'batch'; items: Array<{ id: string; text: string }> };
        const tasks: Task[] = [];
        if (shouldTranslateTitle) tasks.push({ kind: 'title', text: rawTitle });
        for (const batch of groupTranslateBlocks(pendingBlocks)) {
          tasks.push({ kind: 'batch', items: batch });
        }

        const translatedBlocks: Record<string, string> = {};
        let translatedTitle: string | null = null;
        let usedProvider = endpoints[0].providerLabel;
        let usedModel = endpoints[0].models[0];
        let doneCount = 0;
        let successCount = 0;
        let lastError = '';
        let cursor = 0;

        const translateSingleBlock = async (item: { id: string; text: string }) => {
          try {
            const res = await completeChatWithEndpoints(
              endpoints,
              buildTranslateMessages(item.text, lang, false),
              { signal: abortController.signal, timeoutMs: 25_000, maxTokens: 2048, temperature: 0 }
            );
            if (abortController.signal.aborted) return;
            usedProvider = res.provider;
            usedModel = res.model;
            successCount += 1;
            doneCount += 1;
            translatedBlocks[item.id] = res.text;
            await stream.writeSSE({
              event: 'block',
              data: JSON.stringify({ id: item.id, text: res.text, done: doneCount, total })
            });
          } catch (err) {
            if (abortController.signal.aborted) return;
            doneCount += 1;
            lastError = err instanceof Error ? err.message : String(err);
            await stream.writeSSE({
              event: 'block_error',
              data: JSON.stringify({
                id: item.id,
                error: lastError,
                done: doneCount,
                total
              })
            });
          }
        };

        const concurrency = Math.min(3, tasks.length);
        const workers = Array.from({ length: concurrency }, async () => {
          while (!abortController.signal.aborted) {
            const idx = cursor++;
            if (idx >= tasks.length) break;
            const task = tasks[idx];
            if (task.kind === 'title') {
              try {
                const res = await completeChatWithEndpoints(
                  endpoints,
                  buildTranslateMessages(task.text, lang, true),
                  { signal: abortController.signal, timeoutMs: 25_000, maxTokens: 2048, temperature: 0 }
                );
                if (abortController.signal.aborted) return;
                usedProvider = res.provider;
                usedModel = res.model;
                successCount += 1;
                doneCount += 1;
                translatedTitle = res.text;
                await stream.writeSSE({
                  event: 'title',
                  data: JSON.stringify({ text: res.text, done: doneCount, total })
                });
              } catch (err) {
                if (abortController.signal.aborted) return;
                doneCount += 1;
                lastError = err instanceof Error ? err.message : String(err);
                await stream.writeSSE({
                  event: 'block_error',
                  data: JSON.stringify({
                    id: '__title__',
                    error: lastError,
                    done: doneCount,
                    total
                  })
                });
              }
            } else if (task.items.length === 1) {
              await translateSingleBlock(task.items[0]);
            } else {
              // Attempt batched translation; fall back losslessly per-block on format mismatch or error
              let parsedBatch: string[] | null = null;
              try {
                const res = await completeChatWithEndpoints(
                  endpoints,
                  buildBatchTranslateMessages(task.items, lang),
                  { signal: abortController.signal, timeoutMs: 35_000, maxTokens: 3072, temperature: 0 }
                );
                if (abortController.signal.aborted) return;
                parsedBatch = parseBatchTranslateOutput(res.text, task.items.length);
                if (parsedBatch) {
                  usedProvider = res.provider;
                  usedModel = res.model;
                }
              } catch {
                parsedBatch = null;
              }

              if (parsedBatch) {
                for (let i = 0; i < task.items.length; i++) {
                  const item = task.items[i];
                  const text = parsedBatch[i];
                  successCount += 1;
                  doneCount += 1;
                  translatedBlocks[item.id] = text;
                  await stream.writeSSE({
                    event: 'block',
                    data: JSON.stringify({ id: item.id, text, done: doneCount, total })
                  });
                }
              } else {
                for (const item of task.items) {
                  if (abortController.signal.aborted) return;
                  await translateSingleBlock(item);
                }
              }
            }
          }
        });

        await Promise.all(workers);
        if (abortController.signal.aborted) return;

        if (successCount === 0) {
          await stream.writeSSE({
            event: 'error',
            data: JSON.stringify({ error: lastError || '翻译失败，请检查翻译接口配置' })
          });
          return;
        }

        const createdAt = saveCachedAiResult(db, {
          entryId: id,
          kind: 'translate',
          lang,
          contentHash,
          provider: usedProvider,
          model: usedModel,
          promptVersion: TRANSLATE_PROMPT_VERSION,
          result: { title: translatedTitle, blocks: translatedBlocks }
        });

        const payload: AiTranslationPayload = {
          title: translatedTitle,
          blocks: translatedBlocks,
          provider: usedProvider,
          model: usedModel,
          lang,
          cached: false,
          createdAt
        };
        await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
      } catch (err) {
        if (!abortController.signal.aborted) {
          const message = err instanceof Error ? err.message : String(err);
          await stream.writeSSE({ event: 'error', data: JSON.stringify({ error: message }) });
        }
      }
    });
  });
}
