import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase, syncEntryFts } from '../src/db.js';
import { FeedScheduler, isPlaceholderFeedTitle } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import { rewriteHtmlImages } from '../src/img-proxy.js';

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

describe('api & db integration', () => {
  it('enforces Bearer token auth only', async () => {
    const { app } = createTestHarness();

    const unauth = await app.request('/api/feeds');
    expect(unauth.status).toBe(401);

    const health = await app.request('/api/health');
    expect(health.status).toBe(200);

    const sessionUnauth = await (await app.request('/api/session')).json() as { authenticated: boolean };
    expect(sessionUnauth.authenticated).toBe(false);

    const sessionPost = await app.request('/api/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: 'secret-token' })
    });
    expect(sessionPost.status).toBe(404);

    const sessionAuth = await (await app.request('/api/session', {
      headers: { Authorization: 'Bearer secret-token' }
    })).json() as { authenticated: boolean };
    expect(sessionAuth.authenticated).toBe(true);

    const withBearer = await app.request('/api/feeds', {
      headers: { Authorization: 'Bearer secret-token' }
    });
    expect(withBearer.status).toBe(200);

    const rootRes = await app.request('/');
    expect(rootRes.status).toBe(404);
  });

  it('supports FTS5 trigram Chinese search, LIKE fallback, and keyset cursor pagination', async () => {
    const { app, db } = createTestHarness();
    const now = Date.now();
    const feedRes = db.prepare(
      "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://t.example/rss', 'https://t.example/', '测试源', '默认', 0, ?)"
    ).run(now);
    const feedId = Number(feedRes.lastInsertRowid);

    const entries = [
      { guid: '1', title: '异次元软件推荐', text: '开源笔记与本地同步工具测评', ts: now - 3000 },
      { guid: '2', title: '博海拾贝精选', text: '防盗链图片代理实现记录', ts: now - 2000 },
      { guid: '3', title: '潮流周刊第215期', text: '关于个人项目与阅读器排版设计', ts: now - 1000 }
    ];
    for (const e of entries) {
      const r = db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, ?, 'https://t.example/p', ?, ?, ?, ?, ?, 'h')"
      ).run(feedId, e.guid, e.title, e.text, e.ts, now, now);
      const id = Number(r.lastInsertRowid);
      db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)").run(id, `<p>${e.text}</p>`, e.text, now);
      syncEntryFts(db, id, e.title, e.text);
    }

    const headers = { Authorization: 'Bearer secret-token' };

    // Keyset pagination page 1 (limit 2)
    const p1 = await (await app.request('/api/timeline?limit=2', { headers })).json() as {
      items: Array<{ title: string }>;
      nextCursor: string | null;
      hasMore: boolean;
    };
    expect(p1.items).toHaveLength(2);
    expect(p1.hasMore).toBe(true);
    expect(p1.items[0].title).toBe('潮流周刊第215期');

    const p2 = await (await app.request(`/api/timeline?limit=2&cursor=${encodeURIComponent(p1.nextCursor!)}`, { headers })).json() as {
      items: Array<{ title: string }>;
      hasMore: boolean;
    };
    expect(p2.items).toHaveLength(1);
    expect(p2.hasMore).toBe(false);
    expect(p2.items[0].title).toBe('异次元软件推荐');

    // FTS5 trigram search (3+ chars)
    const ftsRes = await (await app.request(`/api/timeline?q=${encodeURIComponent('图片代理')}`, { headers })).json() as {
      items: Array<{ title: string }>;
    };
    expect(ftsRes.items).toHaveLength(1);
    expect(ftsRes.items[0].title).toBe('博海拾贝精选');

    // 2-char fallback LIKE search
    const shortRes = await (await app.request(`/api/timeline?q=${encodeURIComponent('周刊')}`, { headers })).json() as {
      items: Array<{ title: string }>;
    };
    expect(shortRes.items).toHaveLength(1);
    expect(shortRes.items[0].title).toBe('潮流周刊第215期');

    // Updating FTS row (as extractFullArticle does) must succeed without throwing
    syncEntryFts(db, 1, '异次元软件推荐', '更新后的全文内容包含新关键词极客效率');
    const updatedFts = await (await app.request(`/api/timeline?q=${encodeURIComponent('极客效率')}`, { headers })).json() as {
      items: Array<{ title: string }>;
    };
    expect(updatedFts.items).toHaveLength(1);
    expect(updatedFts.items[0].title).toBe('异次元软件推荐');
  });

  it('rewrites known hotlink image hosts to /img and keeps normal hosts direct-first', async () => {
    const { app, db, config } = createTestHarness();
    const html = '<img src="https://assets.bohaishibei.com/1.webp"><img src="https://img.iplaysoft.com/2.jpg">';
    const rewritten = rewriteHtmlImages(html, 'https://www.bohaishibei.com/', db, config.hmacSecret);
    expect(rewritten).toContain('src="/img?u=');
    expect(rewritten).toContain('data-proxied="1"');
    expect(rewritten).toContain('src="https://img.iplaysoft.com/2.jpg"');
    expect(rewritten).toContain('data-proxy-src="/img?u=');

    // Report normal host as needing proxy -> next rewrite uses /img directly
    const rep = await app.request('/api/img-hosts/report', {
      method: 'POST',
      headers: { Authorization: 'Bearer secret-token', 'Content-Type': 'application/json' },
      body: JSON.stringify({ host: 'img.iplaysoft.com' })
    });
    expect(rep.status).toBe(200);

    const rewrittenAfter = rewriteHtmlImages(html, 'https://www.iplaysoft.com/', db, config.hmacSecret);
    expect(rewrittenAfter).not.toContain('src="https://img.iplaysoft.com/2.jpg"');
  });

  it('detects placeholder hostname titles and updates feed remarks via PATCH', async () => {
    expect(isPlaceholderFeedTitle('feed.luobo8.com', 'https://feed.luobo8.com/')).toBe(true);
    expect(isPlaceholderFeedTitle('https://feed.luobo8.com/', 'https://feed.luobo8.com/')).toBe(true);
    expect(isPlaceholderFeedTitle('', 'https://feed.luobo8.com/')).toBe(true);
    expect(isPlaceholderFeedTitle('博海拾贝', 'https://feed.luobo8.com/')).toBe(false);

    const { app, db } = createTestHarness();
    const now = Date.now();
    const feedRes = db.prepare(
      "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://feed.luobo8.com/', 'https://www.bohaishibei.com/', 'feed.luobo8.com', '默认', 0, ?)"
    ).run(now);
    const feedId = Number(feedRes.lastInsertRowid);
    const entryRes = db.prepare(
      "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://www.bohaishibei.com/post/1', '文章标题', '摘要', ?, ?, ?, 'h1')"
    ).run(feedId, now, now, now);
    db.prepare(
      "INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>正文</p>', '正文', ?)"
    ).run(Number(entryRes.lastInsertRowid), now);

    const headers = { Authorization: 'Bearer secret-token', 'Content-Type': 'application/json' };

    const bad = await app.request(`/api/feeds/${feedId}`, {
      method: 'PATCH',
      headers,
      body: JSON.stringify({ title: '   ' })
    });
    expect(bad.status).toBe(400);

    const ok = await app.request(`/api/feeds/${feedId}`, {
      method: 'PATCH',
      headers,
      body: JSON.stringify({ title: '渤海拾贝', group_name: '精选图文' })
    });
    expect(ok.status).toBe(200);
    const updated = (await ok.json()) as { title: string; group_name: string };
    expect(updated.title).toBe('渤海拾贝');
    expect(updated.group_name).toBe('精选图文');

    const tl = (await (await app.request('/api/timeline', { headers })).json()) as {
      items: Array<{ feed_title: string }>;
    };
    expect(tl.items[0].feed_title).toBe('渤海拾贝');
  });
});
