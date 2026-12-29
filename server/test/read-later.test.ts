import { afterEach, describe, expect, it, vi } from 'vitest';
import { READ_LATER_FEED_URL } from '@rss-reader/shared';
import { loadConfig } from '../src/config.js';
import { ensureReadLaterFeed, openDatabase } from '../src/db.js';
import { FeedScheduler, fetchFeedById } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import { getRetentionStatus, purgeExpiredEntries } from '../src/maintenance.js';

const mockFetchWithTransport = vi.fn<(...args: unknown[]) => Promise<Response>>();

vi.mock('../src/net.js', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/net.js')>();
  return {
    ...actual,
    fetchWithTransport: (...args: unknown[]) => mockFetchWithTransport(...args)
  };
});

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

const AUTH_HEADERS = {
  Authorization: 'Bearer secret-token',
  'Content-Type': 'application/json'
};

describe('read-it-later & batch entry state', () => {
  afterEach(() => {
    mockFetchWithTransport.mockReset();
    vi.restoreAllMocks();
  });

  it('saves a URL with extracted title/author/content, indexes FTS, deduplicates, and protects feed', async () => {
    const sampleHtml = `
      <!doctype html>
      <html lang="zh-CN">
        <head><title>网页原标题示例</title><meta name="author" content="林工" /></head>
        <body>
          <article>
            <h1>深入理解离线优先架构</h1>
            <p>离线优先阅读器应当在弱网和地铁环境中保持秒开体验，并通过本地 SQLite 队列保证已读与收藏状态不丢失。</p>
            <p>结合稍后阅读功能，任意网页链接都可以一键抽取正文，并直接复用流式 AI 摘要和双语翻译能力。</p>
          </article>
        </body>
      </html>
    `;
    mockFetchWithTransport.mockImplementation(async () => {
      return new Response(sampleHtml, {
        status: 200,
        headers: { 'content-type': 'text/html; charset=utf-8' }
      });
    });

    const { app, db, config } = createTestHarness();

    // 1. Create read-later entry
    const res1 = await app.request('/api/entries/save-url', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ url: 'https://example.com/offline-arch#section-1' })
    });
    expect(res1.status).toBe(201);
    const body1 = (await res1.json()) as {
      created: boolean;
      feedId: number;
      entry: { id: number; url: string; title: string; extraction_status: string; feed_id: number; starred: boolean };
    };
    expect(body1.created).toBe(true);
    expect(body1.entry.url).toBe('https://example.com/offline-arch');
    expect(body1.entry.title.length).toBeGreaterThan(0);
    expect(body1.entry.feed_id).toBe(body1.feedId);
    expect(body1.entry.extraction_status).toBe('ok');
    expect(body1.entry.starred).toBe(false);

    // 2. Duplicate URL deduplicates and applies star:true
    const res2 = await app.request('/api/entries/save-url', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ url: 'https://example.com/offline-arch#other-hash', star: true })
    });
    expect(res2.status).toBe(200);
    const body2 = (await res2.json()) as {
      created: boolean;
      entry: { id: number; starred: boolean };
    };
    expect(body2.created).toBe(false);
    expect(body2.entry.id).toBe(body1.entry.id);
    expect(body2.entry.starred).toBe(true);

    // 3. FTS5 search finds the saved page
    const searchRes = await app.request(`/api/timeline?q=${encodeURIComponent('离线优先')}`, {
      headers: { Authorization: 'Bearer secret-token' }
    });
    expect(searchRes.status).toBe(200);
    const searchBody = (await searchRes.json()) as { items: Array<{ id: number }> };
    expect(searchBody.items.some((i) => i.id === body1.entry.id)).toBe(true);

    // 4. Built-in feed cannot be deleted or modified
    const delRes = await app.request(`/api/feeds/${body1.feedId}`, {
      method: 'DELETE',
      headers: { Authorization: 'Bearer secret-token' }
    });
    expect(delRes.status).toBe(400);

    const patchRes = await app.request(`/api/feeds/${body1.feedId}`, {
      method: 'PATCH',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ enabled: true, title: '被修改' })
    });
    expect(patchRes.status).toBe(400);

    // Health check excludes built-in read-later virtual feed
    const healthRes = await app.request('/api/health');
    expect(healthRes.status).toBe(200);
    const healthBody = (await healthRes.json()) as { feedCount: number };
    expect(healthBody.feedCount).toBe(0);

    // 5. Scheduler refresh is a no-op for read-later feed
    const refreshRes = await fetchFeedById(db, config, body1.feedId);
    expect(refreshRes.status).toBe('not_modified');
    expect(refreshRes.added).toBe(0);

    // 6. OPML export excludes internal://read-later
    const opmlRes = await app.request('/api/feeds/export-opml', {
      headers: { Authorization: 'Bearer secret-token' }
    });
    expect(opmlRes.status).toBe(200);
    const opmlText = await opmlRes.text();
    expect(opmlText).not.toContain(READ_LATER_FEED_URL);
  });

  it('falls back gracefully when URL extraction fails', async () => {
    mockFetchWithTransport.mockImplementation(async () => {
      return new Response('Forbidden', { status: 403 });
    });

    const { app } = createTestHarness();
    const res = await app.request('/api/entries/save-url', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({
        url: 'https://example.com/blocked-page',
        title: '自定义标题'
      })
    });
    expect(res.status).toBe(201);
    const data = (await res.json()) as {
      created: boolean;
      entry: { title: string; extraction_status: string; feed_html: string };
    };
    expect(data.created).toBe(true);
    expect(data.entry.title).toBe('自定义标题');
    expect(data.entry.extraction_status).toBe('failed');
    expect(data.entry.feed_html).toContain('打开原文链接');

    // Retry the same URL with use_proxy: true and verify proxy option + content upgrade + FTS sync
    mockFetchWithTransport.mockImplementationOnce(async (_url: unknown, opts: unknown) => {
      const useProxy = Boolean((opts as { useProxy?: boolean } | undefined)?.useProxy);
      expect(useProxy).toBe(true);
      const html = `
        <!doctype html>
        <html lang="zh-CN">
          <head><title>重试成功标题</title></head>
          <body><article><h1>代理重试正文</h1><p>通过海外中继成功抓取到完整文章内容，替换掉了原有的回退占位链接卡片。</p><p>这一段确保正文抽取长度达到阈值并通过校验。</p></article></body>
        </html>
      `;
      return new Response(html, {
        status: 200,
        headers: { 'content-type': 'text/html; charset=utf-8' }
      });
    });

    const retryRes = await app.request('/api/entries/save-url', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({
        url: 'https://example.com/blocked-page',
        use_proxy: true
      })
    });
    expect(retryRes.status).toBe(200);
    const retryData = (await retryRes.json()) as {
      created: boolean;
      entry: { id: number; extraction_status: string; feed_html: string };
    };
    expect(retryData.created).toBe(false);
    expect(retryData.entry.extraction_status).toBe('ok');
    expect(retryData.entry.feed_html).toContain('代理重试正文');

    const searchAfterRetry = await app.request(`/api/timeline?q=${encodeURIComponent('海外中继')}`, {
      headers: { Authorization: 'Bearer secret-token' }
    });
    expect(searchAfterRetry.status).toBe(200);
    const searchJson = (await searchAfterRetry.json()) as { items: Array<{ id: number }> };
    expect(searchJson.items.some((i) => i.id === retryData.entry.id)).toBe(true);
  });

  it('validates batch-state payloads strictly', async () => {
    const { app } = createTestHarness();

    const emptyIds = await app.request('/api/entries/batch-state', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ ids: [], read: true })
    });
    expect(emptyIds.status).toBe(400);

    const missingPatch = await app.request('/api/entries/batch-state', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ ids: [1, 2] })
    });
    expect(missingPatch.status).toBe(400);

    const invalidIds = await app.request('/api/entries/batch-state', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ ids: [-1, 0, 'bad'], read: true })
    });
    expect(invalidIds.status).toBe(400);
  });

  it('rejects non-http URLs for save-url', async () => {
    const { app } = createTestHarness();
    const res = await app.request('/api/entries/save-url', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ url: 'javascript:alert(1)' })
    });
    expect(res.status).toBe(400);
  });

  it('updates multiple entries via batch-state and protects read-later entries from purge', async () => {
    const { app, db } = createTestHarness();
    const now = Date.now();
    const oldTs = now - 120 * 86_400_000;

    const normalFeedId = Number(
      db.prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://n.example/rss', 'https://n.example/', '普通源', '默认', 0, ?)"
      ).run(now).lastInsertRowid
    );
    const readLaterFeedId = ensureReadLaterFeed(db);

    const e1 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, read, starred) VALUES (?, 'g1', 'https://n.example/1', 'Old Normal', 's', ?, ?, ?, 'h1', 0, 0)"
      ).run(normalFeedId, oldTs, now, now).lastInsertRowid
    );
    const e2 = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, read, starred) VALUES (?, 'g2', 'https://n.example/2', 'Recent Normal', 's', ?, ?, ?, 'h2', 0, 0)"
      ).run(normalFeedId, now, now, now).lastInsertRowid
    );
    const rl = Number(
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, read, starred) VALUES (?, 'rl1', 'https://example.com/saved', 'Old Read Later', 's', ?, ?, ?, 'h3', 0, 0)"
      ).run(readLaterFeedId, oldTs, now, now).lastInsertRowid
    );

    const batchRes = await app.request('/api/entries/batch-state', {
      method: 'POST',
      headers: AUTH_HEADERS,
      body: JSON.stringify({ ids: [e1, e2, e2], read: true, starred: false })
    });
    expect(batchRes.status).toBe(200);
    const batchData = (await batchRes.json()) as { updated: number; ids: number[] };
    expect(batchData.updated).toBe(2);
    expect(batchData.ids).toEqual([e1, e2]);

    const status = getRetentionStatus(db);
    expect(status.expirableEntries).toBe(1);

    const purge = purgeExpiredEntries(db, 90);
    expect(purge.deleted).toBe(1);

    const remainingIds = (db.prepare('SELECT id FROM entries ORDER BY id ASC').all() as Array<{ id: number }>).map(
      (r) => Number(r.id)
    );
    expect(remainingIds).toEqual([e2, rl]);
  });
});
