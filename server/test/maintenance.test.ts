import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase, syncEntryFts } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import { resolveThumbnailUrl } from '../src/img-proxy.js';
import { extractFirstThumbnailUrl } from '../src/media-meta.js';
import { generateOpml, parseOpml } from '../src/opml.js';

function createTestHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'secret-token',
    hmacSecret: 'hmac-test-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  return { app, db, config };
}

describe('P0 filtering, thumbnails & data governance', () => {
  const headers = { Authorization: 'Bearer secret-token', 'Content-Type': 'application/json' };

  it('round-trips OPML export/import with XML escaping and serves /api/feeds/export-opml', async () => {
    const feeds = [
      {
        title: 'R&D "Tech" <Blog>',
        url: 'https://rd.example/rss.xml?a=1&b=2',
        site_url: 'https://rd.example/',
        group_name: '技术 & 架构'
      },
      {
        title: '博海拾贝',
        url: 'https://feed.luobo8.com/',
        site_url: 'https://www.bohaishibei.com/',
        group_name: '精选图文'
      }
    ];
    const xml = generateOpml(feeds);
    const parsed = parseOpml(xml);
    expect(parsed).toHaveLength(2);
    expect(parsed[0].title).toBe('R&D "Tech" <Blog>');
    expect(parsed[0].url).toBe('https://rd.example/rss.xml?a=1&b=2');
    expect(parsed[0].groupName).toBe('技术 & 架构');
    expect(parsed[1].title).toBe('博海拾贝');
    expect(parsed[1].groupName).toBe('精选图文');

    const { app, db } = createTestHarness();
    const now = Date.now();
    for (const f of feeds) {
      db.prepare(
        'INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES (?, ?, ?, ?, 0, ?)'
      ).run(f.url, f.site_url, f.title, f.group_name, now);
    }
    const res = await app.request('/api/feeds/export-opml', { headers });
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain('application/xml');
    expect(res.headers.get('content-disposition')).toContain('rss-reader-feeds.opml');
    const body = await res.text();
    expect(parseOpml(body)).toHaveLength(2);
  });

  it('extracts valid first thumbnail (direct-first or proxied) and skips tracking/svg/placeholder images', () => {
    const { db, config } = createTestHarness();
    const html = `
      <img src="data:image/png;base64,abc">
      <img src="https://example.com/pixel.gif" width="1" height="1">
      <img src="https://example.com/zw.png">
      <img src="https://example.com/icon.svg">
      <img src="https://img.iplaysoft.com/cover.jpg">
    `;
    const direct = resolveThumbnailUrl(extractFirstThumbnailUrl(html), 'https://www.iplaysoft.com/', db, config.hmacSecret);
    expect(direct.url).toBe('https://img.iplaysoft.com/cover.jpg');
    expect(direct.proxyUrl).toContain('/img?u=');
    expect(direct.host).toBe('img.iplaysoft.com');

    const hotlink = resolveThumbnailUrl(
      extractFirstThumbnailUrl('<img src="https://assets.bohaishibei.com/pic.webp">'),
      'https://www.bohaishibei.com/',
      db,
      config.hmacSecret
    );
    expect(hotlink.url).toContain('/img?u=');
    expect(hotlink.proxyUrl).toBeNull();
    expect(hotlink.host).toBe('assets.bohaishibei.com');
  });

  it('filters timeline by group and label, and exposes thumbnail fields', async () => {
    const { app, db } = createTestHarness();
    const now = Date.now();
    const f1 = Number(
      db.prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://a.example/rss', 'https://a.example/', 'Tech Feed', '科技', 0, ?)"
      ).run(now).lastInsertRowid
    );
    const f2 = Number(
      db.prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://b.example/rss', 'https://b.example/', 'Life Feed', '生活', 0, ?)"
      ).run(now).lastInsertRowid
    );

    const e1 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, rule_labels_json) VALUES (?, 'g1', 'https://a.example/1', 'AI 新闻', '摘要1', ?, ?, ?, 'h1', '[\"必读\",\"AI\"]')"
      ).run(f1, now, now, now).lastInsertRowid
    );
    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>正文</p><img src=\"https://a.example/thumb.jpg\">', '正文', ?)"
    ).run(e1, now);

    const e2 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, rule_labels_json) VALUES (?, 'g2', 'https://b.example/2', '周末食谱', '摘要2', ?, ?, ?, 'h2', '[\"美食\"]')"
      ).run(f2, now - 1000, now, now).lastInsertRowid
    );
    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>食谱</p>', '食谱', ?)"
    ).run(e2, now);

    const byGroup = (await (
      await app.request(`/api/timeline?group=${encodeURIComponent('科技')}`, { headers })
    ).json()) as { items: Array<{ title: string; thumbnail_url: string | null }> };
    expect(byGroup.items).toHaveLength(1);
    expect(byGroup.items[0].title).toBe('AI 新闻');
    expect(byGroup.items[0].thumbnail_url).toBe('https://a.example/thumb.jpg');

    const byLabel = (await (
      await app.request(`/api/timeline?label=${encodeURIComponent('美食')}`, { headers })
    ).json()) as { items: Array<{ title: string }> };
    expect(byLabel.items).toHaveLength(1);
    expect(byLabel.items[0].title).toBe('周末食谱');

    // Mark group read
    const markRes = (await (
      await app.request('/api/entries/mark-all-read', {
        method: 'POST',
        headers,
        body: JSON.stringify({ group: '科技' })
      })
    ).json()) as { updated: number };
    expect(markRes.updated).toBe(1);
  });

  it('purges expired non-starred entries (including FTS/contents/ai_results) while keeping starred & recent entries', async () => {
    const { app, db } = createTestHarness();
    const now = Date.now();
    const dayMs = 86_400_000;
    const feedId = Number(
      db.prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://t.example/rss', 'https://t.example/', 'Test', '默认', 0, ?)"
      ).run(now).lastInsertRowid
    );

    const insertEntry = (guid: string, title: string, publishedAt: number, starred: number) => {
      const id = Number(
        db.prepare(
          "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, starred) VALUES (?, ?, 'https://t.example/p', ?, 's', ?, ?, ?, 'h', ?)"
        ).run(feedId, guid, title, publishedAt, now, now, starred).lastInsertRowid
      );
      db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>body</p>', '旧文章关键字', ?)").run(id, now);
      db.prepare(
        "INSERT INTO ai_results (entry_id, kind, lang, content_hash, provider, model, prompt_version, result_json, created_at) VALUES (?, 'summary', 'zh-CN', 'feed:abc', 'p', 'm', 'v1', '{\"markdown\":\"ok\"}', ?)"
      ).run(id, now);
      syncEntryFts(db, id, title, '旧文章关键字');
      return id;
    };

    const oldUnstarredId = insertEntry('old-normal', '超期未星标', now - 120 * dayMs, 0);
    const oldStarredId = insertEntry('old-star', '超期已星标', now - 120 * dayMs, 1);
    const freshId = insertEntry('fresh', '最近文章', now - 10 * dayMs, 0);

    const status = (await (await app.request('/api/maintenance/retention', { headers })).json()) as {
      retentionDays: number;
      totalEntries: number;
      starredEntries: number;
      expirableEntries: number;
    };
    expect(status.retentionDays).toBe(90);
    expect(status.totalEntries).toBe(3);
    expect(status.starredEntries).toBe(1);
    expect(status.expirableEntries).toBe(1);

    // Retention = 0 disables purge
    await app.request('/api/maintenance/retention', {
      method: 'PUT',
      headers,
      body: JSON.stringify({ retentionDays: 0 })
    });
    const noop = (await (await app.request('/api/maintenance/purge', { method: 'POST', headers })).json()) as {
      deleted: number;
    };
    expect(noop.deleted).toBe(0);

    // Purge with 90 days
    await app.request('/api/maintenance/retention', {
      method: 'PUT',
      headers,
      body: JSON.stringify({ retentionDays: 90 })
    });
    const purge = (await (await app.request('/api/maintenance/purge', { method: 'POST', headers })).json()) as {
      deleted: number;
      remaining: number;
    };
    expect(purge.deleted).toBe(1);
    expect(purge.remaining).toBe(2);

    expect(db.prepare('SELECT id FROM entries WHERE id = ?').get(oldUnstarredId)).toBeUndefined();
    expect(db.prepare('SELECT entry_id FROM contents WHERE entry_id = ?').get(oldUnstarredId)).toBeUndefined();
    expect(db.prepare('SELECT id FROM ai_results WHERE entry_id = ?').get(oldUnstarredId)).toBeUndefined();
    expect(db.prepare('SELECT id FROM entries WHERE id = ?').get(oldStarredId)).toBeTruthy();
    expect(db.prepare('SELECT id FROM entries WHERE id = ?').get(freshId)).toBeTruthy();
  });
});
