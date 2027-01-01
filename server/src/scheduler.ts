import type { RefreshFeedResult } from './types.js';
import type { AppConfig } from './config.js';
import { syncEntryFts, type RssDatabase } from './db.js';
import { parseFeed, type ParsedFeed } from './feed-parser.js';
import { extractFullArticle, sanitizeFeedHtml } from './extractor.js';
import { purgeExpiredEntries } from './maintenance.js';
import { fetchWithTransport, formatFetchError } from './net.js';
import {
  RSSHUB_ATTEMPT_TIMEOUT_MS,
  RSSHUB_MAX_ATTEMPTS,
  RSSHUB_TOTAL_BUDGET_MS,
  buildRsshubInstanceUrl,
  markRsshubInstanceFailure,
  markRsshubInstanceSuccess,
  orderRsshubCandidates,
  parseRsshubUrl,
  rsshubHostOf,
  type RsshubTransport
} from './rsshub.js';
import { applyRulesToEntry, loadEnabledRules } from './rules.js';
import { computeEntryMediaMeta } from './media-meta.js';

// Slow aggregator routes (e.g. RSSHub cache-miss generation) can take 30s+ to respond.
const FEED_TIMEOUT_MS = 45_000;
const MAX_BACKOFF_SEC = 24 * 3600;
const FIRST_RETRY_SEC = 300;
const MAX_JITTER_SEC = 300;
const MAX_AUTO_EXTRACT_PER_FETCH = 5;
const EXTRACT_CONCURRENCY = 2;
const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

export function computeBackoffSec(pollIntervalSec: number, failures: number): number {
  const safeFailures = Math.max(1, Math.floor(failures));
  if (safeFailures <= 1) return FIRST_RETRY_SEC;
  const baseSec = Math.max(FIRST_RETRY_SEC, pollIntervalSec);
  return Math.min(MAX_BACKOFF_SEC, baseSec * Math.pow(2, Math.min(safeFailures - 2, 6)));
}

export function computeNextFetchAt(nowMs: number, intervalSec: number, rand: () => number = Math.random): number {
  const safeInterval = Math.max(1, intervalSec);
  const maxJitterSec = Math.min(MAX_JITTER_SEC, safeInterval * 0.2);
  const roll = Math.min(Math.max(rand(), 0), 1);
  const jitterSec = Math.floor(roll * maxJitterSec);
  return nowMs + (safeInterval + jitterSec) * 1000;
}

interface FeedRow {
  id: number;
  url: string;
  site_url: string;
  title: string;
  enabled: number;
  poll_interval_sec: number;
  fetch_fulltext_on_ingest: number;
  use_proxy: number;
  etag: string | null;
  last_modified: string | null;
  last_instance: string | null;
  consecutive_failures: number;
}

function makeSnippet(plainText: string): string {
  const cleaned = plainText.replace(/\s+/g, ' ').trim();
  return cleaned.length > 160 ? cleaned.slice(0, 160) + '…' : cleaned;
}

export function isPlaceholderFeedTitle(title: string, feedUrl: string): boolean {
  const trimmed = title.trim();
  if (!trimmed || trimmed === feedUrl.trim()) return true;
  try {
    const hostname = new URL(feedUrl).hostname.toLowerCase();
    if (trimmed.toLowerCase() === hostname) return true;
  } catch {
    // ignore invalid url
  }
  return false;
}

const inFlightFeedRefreshes = new Map<number, Promise<RefreshFeedResult>>();

export function fetchFeedById(
  db: RssDatabase,
  config: AppConfig,
  feedId: number
): Promise<RefreshFeedResult> {
  const existing = inFlightFeedRefreshes.get(feedId);
  if (existing) return existing;
  const task = doFetchFeedById(db, config, feedId).finally(() => {
    inFlightFeedRefreshes.delete(feedId);
  });
  inFlightFeedRefreshes.set(feedId, task);
  return task;
}

type FeedFetchOutcome =
  | { kind: 'not_modified' }
  | {
      kind: 'ok';
      parsed: ParsedFeed;
      contentType: string | null;
      etag: string | null;
      lastModified: string | null;
      /** RSSHub 源本次实际命中的实例；普通 http(s) 源为 null */
      instanceBase: string | null;
    };

async function fetchFeedDocument(
  db: RssDatabase,
  config: AppConfig,
  feed: FeedRow,
  hasPlaceholderTitle: boolean,
  headers: Record<string, string>,
  now: number
): Promise<FeedFetchOutcome> {
  const rsshub = parseRsshubUrl(feed.url);
  if (rsshub) {
    return fetchRsshubFeedDocument(db, config, feed, rsshub.route, hasPlaceholderTitle, headers, now);
  }

  const res = await fetchWithTransport(feed.url, {
    headers,
    timeoutMs: FEED_TIMEOUT_MS,
    useProxy: feed.use_proxy === 1,
    config
  });

  if (res.status === 304) {
    return { kind: 'not_modified' };
  }
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`);
  }

  const contentType = res.headers.get('content-type');
  const buffer = Buffer.from(await res.arrayBuffer());
  const parsed = parseFeed(buffer, feed.url, contentType, now);
  return {
    kind: 'ok',
    parsed,
    contentType,
    etag: res.headers.get('etag'),
    lastModified: res.headers.get('last-modified'),
    instanceBase: null
  };
}

/**
 * RSSHub 协议源（rsshub://route）：
 * - 每次抓取按实例池健康度动态解析出一个可用实例；
 * - 首个候选失败（网络错误 / 5xx / 429 / 非订阅源响应）会冷却该实例并续试下一个；
 * - 404/410 视为「实例存活但没有该路由」，不冷却实例，仅换下一个；
 * - 条件请求（ETag / Last-Modified）只发给上次成功的同一实例，避免跨实例 304 误判。
 */
async function fetchRsshubFeedDocument(
  db: RssDatabase,
  config: AppConfig,
  feed: FeedRow,
  route: string,
  hasPlaceholderTitle: boolean,
  headers: Record<string, string>,
  now: number
): Promise<FeedFetchOutcome> {
  const useProxy = feed.use_proxy === 1;
  if (useProxy && !config.relayUrl && !config.outboundProxy) {
    throw new Error('已开启「走代理」，但未配置 RELAY_URL 或 OUTBOUND_PROXY');
  }
  const transport: RsshubTransport = useProxy ? 'proxy' : 'direct';
  const sticky = feed.last_instance;
  const candidates = orderRsshubCandidates(db, {
    now,
    transport,
    stickyBase: sticky,
    limit: RSSHUB_MAX_ATTEMPTS
  });
  if (candidates.length === 0) {
    throw new Error('没有可用的 RSSHub 实例，请检查实例列表');
  }

  const errors: string[] = [];
  const startedAt = Date.now();
  for (const inst of candidates) {
    const remaining = RSSHUB_TOTAL_BUDGET_MS - (Date.now() - startedAt);
    if (remaining <= 1000) {
      errors.push('总时长已用尽');
      break;
    }
    const host = rsshubHostOf(inst.base_url);
    let targetUrl: string;
    try {
      targetUrl = buildRsshubInstanceUrl(inst.base_url, route);
    } catch {
      errors.push(`${host}(路由无效)`);
      continue;
    }

    const attemptHeaders: Record<string, string> = { ...headers };
    if (hasPlaceholderTitle || inst.base_url !== sticky) {
      delete attemptHeaders['If-None-Match'];
      delete attemptHeaders['If-Modified-Since'];
    }

    try {
      const res = await fetchWithTransport(targetUrl, {
        headers: attemptHeaders,
        timeoutMs: Math.max(1000, Math.min(RSSHUB_ATTEMPT_TIMEOUT_MS, remaining)),
        useProxy,
        config
      });

      if (res.status === 304) {
        markRsshubInstanceSuccess(db, inst.base_url, transport, Date.now());
        return { kind: 'not_modified' };
      }
      if (res.status === 404 || res.status === 410) {
        errors.push(`${host}(HTTP ${res.status})`);
        continue;
      }
      if (!res.ok) {
        const msg = `HTTP ${res.status}`;
        markRsshubInstanceFailure(db, inst.base_url, transport, Date.now(), msg);
        errors.push(`${host}(${msg})`);
        continue;
      }

      const contentType = res.headers.get('content-type');
      const buffer = Buffer.from(await res.arrayBuffer());
      let parsed: ParsedFeed;
      try {
        parsed = parseFeed(buffer, targetUrl, contentType, now);
      } catch {
        // 200 但不是可解析的订阅源（限流页 / 拦截页 / 实例报错页）一律视为实例失败
        markRsshubInstanceFailure(db, inst.base_url, transport, Date.now(), '响应不是有效的订阅源');
        errors.push(`${host}(非订阅源)`);
        continue;
      }

      markRsshubInstanceSuccess(db, inst.base_url, transport, Date.now());
      return {
        kind: 'ok',
        parsed,
        contentType,
        etag: res.headers.get('etag'),
        lastModified: res.headers.get('last-modified'),
        instanceBase: inst.base_url
      };
    } catch (err) {
      const msg = formatFetchError(err);
      markRsshubInstanceFailure(db, inst.base_url, transport, Date.now(), msg);
      errors.push(`${host}(${msg})`);
    }
  }

  throw new Error(`RSSHub 实例均失败: ${errors.join('；')}`);
}

async function doFetchFeedById(
  db: RssDatabase,
  config: AppConfig,
  feedId: number
): Promise<RefreshFeedResult> {
  const feed = db.prepare(`
    SELECT id, url, site_url, title, enabled, poll_interval_sec, fetch_fulltext_on_ingest,
           use_proxy, etag, last_modified, last_instance, consecutive_failures
    FROM feeds WHERE id = ?
  `).get(feedId) as FeedRow | undefined;

  if (!feed) {
    return { feedId, status: 'error', added: 0, skipped: 0, error: 'Feed not found' };
  }

  const now = Date.now();
  try {
    const hasPlaceholderTitle = isPlaceholderFeedTitle(feed.title, feed.url);
    const headers: Record<string, string> = {
      'User-Agent': BROWSER_UA,
      Accept: 'application/rss+xml, application/atom+xml, application/xml, text/xml, application/json;q=0.9, */*;q=0.8'
    };
    if (!hasPlaceholderTitle) {
      if (feed.etag) headers['If-None-Match'] = feed.etag;
      if (feed.last_modified) headers['If-Modified-Since'] = feed.last_modified;
    }

    const outcome = await fetchFeedDocument(db, config, feed, hasPlaceholderTitle, headers, now);

    if (outcome.kind === 'not_modified') {
      db.prepare(`
        UPDATE feeds
        SET last_fetched_at = ?, next_fetch_at = ?, consecutive_failures = 0, last_error = NULL
        WHERE id = ?
      `).run(now, computeNextFetchAt(now, feed.poll_interval_sec), feed.id);
      return { feedId: feed.id, status: 'not_modified', added: 0, skipped: 0 };
    }

    const { parsed, etag, lastModified } = outcome;

    const insertEntry = db.prepare(`
      INSERT OR IGNORE INTO entries (
        feed_id, guid, url, title, author, snippet, published_at, fetched_at, updated_at, content_hash,
        has_video, thumbnail_raw_url, extraction_status, media_meta_synced
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'none', 1)
    `);
    const insertContent = db.prepare(`
      INSERT INTO contents (entry_id, feed_html, plain_text, extraction_status, updated_at)
      VALUES (?, ?, ?, 'none', ?)
    `);

    // 1. Deduplicate incoming batch by guid and skip entries already stored before spinning up worker sanitization
    const seenBatchGuids = new Set<string>();
    const uniqueItems = parsed.items.filter((item) => {
      if (seenBatchGuids.has(item.guid)) return false;
      seenBatchGuids.add(item.guid);
      return true;
    });

    const existingGuids = new Set<string>();
    const allGuids = uniqueItems.map((item) => item.guid);
    for (let i = 0; i < allGuids.length; i += 400) {
      const chunk = allGuids.slice(i, i + 400);
      const placeholders = chunk.map(() => '?').join(',');
      const rows = db
        .prepare(`SELECT guid FROM entries WHERE feed_id = ? AND guid IN (${placeholders})`)
        .all(feed.id, ...chunk) as Array<{ guid: string }>;
      for (const r of rows) existingGuids.add(r.guid);
    }

    const newItems = uniqueItems.filter((item) => !existingGuids.has(item.guid));
    let skipped = parsed.items.length - newItems.length;

    // 2. Sanitize ONLY genuinely new items using the reusable worker pool (bounded concurrency of 2)
    const sanitizedResults: Array<{ html: string; plainText: string }> = new Array(newItems.length);
    let sanIdx = 0;
    const sanWorkers = Array.from({ length: Math.min(2, newItems.length) }, async () => {
      while (sanIdx < newItems.length) {
        const myIdx = sanIdx++;
        const item = newItems[myIdx];
        sanitizedResults[myIdx] = await sanitizeFeedHtml(item.rawHtml, item.url || parsed.siteUrl || feed.url);
      }
    });
    await Promise.all(sanWorkers);

    // 3. Persist new entries, contents, FTS, rules, and feed metadata in a single SQLite transaction
    let added = 0;
    const autoExtractQueue: number[] = [];
    const enabledRules = loadEnabledRules(db);
    const shouldUpdateTitle = hasPlaceholderTitle && Boolean(parsed.title?.trim());

    db.exec('BEGIN');
    try {
      for (let i = 0; i < newItems.length; i++) {
        const item = newItems[i];
        const sanitized = sanitizedResults[i];
        const snippet = makeSnippet(sanitized.plainText);
        const media = computeEntryMediaMeta(sanitized.html, null);
        const resInsert = insertEntry.run(
          feed.id,
          item.guid,
          item.url,
          item.title,
          item.author,
          snippet,
          item.publishedAt,
          now,
          now,
          item.contentHash,
          media.hasVideo,
          media.thumbnailRawUrl
        );

        if (Number(resInsert.changes) > 0) {
          const entryId = Number(resInsert.lastInsertRowid);
          insertContent.run(entryId, sanitized.html, sanitized.plainText, now);
          syncEntryFts(db, entryId, item.title, sanitized.plainText);
          const evalRes = applyRulesToEntry(db, entryId, enabledRules, { applySideEffects: true });
          added += 1;
          const shouldExtract =
            (feed.fetch_fulltext_on_ingest === 1 || Boolean(evalRes?.actions.auto_extract)) &&
            evalRes?.ruleState !== 'hidden';
          if (shouldExtract) {
            autoExtractQueue.push(entryId);
          }
        } else {
          skipped += 1;
        }
      }

      db.prepare(`
        UPDATE feeds
        SET title = ?,
            site_url = ?,
            icon_url = COALESCE(?, icon_url),
            etag = ?,
            last_modified = ?,
            last_instance = COALESCE(?, last_instance),
            last_fetched_at = ?,
            next_fetch_at = ?,
            consecutive_failures = 0,
            last_error = NULL
        WHERE id = ?
      `).run(
        shouldUpdateTitle ? parsed.title : feed.title,
        feed.site_url || parsed.siteUrl,
        parsed.iconUrl,
        etag,
        lastModified,
        outcome.kind === 'ok' ? outcome.instanceBase : null,
        now,
        computeNextFetchAt(now, feed.poll_interval_sec),
        feed.id
      );

      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }

    if (autoExtractQueue.length > 0) {
      const toExtract = autoExtractQueue.slice(0, MAX_AUTO_EXTRACT_PER_FETCH);
      void runBackgroundExtraction(db, config, toExtract);
    }

    return { feedId: feed.id, status: 'ok', added, skipped };
  } catch (err) {
    const failures = feed.consecutive_failures + 1;
    const backoffSec = computeBackoffSec(feed.poll_interval_sec, failures);
    const nextFetchAt = computeNextFetchAt(now, backoffSec);
    const message = formatFetchError(err);
    db.prepare(`
      UPDATE feeds
      SET last_fetched_at = ?,
          next_fetch_at = ?,
          consecutive_failures = ?,
          last_error = ?
      WHERE id = ?
    `).run(now, nextFetchAt, failures, message.slice(0, 300), feed.id);
    return { feedId: feed.id, status: 'error', added: 0, skipped: 0, error: message };
  }
}

async function runBackgroundExtraction(
  db: RssDatabase,
  config: AppConfig,
  entryIds: number[]
): Promise<void> {
  let exIdx = 0;
  const workers = Array.from({ length: Math.min(EXTRACT_CONCURRENCY, entryIds.length) }, async () => {
    while (exIdx < entryIds.length) {
      const entryId = entryIds[exIdx++];
      try {
        await extractFullArticle(db, config, entryId);
      } catch {
        // Best-effort fulltext extraction on ingest
      }
    }
  });
  await Promise.all(workers);
}

export class FeedScheduler {
  private timer: NodeJS.Timeout | null = null;
  private running = false;
  private lastAutoPurgeAt = 0;
  private refreshAllPromise: Promise<RefreshFeedResult[]> | null = null;

  constructor(private db: RssDatabase, private config: AppConfig) {}

  start(): void {
    if (this.timer) return;
    // Slight startup delay so HTTP listener binds immediately
    setTimeout(() => void this.runTick(), 3000);
    this.timer = setInterval(() => void this.runTick(), this.config.pollTickSec * 1000);
  }

  stop(): void {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  async runTick(): Promise<void> {
    if (this.running) return;
    this.running = true;
    try {
      const now = Date.now();
      if (now - this.lastAutoPurgeAt >= 6 * 3600 * 1000) {
        this.lastAutoPurgeAt = now;
        try {
          const purge = purgeExpiredEntries(this.db);
          if (purge.deleted > 0) {
            console.log(`[maintenance] Auto-purged ${purge.deleted} entries older than ${purge.retentionDays}d`);
          }
        } catch (err) {
          console.warn('[maintenance] Auto-purge failed:', err instanceof Error ? err.message : err);
        }
      }

      const due = this.db.prepare(`
        SELECT id FROM feeds
        WHERE enabled = 1 AND next_fetch_at <= ?
        ORDER BY next_fetch_at ASC
        LIMIT 20
      `).all(now) as Array<{ id: number }>;

      if (due.length === 0) return;

      const ids = due.map((d) => d.id);
      await this.runWithConcurrency(ids, this.config.fetchConcurrency);
    } finally {
      this.running = false;
    }
  }

  refreshAll(): Promise<RefreshFeedResult[]> {
    if (this.refreshAllPromise) return this.refreshAllPromise;
    const task = this.runRefreshAll().finally(() => {
      this.refreshAllPromise = null;
    });
    this.refreshAllPromise = task;
    return task;
  }

  private async runRefreshAll(): Promise<RefreshFeedResult[]> {
    const rows = this.db.prepare('SELECT id FROM feeds WHERE enabled = 1 ORDER BY id ASC').all() as Array<{ id: number }>;
    return this.runWithConcurrency(
      rows.map((r) => r.id),
      this.config.fetchConcurrency
    );
  }

  private async runWithConcurrency(ids: number[], limit: number): Promise<RefreshFeedResult[]> {
    const results: RefreshFeedResult[] = [];
    let idx = 0;
    const workers = Array.from({ length: Math.min(limit, ids.length) }, async () => {
      while (idx < ids.length) {
        const myIdx = idx++;
        const id = ids[myIdx];
        const res = await fetchFeedById(this.db, this.config, id);
        results[myIdx] = res;
      }
    });
    await Promise.all(workers);
    return results;
  }
}
