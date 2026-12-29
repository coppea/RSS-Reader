import { READ_LATER_FEED_URL, type RefreshFeedResult } from '@rss-reader/shared';
import type { AppConfig } from './config.js';
import { syncEntryFts, type RssDatabase } from './db.js';
import { parseFeed } from './feed-parser.js';
import { extractFullArticle, sanitizeFeedHtml } from './extractor.js';
import { purgeExpiredEntries } from './maintenance.js';
import { fetchWithTransport, formatFetchError } from './net.js';
import { applyRulesToEntry, loadEnabledRules } from './rules.js';
import { computeEntryMediaMeta } from './media-meta.js';

const FEED_TIMEOUT_MS = 12_000;
const MAX_BACKOFF_SEC = 24 * 3600;
const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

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

export async function fetchFeedById(
  db: RssDatabase,
  config: AppConfig,
  feedId: number
): Promise<RefreshFeedResult> {
  const feed = db.prepare(`
    SELECT id, url, site_url, title, enabled, poll_interval_sec, fetch_fulltext_on_ingest,
           use_proxy, etag, last_modified, consecutive_failures
    FROM feeds WHERE id = ?
  `).get(feedId) as FeedRow | undefined;

  if (!feed) {
    return { feedId, status: 'error', added: 0, skipped: 0, error: 'Feed not found' };
  }

  if (feed.url === READ_LATER_FEED_URL) {
    return { feedId: feed.id, status: 'not_modified', added: 0, skipped: 0 };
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

    const res = await fetchWithTransport(feed.url, {
      headers,
      timeoutMs: FEED_TIMEOUT_MS,
      useProxy: feed.use_proxy === 1,
      config
    });

    if (res.status === 304) {
      db.prepare(`
        UPDATE feeds
        SET last_fetched_at = ?, next_fetch_at = ?, consecutive_failures = 0, last_error = NULL
        WHERE id = ?
      `).run(now, now + feed.poll_interval_sec * 1000, feed.id);
      return { feedId: feed.id, status: 'not_modified', added: 0, skipped: 0 };
    }

    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }

    const contentType = res.headers.get('content-type');
    const etag = res.headers.get('etag');
    const lastModified = res.headers.get('last-modified');
    const arrayBuf = await res.arrayBuffer();
    const buffer = Buffer.from(arrayBuf);
    const parsed = parseFeed(buffer, feed.url, contentType, now);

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
        now,
        now + feed.poll_interval_sec * 1000,
        feed.id
      );

      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    }

    if (autoExtractQueue.length > 0) {
      const toExtract = autoExtractQueue.slice(0, 5);
      let exIdx = 0;
      const exWorkers = Array.from({ length: Math.min(2, toExtract.length) }, async () => {
        while (exIdx < toExtract.length) {
          const entryId = toExtract[exIdx++];
          try {
            await extractFullArticle(db, config, entryId);
          } catch {
            // Best-effort fulltext extraction on ingest
          }
        }
      });
      await Promise.all(exWorkers);
    }

    return { feedId: feed.id, status: 'ok', added, skipped };
  } catch (err) {
    const failures = feed.consecutive_failures + 1;
    const backoffSec = Math.min(MAX_BACKOFF_SEC, Math.max(feed.poll_interval_sec, 300) * Math.pow(2, Math.min(failures - 1, 6)));
    const message = formatFetchError(err);
    db.prepare(`
      UPDATE feeds
      SET last_fetched_at = ?,
          next_fetch_at = ?,
          consecutive_failures = ?,
          last_error = ?
      WHERE id = ?
    `).run(now, now + backoffSec * 1000, failures, message.slice(0, 300), feed.id);
    return { feedId: feed.id, status: 'error', added: 0, skipped: 0, error: message };
  }
}

export class FeedScheduler {
  private timer: NodeJS.Timeout | null = null;
  private running = false;
  private lastAutoPurgeAt = 0;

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

  async refreshAll(): Promise<RefreshFeedResult[]> {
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
