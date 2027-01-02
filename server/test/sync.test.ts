import { describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import type { BatchEntryContentsResponse, SyncResponse } from '../src/types.js';

function createHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'sync-token',
    hmacSecret: 'sync-hmac-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  const headers = { Authorization: 'Bearer sync-token' };
  const jsonHeaders = {
    Authorization: 'Bearer sync-token',
    'Content-Type': 'application/json'
  };
  return { app, db, headers, jsonHeaders };
}

function seedFeedAndEntries(
  db: ReturnType<typeof openDatabase>,
  ts: number,
  count: number
): { feedId: number; entryIds: number[] } {
  const feedRes = db.prepare(
    "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://sync.example/rss', 'https://sync.example/', '同步测试源', '技术', 0, ?)"
  ).run(ts);
  const feedId = Number(feedRes.lastInsertRowid);
  const entryIds: number[] = [];

  for (let i = 1; i <= count; i++) {
    const res = db.prepare(
      `INSERT INTO entries (
        feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash, media_meta_synced
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1)`
    ).run(
      feedId,
      `guid-${i}`,
      `https://sync.example/p/${i}`,
      `文章 ${i}`,
      `摘要 ${i}`,
      ts + i,
      ts,
      ts,
      `hash-${i}`
    );
    const id = Number(res.lastInsertRowid);
    db.prepare(
      'INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)'
    ).run(id, `<p>正文 ${i} <img src="https://assets.bohaishibei.com/${i}.webp"></p>`, `正文 ${i}`, ts);
    entryIds.push(id);
  }
  return { feedId, entryIds };
}

describe('incremental sync and batch entry contents', () => {
  it('paginates composite cursor (updated_at, id) without missing same-millisecond rows', async () => {
    const { app, db, headers } = createHarness();
    try {
      const sameTs = 1_700_000_000_000;
      const { entryIds } = seedFeedAndEntries(db, sameTs, 5);

      const page1 = await (
        await app.request('/api/sync?since_ts=0&since_id=0&limit=2', { headers })
      ).json() as SyncResponse;
      expect(page1.feeds).toHaveLength(1);
      expect(page1.entries.map((e) => e.id)).toEqual(entryIds.slice(0, 2));
      expect(page1.hasMore).toBe(true);
      expect(page1.nextSinceTs).toBe(sameTs);
      expect(page1.nextSinceId).toBe(entryIds[1]);
      expect(page1.unreadTotal).toBe(5);

      const page2 = await (
        await app.request(`/api/sync?since_ts=${page1.nextSinceTs}&since_id=${page1.nextSinceId}&limit=2`, { headers })
      ).json() as SyncResponse;
      expect(page2.entries.map((e) => e.id)).toEqual(entryIds.slice(2, 4));
      expect(page2.hasMore).toBe(true);

      const page3 = await (
        await app.request(`/api/sync?since_ts=${page2.nextSinceTs}&since_id=${page2.nextSinceId}&limit=2`, { headers })
      ).json() as SyncResponse;
      expect(page3.entries.map((e) => e.id)).toEqual([entryIds[4]]);
      expect(page3.hasMore).toBe(false);

      // No more updates after reaching end cursor
      const page4 = await (
        await app.request(`/api/sync?since_ts=${page3.nextSinceTs}&since_id=${page3.nextSinceId}&limit=10`, { headers })
      ).json() as SyncResponse;
      expect(page4.entries).toHaveLength(0);
      expect(page4.hasMore).toBe(false);
      expect(page4.nextSinceTs).toBe(page3.nextSinceTs);
      expect(page4.nextSinceId).toBe(page3.nextSinceId);
    } finally {
      db.close();
    }
  });

  it('emits delta entries after state updates and rule replay', async () => {
    const { app, db, headers, jsonHeaders } = createHarness();
    try {
      const baseTs = 1_700_000_000_000;
      const { entryIds } = seedFeedAndEntries(db, baseTs, 3);

      const initial = await (
        await app.request('/api/sync?since_ts=0&since_id=0&limit=300', { headers })
      ).json() as SyncResponse;
      expect(initial.entries).toHaveLength(3);

      // Single entry state change
      const stateRes = await app.request(`/api/entries/${entryIds[0]}/state`, {
        method: 'POST',
        headers: jsonHeaders,
        body: JSON.stringify({ read: true, starred: true })
      });
      expect(stateRes.status).toBe(200);

      const delta1 = await (
        await app.request(`/api/sync?since_ts=${initial.nextSinceTs}&since_id=${initial.nextSinceId}`, { headers })
      ).json() as SyncResponse;
      expect(delta1.entries.map((e) => e.id)).toEqual([entryIds[0]]);
      expect(delta1.entries[0].read).toBe(true);
      expect(delta1.entries[0].starred).toBe(true);
      expect(delta1.unreadTotal).toBe(2);

      // Create & replay a rule matching entry #2
      const ruleRes = await app.request('/api/rules', {
        method: 'POST',
        headers: jsonHeaders,
        body: JSON.stringify({
          name: '折叠文章2',
          scope: 'global',
          match: { mode: 'all', conditions: [{ field: 'title', op: 'equals', value: '文章 2' }] },
          actions: { collapse: true },
          replayAfter: true
        })
      });
      expect(ruleRes.status).toBe(201);

      const delta2 = await (
        await app.request(`/api/sync?since_ts=${delta1.nextSinceTs}&since_id=${delta1.nextSinceId}`, { headers })
      ).json() as SyncResponse;
      expect(delta2.entries.map((e) => e.id)).toEqual([entryIds[1]]);
      expect(delta2.entries[0].rule_state).toBe('collapsed');
    } finally {
      db.close();
    }
  });

  it('validates /api/sync query params and rejects invalid values with 400', async () => {
    const { app, db, headers } = createHarness();
    try {
      expect((await app.request('/api/sync?since_ts=-1', { headers })).status).toBe(400);
      expect((await app.request('/api/sync?since_id=abc', { headers })).status).toBe(400);
      expect((await app.request('/api/sync?limit=0', { headers })).status).toBe(400);
      expect((await app.request('/api/sync?limit=301', { headers })).status).toBe(400);
    } finally {
      db.close();
    }
  });

  it('omits feeds list when include_feeds=0 while preserving entries and cursor', async () => {
    const { app, db, headers } = createHarness();
    try {
      const ts = 1_700_000_000_000;
      const { entryIds } = seedFeedAndEntries(db, ts, 2);

      const res = await (
        await app.request('/api/sync?since_ts=0&since_id=0&limit=10&include_feeds=0', { headers })
      ).json() as SyncResponse;
      expect(res.feeds).toEqual([]);
      expect(res.entries.map((e) => e.id)).toEqual(entryIds);
      expect(res.nextSinceTs).toBe(ts);
      expect(res.nextSinceId).toBe(entryIds[1]);
      expect(res.unreadTotal).toBe(2);
    } finally {
      db.close();
    }
  });

  it('batches entry contents, reports missingIds, signs image URLs, and enforces limits', async () => {
    const { app, db, jsonHeaders } = createHarness();
    try {
      const { entryIds } = seedFeedAndEntries(db, 1_700_000_000_000, 3);

      const res = await app.request('/api/entries/contents', {
        method: 'POST',
        headers: jsonHeaders,
        body: JSON.stringify({ ids: [entryIds[2], 999999, entryIds[0], entryIds[2]] })
      });
      expect(res.status).toBe(200);
      const body = (await res.json()) as BatchEntryContentsResponse;
      expect(body.items.map((i) => i.id)).toEqual([entryIds[2], entryIds[0]]);
      expect(body.missingIds).toEqual([999999]);
      expect(body.items[0].feed_html).toContain('/img?u=');

      // Validation errors
      expect(
        (await app.request('/api/entries/contents', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ ids: [] })
        })).status
      ).toBe(400);

      expect(
        (await app.request('/api/entries/contents', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ ids: ['1'] })
        })).status
      ).toBe(400);

      expect(
        (await app.request('/api/entries/contents', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ ids: [0] })
        })).status
      ).toBe(400);

      const tooMany = Array.from({ length: 31 }, (_, i) => i + 1);
      expect(
        (await app.request('/api/entries/contents', {
          method: 'POST',
          headers: jsonHeaders,
          body: JSON.stringify({ ids: tooMany })
        })).status
      ).toBe(400);
    } finally {
      db.close();
    }
  });
});
