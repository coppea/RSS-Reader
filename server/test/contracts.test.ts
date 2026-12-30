import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase, syncEntryFts } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';

function createTestHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'contract-token',
    hmacSecret: 'hmac-contract-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  const headers = { Authorization: 'Bearer contract-token' };
  const jsonHeaders = {
    Authorization: 'Bearer contract-token',
    'Content-Type': 'application/json'
  };
  return { app, db, config, headers, jsonHeaders };
}

function seedSampleEntries(db: ReturnType<typeof openDatabase>) {
  const now = Date.now();
  const feedRes = db.prepare(
    "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://c.example/rss', 'https://c.example/', '契约测试源', '默认', 0, ?)"
  ).run(now);
  const feedId = Number(feedRes.lastInsertRowid);

  const items = [
    { guid: 'normal', title: '普通技术文章', text: '这是一篇普通正文，用于搜索边界测试。', ts: now - 2000 },
    { guid: 'special', title: '50% off_sale', text: 'Literal percent % and underscore _ test body.', ts: now - 1000 }
  ];

  const ids: number[] = [];
  for (const item of items) {
    const r = db.prepare(
      "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, ?, 'https://c.example/p', ?, ?, ?, ?, ?, 'h')"
    ).run(feedId, item.guid, item.title, item.text, item.ts, now, now);
    const id = Number(r.lastInsertRowid);
    db.prepare(
      'INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)'
    ).run(id, `<p>${item.text}</p>`, item.text, now);
    syncEntryFts(db, id, item.title, item.text);
    ids.push(id);
  }
  return { feedId, normalId: ids[0], specialId: ids[1] };
}

describe('api contract boundaries', () => {
  it('rejects unauthenticated requests on protected endpoints with 401', async () => {
    const { app } = createTestHarness();
    const checks: Array<[string, RequestInit?]> = [
      ['/api/sync'],
      ['/api/timeline'],
      ['/api/feeds'],
      ['/api/rules'],
      ['/api/ai/settings'],
      ['/api/entries/contents', { method: 'POST', body: '{}' }],
      ['/api/entries/batch-state', { method: 'POST', body: '{}' }],
      ['/api/entries/mark-all-read', { method: 'POST', body: '{}' }]
    ];
    for (const [path, init] of checks) {
      const res = await app.request(path, init);
      expect(res.status, `expected 401 for ${path}`).toBe(401);
    }
  });

  it('returns 400 on malformed JSON bodies', async () => {
    const { app, jsonHeaders } = createTestHarness();
    const paths = [
      '/api/feeds',
      '/api/rules',
      '/api/entries/contents',
      '/api/entries/batch-state'
    ];
    for (const path of paths) {
      const res = await app.request(path, {
        method: 'POST',
        headers: jsonHeaders,
        body: '{bad-json'
      });
      expect(res.status, `expected 400 for ${path}`).toBe(400);
    }
  });

  it('returns 400 for invalid ids and 404 for missing ids', async () => {
    const { app, headers, jsonHeaders } = createTestHarness();

    expect((await app.request('/api/entries/abc', { headers })).status).toBe(400);
    expect((await app.request('/api/entries/999999', { headers })).status).toBe(404);

    expect(
      (
        await app.request('/api/entries/abc/state', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ read: true })
        })
      ).status
    ).toBe(400);
    expect(
      (
        await app.request('/api/entries/999999/state', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ read: true })
        })
      ).status
    ).toBe(404);

    expect(
      (
        await app.request('/api/feeds/abc', {
          method: 'PATCH',
          headers: jsonHeaders,
          body: JSON.stringify({ title: 'x' })
        })
      ).status
    ).toBe(400);
    expect(
      (
        await app.request('/api/feeds/999999', {
          method: 'PATCH',
          headers: jsonHeaders,
          body: JSON.stringify({ title: 'x' })
        })
      ).status
    ).toBe(404);

    expect((await app.request('/api/rules/abc', { method: 'DELETE', headers })).status).toBe(400);
    expect((await app.request('/api/rules/999999', { method: 'DELETE', headers })).status).toBe(404);
  });

  it('escapes LIKE wildcards for short queries and handles FTS5 special characters safely', async () => {
    const { app, db, headers } = createTestHarness();
    seedSampleEntries(db);

    const pctRes = await app.request(`/api/timeline?q=${encodeURIComponent('%')}`, { headers });
    expect(pctRes.status).toBe(200);
    const pctBody = (await pctRes.json()) as { items: Array<{ title: string }> };
    expect(pctBody.items.map((i) => i.title)).toEqual(['50% off_sale']);

    const underRes = await app.request(`/api/timeline?q=${encodeURIComponent('_')}`, { headers });
    expect(underRes.status).toBe(200);
    const underBody = (await underRes.json()) as { items: Array<{ title: string }> };
    expect(underBody.items.map((i) => i.title)).toEqual(['50% off_sale']);

    const ftsQueries = ['"quoted"', 'foo*', '(bar)', 'a OR b', 'NOT test', '普通文章"*"'];
    for (const q of ftsQueries) {
      const res = await app.request(`/api/timeline?q=${encodeURIComponent(q)}`, { headers });
      expect(res.status, `expected 200 for FTS query ${q}`).toBe(200);
      const body = (await res.json()) as { items: unknown };
      expect(Array.isArray(body.items)).toBe(true);
    }
  });

  it('emits an SSE error frame when AI summary is requested without configured endpoint', async () => {
    const { app, db, jsonHeaders } = createTestHarness();
    const { normalId } = seedSampleEntries(db);

    const res = await app.request(`/api/entries/${normalId}/ai/summary`, {
      method: 'POST',
      headers: jsonHeaders,
      body: JSON.stringify({ sourceMode: 'feed', force: true })
    });
    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain('text/event-stream');
    const body = await res.text();
    expect(body).toContain('event: error');
  });

  it('compresses large JSON API responses with gzip and skips SSE compression', async () => {
    const { app, db, headers, jsonHeaders } = createTestHarness();
    const { feedId, normalId } = seedSampleEntries(db);

    // Add enough entries so /api/timeline exceeds the 1024-byte compression threshold
    const now = Date.now();
    for (let i = 0; i < 15; i++) {
      db.prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, read) VALUES (?, ?, 'https://c.example/p', ?, ?, ?, ?, ?, 'h', ?)"
      ).run(feedId, `bulk-${i}`, `批量压缩测试文章 ${i}`, '用于触发 gzip 压缩阈值的摘要文本内容。'.repeat(3), now - (i + 10) * 1000, now, now, i % 3 === 0 ? 1 : 0);
    }

    const tlRes = await app.request('/api/timeline?filter=all&limit=30', {
      headers: { ...headers, 'Accept-Encoding': 'gzip' }
    });
    expect(tlRes.status).toBe(200);
    expect(tlRes.headers.get('content-encoding')).toBe('gzip');
    expect(tlRes.headers.get('vary')).toContain('Accept-Encoding');

    // Verify GET /api/feeds LEFT JOIN aggregation matches exact total & unread counts
    const feedsRes = await app.request('/api/feeds', { headers });
    expect(feedsRes.status).toBe(200);
    const feeds = (await feedsRes.json()) as Array<{ id: number; total_count: number; unread_count: number }>;
    const target = feeds.find((f) => f.id === feedId)!;
    expect(target.total_count).toBe(17);
    expect(target.unread_count).toBe(12); // 2 initial + 10 unread bulk (i % 3 !== 0)

    // SSE responses must never be gzip-buffered
    const sseRes = await app.request(`/api/entries/${normalId}/ai/summary`, {
      method: 'POST',
      headers: { ...jsonHeaders, 'Accept-Encoding': 'gzip' },
      body: JSON.stringify({ sourceMode: 'feed', force: true })
    });
    expect(sseRes.headers.get('content-encoding')).toBeNull();
  });
});
