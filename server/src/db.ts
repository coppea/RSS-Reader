import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { computeEntryMediaMeta } from './media-meta.js';
import { RSSHUB_SEED_INSTANCES } from './rsshub.js';

export type RssDatabase = DatabaseSync;

const DEFAULT_PROXY_HOSTS: Array<{ host: string; referer_mode: string; custom_referer?: string | null }> = [
  { host: 'assets.bohaishibei.com', referer_mode: 'entry_origin' },
  { host: 'mmbiz.qpic.cn', referer_mode: 'empty' },
  { host: 'picx.zhimg.com', referer_mode: 'empty' },
  { host: 'pic1.zhimg.com', referer_mode: 'empty' },
  { host: 'pic2.zhimg.com', referer_mode: 'empty' },
  { host: 'pic3.zhimg.com', referer_mode: 'empty' },
  { host: 'pic4.zhimg.com', referer_mode: 'empty' },
  { host: 'wx1.sinaimg.cn', referer_mode: 'custom', custom_referer: 'https://weibo.com/' },
  { host: 'wx2.sinaimg.cn', referer_mode: 'custom', custom_referer: 'https://weibo.com/' },
  { host: 'wx3.sinaimg.cn', referer_mode: 'custom', custom_referer: 'https://weibo.com/' },
  { host: 'wx4.sinaimg.cn', referer_mode: 'custom', custom_referer: 'https://weibo.com/' }
];

export const DEFAULT_FEEDS = [
  {
    url: 'https://feed.iplaysoft.com/',
    site_url: 'https://www.iplaysoft.com/',
    title: '异次元软件世界',
    group_name: '科技软件',
    fetch_fulltext_on_ingest: 0,
    use_proxy: 0
  },
  {
    url: 'https://51.ruyo.net/feed/',
    site_url: 'https://51.ruyo.net/',
    title: '如有乐享',
    group_name: '优惠技巧',
    fetch_fulltext_on_ingest: 0,
    use_proxy: 0
  },
  {
    url: 'https://feed.luobo8.com/',
    site_url: 'https://www.bohaishibei.com/',
    title: '博海拾贝',
    group_name: '精选图文',
    fetch_fulltext_on_ingest: 0,
    use_proxy: 0
  },
  {
    url: 'https://weekly.tw93.fun/rss.xml',
    site_url: 'https://weekly.tw93.fun/',
    title: '潮流周刊',
    group_name: '独立周刊',
    fetch_fulltext_on_ingest: 0,
    use_proxy: 0
  }
];

export function openDatabase(dbPath: string): RssDatabase {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }
  const db = new DatabaseSync(dbPath);
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA synchronous = NORMAL;
    PRAGMA foreign_keys = ON;
    PRAGMA busy_timeout = 5000;
    PRAGMA temp_store = MEMORY;
    PRAGMA cache_size = -16000;
    PRAGMA mmap_size = 67108864;
  `);
  initSchema(db);
  return db;
}

export function initSchema(db: RssDatabase): void {
  db.exec(`
    CREATE TABLE IF NOT EXISTS feeds (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      url TEXT NOT NULL UNIQUE,
      site_url TEXT NOT NULL DEFAULT '',
      title TEXT NOT NULL,
      group_name TEXT NOT NULL DEFAULT '默认',
      icon_url TEXT,
      enabled INTEGER NOT NULL DEFAULT 1,
      poll_interval_sec INTEGER NOT NULL DEFAULT 1800,
      fetch_fulltext_on_ingest INTEGER NOT NULL DEFAULT 0,
      use_proxy INTEGER NOT NULL DEFAULT 0,
      etag TEXT,
      last_modified TEXT,
      last_instance TEXT,
      last_fetched_at INTEGER,
      next_fetch_at INTEGER NOT NULL DEFAULT 0,
      consecutive_failures INTEGER NOT NULL DEFAULT 0,
      last_error TEXT,
      created_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS entries (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      feed_id INTEGER NOT NULL REFERENCES feeds(id) ON DELETE CASCADE,
      guid TEXT NOT NULL,
      url TEXT NOT NULL,
      title TEXT NOT NULL,
      author TEXT,
      snippet TEXT NOT NULL DEFAULT '',
      published_at INTEGER NOT NULL,
      fetched_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL,
      content_hash TEXT NOT NULL,
      rule_state TEXT NOT NULL DEFAULT 'normal',
      rule_hits_json TEXT NOT NULL DEFAULT '[]',
      rule_labels_json TEXT NOT NULL DEFAULT '[]',
      rule_actions_json TEXT NOT NULL DEFAULT '{}',
      has_video INTEGER NOT NULL DEFAULT 0,
      thumbnail_raw_url TEXT,
      extraction_status TEXT NOT NULL DEFAULT 'none',
      media_meta_synced INTEGER NOT NULL DEFAULT 0,
      read INTEGER NOT NULL DEFAULT 0,
      starred INTEGER NOT NULL DEFAULT 0,
      UNIQUE(feed_id, guid)
    );

    CREATE TABLE IF NOT EXISTS contents (
      entry_id INTEGER PRIMARY KEY REFERENCES entries(id) ON DELETE CASCADE,
      feed_html TEXT NOT NULL DEFAULT '',
      extracted_html TEXT,
      plain_text TEXT NOT NULL DEFAULT '',
      extraction_status TEXT NOT NULL DEFAULT 'none',
      extraction_error TEXT,
      updated_at INTEGER NOT NULL
    );

    CREATE VIRTUAL TABLE IF NOT EXISTS entries_fts USING fts5(
      title,
      plain_text,
      content='',
      contentless_delete=1,
      tokenize='trigram'
    );

    CREATE TABLE IF NOT EXISTS rules (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      name TEXT NOT NULL,
      scope TEXT NOT NULL DEFAULT 'global',
      feed_id INTEGER REFERENCES feeds(id) ON DELETE CASCADE,
      group_name TEXT,
      priority INTEGER NOT NULL DEFAULT 100,
      enabled INTEGER NOT NULL DEFAULT 1,
      match_json TEXT NOT NULL,
      actions_json TEXT NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS ai_results (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
      kind TEXT NOT NULL,
      lang TEXT NOT NULL,
      content_hash TEXT NOT NULL,
      provider TEXT NOT NULL,
      model TEXT NOT NULL,
      prompt_version TEXT NOT NULL,
      result_json TEXT NOT NULL,
      created_at INTEGER NOT NULL,
      UNIQUE(entry_id, kind, lang, content_hash, provider, model, prompt_version)
    );

    CREATE TABLE IF NOT EXISTS img_host_policies (
      host TEXT PRIMARY KEY,
      need_proxy INTEGER NOT NULL DEFAULT 0,
      referer_mode TEXT NOT NULL DEFAULT 'entry_origin',
      custom_referer TEXT,
      updated_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS settings (
      key TEXT PRIMARY KEY,
      value TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS rsshub_instances (
      base_url TEXT PRIMARY KEY,
      region TEXT NOT NULL DEFAULT '',
      weight INTEGER NOT NULL DEFAULT 1,
      enabled INTEGER NOT NULL DEFAULT 1,
      source TEXT NOT NULL DEFAULT 'builtin'
    );

    CREATE TABLE IF NOT EXISTS rsshub_instance_health (
      base_url TEXT NOT NULL,
      transport TEXT NOT NULL,
      consecutive_failures INTEGER NOT NULL DEFAULT 0,
      cooldown_until INTEGER NOT NULL DEFAULT 0,
      last_success_at INTEGER,
      last_failure_at INTEGER,
      last_error TEXT,
      PRIMARY KEY (base_url, transport)
    );

    CREATE INDEX IF NOT EXISTS idx_feeds_next_fetch ON feeds(enabled, next_fetch_at);
    CREATE INDEX IF NOT EXISTS idx_entries_timeline ON entries(published_at DESC, id DESC);
    CREATE INDEX IF NOT EXISTS idx_entries_feed_timeline ON entries(feed_id, published_at DESC, id DESC);
    CREATE INDEX IF NOT EXISTS idx_entries_state ON entries(read, starred);
    CREATE INDEX IF NOT EXISTS idx_entries_unread_timeline ON entries(read, rule_state, published_at DESC, id DESC);
    CREATE INDEX IF NOT EXISTS idx_entries_feed_unread ON entries(feed_id, read, rule_state);
    CREATE INDEX IF NOT EXISTS idx_entries_updated ON entries(updated_at);
    CREATE INDEX IF NOT EXISTS idx_entries_sync ON entries(updated_at ASC, id ASC);
  `);

  // Idempotent migrations for existing rss.db files
  const ensureColumn = (table: string, column: string, definition: string) => {
    const cols = db.prepare(`PRAGMA table_info(${table})`).all() as Array<{ name: string }>;
    if (!cols.some((c) => c.name === column)) {
      db.exec(`ALTER TABLE ${table} ADD COLUMN ${column} ${definition}`);
    }
  };
  ensureColumn('rules', 'group_name', 'TEXT');
  ensureColumn('entries', 'rule_labels_json', "TEXT NOT NULL DEFAULT '[]'");
  ensureColumn('entries', 'rule_actions_json', "TEXT NOT NULL DEFAULT '{}'");
  ensureColumn('entries', 'has_video', 'INTEGER NOT NULL DEFAULT 0');
  ensureColumn('entries', 'thumbnail_raw_url', 'TEXT');
  ensureColumn('entries', 'extraction_status', "TEXT NOT NULL DEFAULT 'none'");
  ensureColumn('entries', 'media_meta_synced', 'INTEGER NOT NULL DEFAULT 0');
  ensureColumn('feeds', 'last_instance', 'TEXT');

  const now = Date.now();
  const seedHost = db.prepare(`
    INSERT OR IGNORE INTO img_host_policies (host, need_proxy, referer_mode, custom_referer, updated_at)
    VALUES (?, 1, ?, ?, ?)
  `);
  for (const h of DEFAULT_PROXY_HOSTS) {
    seedHost.run(h.host, h.referer_mode, h.custom_referer ?? null, now);
  }

  // 内置 RSSHub 公共实例种子：已存在时不覆盖（保留用户的启停/权重与健康状态）
  const seedRsshub = db.prepare(`
    INSERT OR IGNORE INTO rsshub_instances (base_url, region, weight, enabled, source)
    VALUES (?, ?, ?, 1, 'builtin')
  `);
  for (const inst of RSSHUB_SEED_INSTANCES) {
    seedRsshub.run(inst.baseUrl, inst.region, inst.weight);
  }

  backfillEntryMediaMeta(db);
}

export function syncEntryMediaMeta(
  db: RssDatabase,
  entryId: number,
  preloaded?: {
    feedHtml?: string | null;
    extractedHtml?: string | null;
    extractionStatus?: string | null;
  }
): { has_video: number; thumbnail_raw_url: string | null; extraction_status: string } {
  let feedHtml: string | null = null;
  let extractedHtml: string | null = null;
  let extractionStatus = 'none';

  if (preloaded) {
    feedHtml = preloaded.feedHtml ?? '';
    extractedHtml = preloaded.extractedHtml ?? null;
    extractionStatus = preloaded.extractionStatus ?? 'none';
  } else {
    const row = db
      .prepare('SELECT feed_html, extracted_html, extraction_status FROM contents WHERE entry_id = ?')
      .get(entryId) as
      | { feed_html: string | null; extracted_html: string | null; extraction_status: string | null }
      | undefined;
    feedHtml = row?.feed_html ?? '';
    extractedHtml = row?.extracted_html ?? null;
    extractionStatus = row?.extraction_status ?? 'none';
  }

  const { hasVideo, thumbnailRawUrl } = computeEntryMediaMeta(feedHtml, extractedHtml);
  db.prepare(`
    UPDATE entries
    SET has_video = ?,
        thumbnail_raw_url = ?,
        extraction_status = ?,
        media_meta_synced = 1
    WHERE id = ?
  `).run(hasVideo, thumbnailRawUrl, extractionStatus, entryId);

  return {
    has_video: hasVideo,
    thumbnail_raw_url: thumbnailRawUrl,
    extraction_status: extractionStatus
  };
}

/**
 * 批量补算尚未同步的行（列表/同步接口的兜底路径）：
 * 一次取回所有待补行的 contents，同一事务内只预编译一次 UPDATE，
 * 并把结果回写到传入的查询行，供后续 mapEntrySummary 直接使用。
 */
export function syncEntriesMediaMeta(db: RssDatabase, rows: Record<string, unknown>[]): void {
  const pending = rows.filter((r) => Number(r.media_meta_synced) !== 1);
  if (pending.length === 0) return;

  const ids = Array.from(new Set(pending.map((r) => Number(r.id))));
  const contents = new Map<
    number,
    { feed_html: string | null; extracted_html: string | null; extraction_status: string | null }
  >();
  const CHUNK_SIZE = 500;
  for (let i = 0; i < ids.length; i += CHUNK_SIZE) {
    const chunk = ids.slice(i, i + CHUNK_SIZE);
    const placeholders = chunk.map(() => '?').join(', ');
    const contentRows = db
      .prepare(
        `SELECT entry_id, feed_html, extracted_html, extraction_status FROM contents WHERE entry_id IN (${placeholders})`
      )
      .all(...chunk) as Array<{
      entry_id: number;
      feed_html: string | null;
      extracted_html: string | null;
      extraction_status: string | null;
    }>;
    for (const c of contentRows) contents.set(Number(c.entry_id), c);
  }

  const updateStmt = db.prepare(`
    UPDATE entries
    SET has_video = ?,
        thumbnail_raw_url = ?,
        extraction_status = ?,
        media_meta_synced = 1
    WHERE id = ?
  `);

  db.exec('BEGIN');
  try {
    for (const row of pending) {
      const id = Number(row.id);
      const content = contents.get(id);
      const { hasVideo, thumbnailRawUrl } = computeEntryMediaMeta(
        content?.feed_html ?? '',
        content?.extracted_html ?? null
      );
      const extractionStatus = content?.extraction_status ?? 'none';
      updateStmt.run(hasVideo, thumbnailRawUrl, extractionStatus, id);
      row.has_video = hasVideo;
      row.thumbnail_raw_url = thumbnailRawUrl;
      row.extraction_status = extractionStatus;
      row.media_meta_synced = 1;
    }
    db.exec('COMMIT');
  } catch (err) {
    db.exec('ROLLBACK');
    throw err;
  }
}

export function backfillEntryMediaMeta(db: RssDatabase): number {
  const rows = db
    .prepare(`
      SELECT e.id,
             COALESCE(c.feed_html, '') AS feed_html,
             c.extracted_html,
             COALESCE(c.extraction_status, 'none') AS extraction_status
      FROM entries e
      LEFT JOIN contents c ON c.entry_id = e.id
      WHERE e.media_meta_synced = 0
    `)
    .all() as Array<{
    id: number;
    feed_html: string;
    extracted_html: string | null;
    extraction_status: string;
  }>;

  if (rows.length === 0) return 0;

  const updateStmt = db.prepare(`
    UPDATE entries
    SET has_video = ?,
        thumbnail_raw_url = ?,
        extraction_status = ?,
        media_meta_synced = 1
    WHERE id = ?
  `);

  db.exec('BEGIN');
  try {
    for (const r of rows) {
      const { hasVideo, thumbnailRawUrl } = computeEntryMediaMeta(r.feed_html, r.extracted_html);
      updateStmt.run(hasVideo, thumbnailRawUrl, r.extraction_status || 'none', r.id);
    }
    db.exec('COMMIT');
  } catch (err) {
    db.exec('ROLLBACK');
    throw err;
  }

  return rows.length;
}

export function syncEntryFts(db: RssDatabase, entryId: number, title: string, plainText: string): void {
  const existing = db.prepare('SELECT rowid FROM entries_fts WHERE rowid = ?').get(entryId) as { rowid: number } | undefined;
  if (existing) {
    db.prepare('DELETE FROM entries_fts WHERE rowid = ?').run(entryId);
  }
  db.prepare('INSERT INTO entries_fts (rowid, title, plain_text) VALUES (?, ?, ?)').run(entryId, title, plainText);
}

export function deleteEntryFts(db: RssDatabase, entryId: number): void {
  db.prepare('DELETE FROM entries_fts WHERE rowid = ?').run(entryId);
}

export function seedDefaultFeeds(db: RssDatabase): { added: number; skipped: number } {
  const now = Date.now();
  const stmt = db.prepare(`
    INSERT OR IGNORE INTO feeds (url, site_url, title, group_name, fetch_fulltext_on_ingest, use_proxy, next_fetch_at, created_at)
    VALUES (?, ?, ?, ?, ?, ?, 0, ?)
  `);
  let added = 0;
  let skipped = 0;
  for (const f of DEFAULT_FEEDS) {
    const res = stmt.run(f.url, f.site_url, f.title, f.group_name, f.fetch_fulltext_on_ingest, f.use_proxy, now);
    if (Number(res.changes) > 0) added += 1;
    else skipped += 1;
  }
  return { added, skipped };
}
