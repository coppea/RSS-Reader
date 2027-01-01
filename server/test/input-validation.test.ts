import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';

function createTestHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'input-token',
    hmacSecret: 'hmac-input-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  const jsonHeaders = {
    Authorization: 'Bearer input-token',
    'Content-Type': 'application/json'
  };
  const get = (path: string) => app.request(path, { headers: { Authorization: 'Bearer input-token' } });
  const post = (path: string, body: unknown) =>
    app.request(path, { method: 'POST', headers: jsonHeaders, body: JSON.stringify(body) });
  const patch = (path: string, body: unknown) =>
    app.request(path, { method: 'PATCH', headers: jsonHeaders, body: JSON.stringify(body) });
  const put = (path: string, body: unknown) =>
    app.request(path, { method: 'PUT', headers: jsonHeaders, body: JSON.stringify(body) });
  return { app, db, config, get, post, patch, put };
}

function seedFeed(db: ReturnType<typeof openDatabase>, title = '测试源') {
  const now = Date.now();
  const feedId = Number(
    db
      .prepare(
        "INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, next_fetch_at, created_at) VALUES (?, '', ?, '默认', 1800, 0, ?)"
      )
      .run(`https://feeds.example/${Math.random()}.xml`, title, now).lastInsertRowid
  );
  return feedId;
}

function seedEntry(db: ReturnType<typeof openDatabase>, feedId: number) {
  const now = Date.now();
  const entryId = Number(
    db
      .prepare(
        "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, ?, 'https://e.example/p', '标题', '摘要', ?, ?, ?, 'h')"
      )
      .run(feedId, `g-${Math.random()}`, now, now, now).lastInsertRowid
  );
  db.prepare('INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)').run(
    entryId,
    '<p></p>',
    '',
    now
  );
  return entryId;
}

describe('malformed input returns 4xx instead of 500', () => {
  it('timeline falls back to default limit when limit is not a number', async () => {
    const { get, db } = createTestHarness();
    const feedId = seedFeed(db);
    seedEntry(db, feedId);
    const res = await get('/api/timeline?limit=abc');
    expect(res.status).toBe(200);
    const body = (await res.json()) as { items: unknown[]; hasMore: boolean };
    expect(body.items).toHaveLength(1);
    expect(body.hasMore).toBe(false);
  });

  it('rejects null rule conditions and non-string rule fields', async () => {
    const { post, patch } = createTestHarness();
    const base = { name: '规则', scope: 'global', match: { mode: 'all', conditions: [] }, actions: {} };

    const nullCond = await post('/api/rules', {
      ...base,
      match: { mode: 'all', conditions: [null] }
    });
    expect(nullCond.status).toBe(400);

    const previewNullCond = await post('/api/rules/preview', {
      ...base,
      match: { mode: 'all', conditions: [null] }
    });
    expect(previewNullCond.status).toBe(400);

    const numberName = await post('/api/rules', { ...base, name: 123 });
    expect(numberName.status).toBe(400);

    const numberGroup = await post('/api/rules', { ...base, scope: 'group', group_name: 123 });
    expect(numberGroup.status).toBe(400);

    const numberFeedId = await post('/api/rules', { ...base, scope: 'feed', feed_id: 'abc' });
    expect(numberFeedId.status).toBe(400);

    const created = await post('/api/rules', { ...base, priority: 'abc' });
    expect(created.status).toBe(201);
    const createdBody = (await created.json()) as { rule: { id: number; priority: number } };
    expect(createdBody.rule.priority).toBe(100);

    const patchName = await patch(`/api/rules/${createdBody.rule.id}`, { name: 123 });
    expect(patchName.status).toBe(400);

    const patchGroup = await patch(`/api/rules/${createdBody.rule.id}`, {
      scope: 'group',
      group_name: 123
    });
    expect(patchGroup.status).toBe(400);

    const patchPriority = await patch(`/api/rules/${createdBody.rule.id}`, { priority: 'abc' });
    expect(patchPriority.status).toBe(200);
    const patchedBody = (await patchPriority.json()) as { rule: { priority: number } };
    expect(patchedBody.rule.priority).toBe(100);
  });

  it('rejects non-string feed fields without partial update', async () => {
    const { db, post, patch } = createTestHarness();
    const feedId = seedFeed(db, '原名称');

    const titleNumber = await patch(`/api/feeds/${feedId}`, { title: 123 });
    expect(titleNumber.status).toBe(400);

    const groupNumber = await patch(`/api/feeds/${feedId}`, { group_name: 123 });
    expect(groupNumber.status).toBe(400);

    const pollBad = await patch(`/api/feeds/${feedId}`, { poll_interval_sec: 'abc' });
    expect(pollBad.status).toBe(400);

    const partial = await patch(`/api/feeds/${feedId}`, { title: '新名称', group_name: 123 });
    expect(partial.status).toBe(400);
    const row = db.prepare('SELECT title, group_name FROM feeds WHERE id = ?').get(feedId) as {
      title: string;
      group_name: string;
    };
    expect(row.title).toBe('原名称');
    expect(row.group_name).toBe('默认');

    const ok = await patch(`/api/feeds/${feedId}`, { title: '  新名称  ' });
    expect(ok.status).toBe(200);

    const opmlBad = await post('/api/feeds/import-opml', { xml: 123 });
    expect(opmlBad.status).toBe(400);
  });

  it('accepts non-string AI setting fields without crashing', async () => {
    const { put, get } = createTestHarness();
    const res = await put('/api/ai/settings', {
      summaryApiKey: 123,
      translateApiKey: 123,
      targetLang: 123
    });
    expect(res.status).toBe(200);
    const body = await res.json();
    expect(body).toHaveProperty('targetLang');
    const after = await get('/api/ai/settings');
    expect(after.status).toBe(200);
  });

  it('does not mark all entries read when feedId is 0 or invalid', async () => {
    const { db, post } = createTestHarness();
    const feedId = seedFeed(db);
    const entryId = seedEntry(db, feedId);

    const zero = await post('/api/entries/mark-all-read', { feedId: 0 });
    expect(zero.status).toBe(400);
    const invalid = await post('/api/entries/mark-all-read', { feedId: 'abc' });
    expect(invalid.status).toBe(400);
    const badGroup = await post('/api/entries/mark-all-read', { group: 123 });
    expect(badGroup.status).toBe(400);

    const row = db.prepare('SELECT read FROM entries WHERE id = ?').get(entryId) as { read: number };
    expect(row.read).toBe(0);

    const byFeed = await post('/api/entries/mark-all-read', { feedId });
    expect(byFeed.status).toBe(200);
    const after = db.prepare('SELECT read FROM entries WHERE id = ?').get(entryId) as { read: number };
    expect(after.read).toBe(1);
  });

  it('handles malformed JSON bodies and non-string host/lang values', async () => {
    const { db, post, app } = createTestHarness();
    const feedId = seedFeed(db);
    const entryId = seedEntry(db, feedId);
    const jsonHeaders = {
      Authorization: 'Bearer input-token',
      'Content-Type': 'application/json'
    };

    const purgeNull = await app.request('/api/maintenance/purge', {
      method: 'POST',
      headers: jsonHeaders,
      body: 'null'
    });
    expect(purgeNull.status).toBe(200);

    const hostNumber = await post('/api/img-hosts/report', { host: 123 });
    expect(hostNumber.status).toBe(400);

    const summaryBadLang = await post(`/api/entries/${entryId}/ai/summary`, { lang: 123 });
    expect(summaryBadLang.status).toBe(400);

    const translateBadLang = await post(`/api/entries/${entryId}/ai/translate`, {
      lang: 123,
      blocks: []
    });
    expect(translateBadLang.status).toBe(200);
    const sse = await translateBadLang.text();
    expect(sse).toContain('skippedSameLang');
  });
});
