import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { READ_LATER_FEED_URL } from '@rss-reader/shared';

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

    CREATE INDEX IF NOT EXISTS idx_feeds_next_fetch ON feeds(enabled, next_fetch_at);
    CREATE INDEX IF NOT EXISTS idx_entries_timeline ON entries(published_at DESC, id DESC);
    CREATE INDEX IF NOT EXISTS idx_entries_feed_timeline ON entries(feed_id, published_at DESC, id DESC);
    CREATE INDEX IF NOT EXISTS idx_entries_state ON entries(read, starred);
    CREATE INDEX IF NOT EXISTS idx_entries_updated ON entries(updated_at);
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

  const now = Date.now();
  const seedHost = db.prepare(`
    INSERT OR IGNORE INTO img_host_policies (host, need_proxy, referer_mode, custom_referer, updated_at)
    VALUES (?, 1, ?, ?, ?)
  `);
  for (const h of DEFAULT_PROXY_HOSTS) {
    seedHost.run(h.host, h.referer_mode, h.custom_referer ?? null, now);
  }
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

export function ensureReadLaterFeed(db: RssDatabase): number {
  const existing = db.prepare('SELECT id FROM feeds WHERE url = ?').get(READ_LATER_FEED_URL) as
    | { id: number }
    | undefined;
  if (existing) {
    return Number(existing.id);
  }
  const now = Date.now();
  const res = db.prepare(`
    INSERT INTO feeds (
      url, site_url, title, group_name, enabled, poll_interval_sec,
      fetch_fulltext_on_ingest, use_proxy, next_fetch_at, created_at
    ) VALUES (?, '', '稍后阅读', '稍后阅读', 0, 86400, 1, 0, 0, ?)
  `).run(READ_LATER_FEED_URL, now);
  return Number(res.lastInsertRowid);
}
