import { DatabaseSync } from 'node:sqlite';
import { describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { invalidateImgPolicyCache } from '../src/img-proxy.js';
import { loadConfig } from '../src/config.js';
import { initSchema, openDatabase, syncEntriesMediaMeta, syncEntryMediaMeta } from '../src/db.js';
import { computeEntryMediaMeta, detectHasVideo, extractFirstThumbnailUrl } from '../src/media-meta.js';
import { FeedScheduler } from '../src/scheduler.js';

describe('precomputed entry media metadata', () => {
  it('detects video patterns accurately and ignores plain text', () => {
    const samples = [
      '<a href="https://www.bilibili.com/video/BV1xx/">BV</a>',
      '<iframe src="https://player.bilibili.com/player.html?bvid=BV1xx"></iframe>',
      '<a href="https://www.youtube.com/watch?v=abc">YT</a>',
      '<a href="https://youtu.be/abc">short</a>',
      '<iframe src="https://www.youtube.com/embed/abc"></iframe>',
      '<a href="https://vimeo.com/12345">Vimeo</a>',
      '<video src="https://cdn.example/stream"></video>',
      '<a href="https://cdn.example/clip.mp4">mp4</a>',
      '<a href="https://cdn.example/clip.webm">webm</a>'
    ];
    for (const s of samples) {
      expect(detectHasVideo(s), s).toBe(true);
    }
    expect(detectHasVideo('<p>普通图文文章</p>', null)).toBe(false);
    expect(detectHasVideo(null, '<a href="https://example.com/post">link</a>')).toBe(false);
  });

  it('extracts first valid thumbnail and skips tracking/inline/proxy/svg images', () => {
    const html = `
      <img src="data:image/png;base64,abc">
      <img src="/img?u=1&r=2&s=3">
      <img src="https://a.example/logo.svg">
      <img src="https://a.example/spacer.gif">
      <img src="https://a.example/t.png" width="1" height="1">
      <img src="https://cdn.example/real-cover.jpg?w=600">
      <img src="https://cdn.example/second.jpg">
    `;
    expect(extractFirstThumbnailUrl(html)).toBe('https://cdn.example/real-cover.jpg?w=600');
    expect(extractFirstThumbnailUrl('<p>no images</p>')).toBeNull();

    // Prefers extractedHtml over feedHtml, falls back to feedHtml when extractedHtml has no image
    expect(
      computeEntryMediaMeta(
        '<img src="https://feed.example/1.jpg">',
        '<p>clean</p><img src="https://ext.example/2.jpg">'
      )
    ).toEqual({
      hasVideo: 0,
      thumbnailRawUrl: 'https://ext.example/2.jpg'
    });
    expect(
      computeEntryMediaMeta(
        '<img src="https://feed.example/1.jpg"><a href="https://youtu.be/xyz">v</a>',
        '<p>text only</p>'
      )
    ).toEqual({
      hasVideo: 1,
      thumbnailRawUrl: 'https://feed.example/1.jpg'
    });
  });

  it('skips emoji images and tiny icons when selecting thumbnails', () => {
    const html = `
      <p>段落<img src="https://assets.imedao.com/ugc/images/face/emoji_41.png?v=1" alt="[呲牙]" height="24" /></p>
      <p>微博表情<img src="https://face.t.sinajs.cn/t4/appstyle/expression/ext/normal/e3/2018new_weixiao_org.png" /></p>
      <p>小图标<img src="https://cdn.example/badge.png" width="32" /></p>
      <p>小图高<img src="https://cdn.example/icon.png" height="36px" /></p>
      <p>弱路径表情<img src="https://cdn.example/face/laugh.png" alt=":laugh:" /></p>
      <p>真实照片<img src="https://cdn.example/photos/face/portrait.jpg" alt="人像摄影" /></p>
    `;
    expect(extractFirstThumbnailUrl(html)).toBe('https://cdn.example/photos/face/portrait.jpg');

    expect(
      extractFirstThumbnailUrl(
        '<img src="https://assets.imedao.com/ugc/images/face/emoji_41.png?v=1" alt="[呲牙]" height="24" />'
      )
    ).toBeNull();
  });

  it('migrates legacy entries table and backfills media metadata idempotently', () => {
    const db = new DatabaseSync(':memory:');
    const now = Date.now();
    db.exec(`
      CREATE TABLE feeds (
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
      CREATE TABLE entries (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        feed_id INTEGER NOT NULL,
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
        read INTEGER NOT NULL DEFAULT 0,
        starred INTEGER NOT NULL DEFAULT 0,
        UNIQUE(feed_id, guid)
      );
      CREATE TABLE contents (
        entry_id INTEGER PRIMARY KEY,
        feed_html TEXT NOT NULL DEFAULT '',
        extracted_html TEXT,
        plain_text TEXT NOT NULL DEFAULT '',
        extraction_status TEXT NOT NULL DEFAULT 'none',
        extraction_error TEXT,
        updated_at INTEGER NOT NULL
      );
      CREATE TABLE rules (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL,
        scope TEXT NOT NULL DEFAULT 'global',
        feed_id INTEGER,
        priority INTEGER NOT NULL DEFAULT 100,
        enabled INTEGER NOT NULL DEFAULT 1,
        match_json TEXT NOT NULL,
        actions_json TEXT NOT NULL,
        updated_at INTEGER NOT NULL
      );
    `);

    const feedId = Number(
      db.prepare("INSERT INTO feeds (url, title, created_at) VALUES ('https://m.example/rss', '旧库源', ?)").run(now)
        .lastInsertRowid
    );
    const e1 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://m.example/1', '视频图文', ?, ?, ?, 'h1')"
      ).run(feedId, now, now, now).lastInsertRowid
    );
    const e2 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g2', 'https://m.example/2', '纯文字', ?, ?, ?, 'h2')"
      ).run(feedId, now - 1000, now, now).lastInsertRowid
    );

    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, updated_at) VALUES (?, '<p>old</p>', '<img src=\"https://cdn.example/cover.jpg\"><a href=\"https://www.bilibili.com/video/BV1xx\">bv</a>', 'body', 'ok', ?)"
    ).run(e1, now);
    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, updated_at) VALUES (?, '<p>plain text</p>', NULL, 'plain text', 'none', ?)"
    ).run(e2, now);

    // Run schema migration + backfill twice to verify idempotency
    initSchema(db);
    initSchema(db);

    const r1 = db
      .prepare('SELECT has_video, thumbnail_raw_url, extraction_status, media_meta_synced FROM entries WHERE id = ?')
      .get(e1) as Record<string, unknown>;
    expect(r1).toEqual({
      has_video: 1,
      thumbnail_raw_url: 'https://cdn.example/cover.jpg',
      extraction_status: 'ok',
      media_meta_synced: 1
    });

    const r2 = db
      .prepare('SELECT has_video, thumbnail_raw_url, extraction_status, media_meta_synced FROM entries WHERE id = ?')
      .get(e2) as Record<string, unknown>;
    expect(r2).toEqual({
      has_video: 0,
      thumbnail_raw_url: null,
      extraction_status: 'none',
      media_meta_synced: 1
    });
  });

  it('serves timeline media metadata from entries without reading contents and signs proxy hosts dynamically', async () => {
    const config = loadConfig({
      dbPath: ':memory:',
      appToken: 'tok',
      hmacSecret: 'hmac-secret'
    });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const now = Date.now();
    const headers = { Authorization: 'Bearer tok' };

    const feedId = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, created_at) VALUES ('https://t.example/rss', 'https://t.example/', '测试源', ?)").run(now)
        .lastInsertRowid
    );
    const entryId = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://t.example/1', '带图视频', ?, ?, ?, 'h1')"
      ).run(feedId, now, now, now).lastInsertRowid
    );
    syncEntryMediaMeta(db, entryId, {
      feedHtml: '<img src="https://proxy-me.example/p.jpg"><a href="https://youtu.be/abc">v</a>',
      extractedHtml: null,
      extractionStatus: 'ok'
    });

    // No row exists in contents at all, yet timeline returns complete media metadata
    const res1 = await app.request('/api/timeline', { headers });
    expect(res1.status).toBe(200);
    const body1 = (await res1.json()) as {
      items: Array<{ has_video: boolean; thumbnail_url: string | null; thumbnail_proxy_url: string | null; extraction_status: string }>;
    };
    expect(body1.items).toHaveLength(1);
    expect(body1.items[0].has_video).toBe(true);
    expect(body1.items[0].thumbnail_url).toBe('https://proxy-me.example/p.jpg');
    expect(body1.items[0].thumbnail_proxy_url).toContain('/img?');
    expect(body1.items[0].extraction_status).toBe('ok');

    // Dynamically adding host to img_host_policies switches thumbnail_url to signed proxy without recomputing HTML
    db.prepare(
      "INSERT INTO img_host_policies (host, need_proxy, referer_mode, updated_at) VALUES ('proxy-me.example', 1, 'empty', ?)"
    ).run(now);
    invalidateImgPolicyCache(db);
    const res2 = await app.request('/api/timeline', { headers });
    const body2 = (await res2.json()) as {
      items: Array<{ thumbnail_url: string | null; thumbnail_proxy_url: string | null }>;
    };
    expect(body2.items[0].thumbnail_url).toContain('/img?');
    expect(body2.items[0].thumbnail_proxy_url).toBeNull();
  });

  it('batch-syncs unsynced rows from contents in one pass and handles rows without contents', () => {
    const db = openDatabase(':memory:');
    const now = Date.now();
    const feedId = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, created_at) VALUES ('https://b.example/rss', 'https://b.example/', '批量源', ?)").run(now)
        .lastInsertRowid
    );
    const e1 = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'b1', 'https://b.example/1', '图文', ?, ?, ?, 'hb1')")
        .run(feedId, now, now, now).lastInsertRowid
    );
    const e2 = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'b2', 'https://b.example/2', '无正文', ?, ?, ?, 'hb2')")
        .run(feedId, now - 1, now, now).lastInsertRowid
    );
    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, updated_at) VALUES (?, '<p>x</p>', '<img src=\"https://cdn.example/b.jpg\"><a href=\"https://youtu.be/bv1\">v</a>', 'text', 'ok', ?)"
    ).run(e1, now);

    const rows = db
      .prepare('SELECT id, media_meta_synced FROM entries WHERE id IN (?, ?) ORDER BY id')
      .all(e1, e2) as Array<Record<string, unknown>>;
    syncEntriesMediaMeta(db, rows);

    expect(rows[0]).toMatchObject({
      has_video: 1,
      thumbnail_raw_url: 'https://cdn.example/b.jpg',
      extraction_status: 'ok',
      media_meta_synced: 1
    });
    expect(rows[1]).toMatchObject({
      has_video: 0,
      thumbnail_raw_url: null,
      extraction_status: 'none',
      media_meta_synced: 1
    });
    const stored = db
      .prepare('SELECT has_video, thumbnail_raw_url, extraction_status, media_meta_synced FROM entries WHERE id = ?')
      .get(e1) as Record<string, unknown>;
    expect(stored).toEqual({
      has_video: 1,
      thumbnail_raw_url: 'https://cdn.example/b.jpg',
      extraction_status: 'ok',
      media_meta_synced: 1
    });

    // Second call is a no-op (already synced) and must not throw
    const again = db.prepare('SELECT id, media_meta_synced FROM entries WHERE id = ?').all(e1) as Array<Record<string, unknown>>;
    expect(() => syncEntriesMediaMeta(db, again)).not.toThrow();
  });

  it('recovers media metadata on timeline and sync fallbacks for unsynced rows', async () => {
    const config = loadConfig({
      dbPath: ':memory:',
      appToken: 'tok2',
      hmacSecret: 'hmac-secret'
    });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const now = Date.now();
    const headers = { Authorization: 'Bearer tok2' };

    const feedId = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, created_at) VALUES ('https://f.example/rss', 'https://f.example/', '回退源', ?)").run(now)
        .lastInsertRowid
    );
    const insertUnsynced = (guid: string, ts: number, html: string) => {
      const id = Number(
        db.prepare("INSERT INTO entries (feed_id, guid, url, title, published_at, fetched_at, updated_at, content_hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
          .run(feedId, guid, `https://f.example/${guid}`, guid, ts, ts, ts, `hash-${guid}`).lastInsertRowid
      );
      db.prepare(
        "INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, updated_at) VALUES (?, ?, NULL, '', 'ok', ?)"
      ).run(id, html, ts);
      return id;
    };

    const timelineId = insertUnsynced('tl', now, '<video src="https://cdn.example/v.mp4"></video><img src="https://cdn.example/t.jpg">');
    const timelineRes = await app.request('/api/timeline', { headers });
    expect(timelineRes.status).toBe(200);
    const timelineBody = (await timelineRes.json()) as {
      items: Array<{ id: number; has_video: boolean; thumbnail_url: string | null; extraction_status: string }>;
    };
    const item = timelineBody.items.find((it) => it.id === timelineId);
    expect(item).toMatchObject({
      has_video: true,
      thumbnail_url: 'https://cdn.example/t.jpg',
      extraction_status: 'ok'
    });
    const row = db.prepare('SELECT media_meta_synced FROM entries WHERE id = ?').get(timelineId) as { media_meta_synced: number };
    expect(row.media_meta_synced).toBe(1);

    // Sync fallback: another unsynced row is recovered too
    const syncId = insertUnsynced('sy', now + 10, '<a href="https://www.bilibili.com/video/BV1xy">bv</a><img src="https://cdn.example/s.jpg">');
    const syncRes = await app.request('/api/sync?since_ts=0&since_id=0', { headers });
    expect(syncRes.status).toBe(200);
    const syncBody = (await syncRes.json()) as {
      entries: Array<{ id: number; has_video: boolean; thumbnail_url: string | null }>;
    };
    const syncItem = syncBody.entries.find((it) => it.id === syncId);
    expect(syncItem).toMatchObject({
      has_video: true,
      thumbnail_url: 'https://cdn.example/s.jpg'
    });
  });
});
