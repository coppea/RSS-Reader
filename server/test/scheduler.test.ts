import { afterEach, describe, expect, it, vi } from 'vitest';
import { openDatabase } from '../src/db.js';
import { loadConfig } from '../src/config.js';
import {
  FeedScheduler,
  computeBackoffSec,
  computeNextFetchAt,
  fetchFeedById
} from '../src/scheduler.js';

const { fetchWithTransportMock } = vi.hoisted(() => ({ fetchWithTransportMock: vi.fn() }));

vi.mock('../src/net.js', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/net.js')>();
  return {
    ...actual,
    fetchWithTransport: fetchWithTransportMock
  };
});

const RSS_XML = `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"><channel>
  <title>Mock Feed</title>
  <link>https://mock.example/</link>
  <item>
    <guid>mock-item-1</guid>
    <title>Mock Entry</title>
    <link>https://mock.example/post/1</link>
    <description><![CDATA[<p>Hello world</p>]]></description>
  </item>
</channel></rss>`;

function insertFeed(db: ReturnType<typeof openDatabase>, url: string, pollIntervalSec = 1800): number {
  const res = db
    .prepare(
      `INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, next_fetch_at, created_at)
       VALUES (?, ?, 'Mock', '默认', ?, 0, ?)`
    )
    .run(url, 'https://mock.example/', pollIntervalSec, Date.now());
  return Number(res.lastInsertRowid);
}

function readFeedState(db: ReturnType<typeof openDatabase>, feedId: number) {
  return db
    .prepare('SELECT next_fetch_at, last_error, consecutive_failures, last_fetched_at FROM feeds WHERE id = ?')
    .get(feedId) as {
    next_fetch_at: number;
    last_error: string | null;
    consecutive_failures: number;
    last_fetched_at: number | null;
  };
}

afterEach(() => {
  fetchWithTransportMock.mockReset();
});

describe('scheduler backoff', () => {
  it('retries the first failure after five minutes then backs off exponentially to 24h', () => {
    expect(computeBackoffSec(1800, 1)).toBe(300);
    expect(computeBackoffSec(1800, 2)).toBe(1800);
    expect(computeBackoffSec(1800, 3)).toBe(3600);
    expect(computeBackoffSec(1800, 4)).toBe(7200);
    expect(computeBackoffSec(1800, 5)).toBe(14400);
    expect(computeBackoffSec(1800, 6)).toBe(28800);
    expect(computeBackoffSec(1800, 7)).toBe(57600);
    expect(computeBackoffSec(1800, 8)).toBe(86400);
    expect(computeBackoffSec(1800, 30)).toBe(86400);
  });

  it('keeps short poll intervals at the 300s floor', () => {
    expect(computeBackoffSec(300, 1)).toBe(300);
    expect(computeBackoffSec(300, 2)).toBe(300);
    expect(computeBackoffSec(300, 3)).toBe(600);
    expect(computeBackoffSec(600, 2)).toBe(600);
    expect(computeBackoffSec(600, 3)).toBe(1200);
  });
});

describe('scheduler next_fetch_at jitter', () => {
  const now = 1_700_000_000_000;

  it('adds at most min(300s, 20% of interval) jitter', () => {
    expect(computeNextFetchAt(now, 1800, () => 0)).toBe(now + 1_800_000);
    expect(computeNextFetchAt(now, 1800, () => 0.5)).toBe(now + 1_800_000 + 150_000);
    expect(computeNextFetchAt(now, 1800, () => 1)).toBe(now + 1_800_000 + 300_000);
    expect(computeNextFetchAt(now, 300, () => 1)).toBe(now + 300_000 + 60_000);
  });

  it('spreads feeds that share the same refresh moment', () => {
    const values = [0, 0.2, 0.4, 0.6, 0.8].map((r) => computeNextFetchAt(now, 1800, () => r));
    expect(new Set(values).size).toBe(5);
    expect(Math.max(...values) - Math.min(...values)).toBe(240_000);
  });
});

describe('fetchFeedById single-flight and scheduling', () => {
  it('dedupes concurrent refreshes of the same feed and records jittered next_fetch_at', async () => {
    const db = openDatabase(':memory:');
    const config = loadConfig({ dbPath: ':memory:', appToken: 't', hmacSecret: 'h' });
    const feedId = insertFeed(db, 'https://mock.example/feed.xml');
    let calls = 0;
    fetchWithTransportMock.mockImplementation(async () => {
      calls += 1;
      await new Promise((resolve) => setTimeout(resolve, 25));
      return new Response(RSS_XML, {
        status: 200,
        headers: { 'Content-Type': 'application/rss+xml; charset=utf-8' }
      });
    });

    const before = Date.now();
    const [first, second] = await Promise.all([
      fetchFeedById(db, config, feedId),
      fetchFeedById(db, config, feedId)
    ]);
    const after = Date.now();

    expect(calls).toBe(1);
    expect(second).toBe(first);
    expect(first.status).toBe('ok');

    const row = readFeedState(db, feedId);
    expect(row.consecutive_failures).toBe(0);
    expect(row.last_error).toBeNull();
    expect(row.next_fetch_at).toBeGreaterThanOrEqual(before + 1_800_000);
    expect(row.next_fetch_at).toBeLessThanOrEqual(after + 1_800_000 + 300_000);
    db.close();
  });

  it('records a failure and schedules the first retry after about five minutes', async () => {
    const db = openDatabase(':memory:');
    const config = loadConfig({ dbPath: ':memory:', appToken: 't', hmacSecret: 'h' });
    const feedId = insertFeed(db, 'https://timeout.example/feed.xml');
    fetchWithTransportMock.mockRejectedValue(Object.assign(new Error('connect ETIMEDOUT'), { code: 'ETIMEDOUT' }));

    const before = Date.now();
    const res = await fetchFeedById(db, config, feedId);
    const after = Date.now();

    expect(res.status).toBe('error');
    expect(res.error).toContain('连接超时');

    const row = readFeedState(db, feedId);
    expect(row.consecutive_failures).toBe(1);
    expect(row.last_error).toContain('连接超时');
    expect(row.next_fetch_at).toBeGreaterThanOrEqual(before + 300_000);
    expect(row.next_fetch_at).toBeLessThanOrEqual(after + 300_000 + 60_000);
    db.close();
  });

  it('shares one in-flight refresh-all run across concurrent callers', async () => {
    const db = openDatabase(':memory:');
    const config = loadConfig({ dbPath: ':memory:', appToken: 't', hmacSecret: 'h' });
    insertFeed(db, 'https://mock.example/a.xml');
    insertFeed(db, 'https://mock.example/b.xml');
    fetchWithTransportMock.mockImplementation(async () => {
      await new Promise((resolve) => setTimeout(resolve, 25));
      return new Response(RSS_XML, {
        status: 200,
        headers: { 'Content-Type': 'application/rss+xml; charset=utf-8' }
      });
    });
    const scheduler = new FeedScheduler(db, config);

    const [first, second] = await Promise.all([scheduler.refreshAll(), scheduler.refreshAll()]);

    expect(fetchWithTransportMock).toHaveBeenCalledTimes(2);
    expect(second).toBe(first);
    expect(first.every((r) => r.status === 'ok')).toBe(true);
    db.close();
  });
});
