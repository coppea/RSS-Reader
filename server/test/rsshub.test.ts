import { afterEach, describe, expect, it, vi } from 'vitest';
import { openDatabase } from '../src/db.js';
import { loadConfig } from '../src/config.js';
import { createApp } from '../src/app.js';
import { FeedScheduler, fetchFeedById } from '../src/scheduler.js';
import {
  RSSHUB_SEED_INSTANCES,
  buildRsshubInstanceUrl,
  computeRsshubCooldownSec,
  markRsshubInstanceFailure,
  normalizeRsshubUrl,
  orderRsshubCandidates,
  parseRsshubUrl
} from '../src/rsshub.js';

const { fetchWithTransportMock } = vi.hoisted(() => ({ fetchWithTransportMock: vi.fn() }));

vi.mock('../src/net.js', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/net.js')>();
  return {
    ...actual,
    fetchWithTransport: fetchWithTransportMock
  };
});

type Db = ReturnType<typeof openDatabase>;

function makeFeedXml(title = 'Mock RSSHub Feed'): string {
  return `<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0"><channel>
  <title>${title}</title>
  <link>https://mock.example/</link>
  <item>
    <guid>rsshub-item-1</guid>
    <title>Mock Entry</title>
    <link>https://mock.example/post/1</link>
    <description><![CDATA[<p>Hello from RSSHub</p>]]></description>
  </item>
</channel></rss>`;
}

function rssResponse(title = 'Mock RSSHub Feed', etag = '"etag-1"'): Response {
  return new Response(makeFeedXml(title), {
    status: 200,
    headers: {
      'Content-Type': 'application/rss+xml; charset=utf-8',
      ETag: etag
    }
  });
}

/** 只保留给定的几个实例参与调度，避免内置 22 个种子干扰断言 */
function setPool(db: Db, entries: Array<{ url: string; weight?: number }>): void {
  db.prepare('UPDATE rsshub_instances SET enabled = 0').run();
  db.exec('DELETE FROM rsshub_instance_health');
  const upsert = db.prepare(`
    INSERT INTO rsshub_instances (base_url, region, weight, enabled, source)
    VALUES (?, '', ?, 1, 'test')
    ON CONFLICT(base_url) DO UPDATE SET enabled = 1, weight = excluded.weight
  `);
  for (const e of entries) {
    upsert.run(e.url, e.weight ?? 1);
  }
}

function insertFeed(db: Db, url: string, title = 'Mock'): number {
  const res = db
    .prepare(
      `INSERT INTO feeds (url, site_url, title, group_name, poll_interval_sec, next_fetch_at, created_at)
       VALUES (?, '', ?, '默认', 1800, 0, ?)`
    )
    .run(url, title, Date.now());
  return Number(res.lastInsertRowid);
}

function readHealth(db: Db, baseUrl: string, transport = 'direct') {
  return db
    .prepare(
      'SELECT consecutive_failures, cooldown_until, last_success_at, last_error FROM rsshub_instance_health WHERE base_url = ? AND transport = ?'
    )
    .get(baseUrl, transport) as
    | { consecutive_failures: number; cooldown_until: number; last_success_at: number | null; last_error: string | null }
    | undefined;
}

afterEach(() => {
  fetchWithTransportMock.mockReset();
});

describe('rsshub protocol parsing', () => {
  it('parses rsshub:// routes, slashes, query strings, and rejects garbage', () => {
    expect(parseRsshubUrl('rsshub://github/issue/123')).toEqual({ route: '/github/issue/123' });
    expect(parseRsshubUrl('rsshub:///github/issue/123')).toEqual({ route: '/github/issue/123' });
    expect(parseRsshubUrl('rsshub://github/issue/123?limit=5&filter=fulltext')).toEqual({
      route: '/github/issue/123?limit=5&filter=fulltext'
    });
    expect(parseRsshubUrl('  RSSHUB://github/trending/daily#top  ')).toEqual({
      route: '/github/trending/daily'
    });
    expect(parseRsshubUrl('https://example.com/feed.xml')).toBeNull();
    expect(parseRsshubUrl('rsshub://')).toBeNull();
    expect(parseRsshubUrl('rsshub:///')).toBeNull();
    expect(parseRsshubUrl('rsshub://github/issue/1 with space')).toBeNull();
    expect(parseRsshubUrl('rsshub://github\\issue')).toBeNull();
  });

  it('normalizes to a canonical storable url', () => {
    expect(normalizeRsshubUrl(' rsshub:///github/issue/123#frag ')).toBe('rsshub://github/issue/123');
    expect(normalizeRsshubUrl('rsshub://github/issue/123?limit=5')).toBe('rsshub://github/issue/123?limit=5');
    expect(normalizeRsshubUrl('https://example.com/feed')).toBeNull();
  });

  it('builds instance urls including path-prefixed instances and blocks origin escapes', () => {
    expect(buildRsshubInstanceUrl('https://hub.example/', '/github/issue/1')).toBe(
      'https://hub.example/github/issue/1'
    );
    expect(buildRsshubInstanceUrl('https://rss.littlebaby.life/rsshub', '/github/issue/1')).toBe(
      'https://rss.littlebaby.life/rsshub/github/issue/1'
    );
    expect(() => buildRsshubInstanceUrl('https://hub.example', '/\\evil.example/x')).toThrow();
    expect(() => buildRsshubInstanceUrl('https://hub.example', 'github/issue/1')).toThrow();
  });
});

describe('rsshub instance pool', () => {
  it('ships 22 builtin seed instances with https urls and no trailing slash', () => {
    expect(RSSHUB_SEED_INSTANCES.length).toBe(22);
    const seen = new Set<string>();
    for (const inst of RSSHUB_SEED_INSTANCES) {
      expect(inst.baseUrl.startsWith('https://')).toBe(true);
      expect(inst.baseUrl.endsWith('/')).toBe(false);
      expect(seen.has(inst.baseUrl)).toBe(false);
      seen.add(inst.baseUrl);
    }
    const db = openDatabase(':memory:');
    const row = db.prepare('SELECT COUNT(*) AS c FROM rsshub_instances').get() as { c: number };
    expect(row.c).toBe(22);
    db.close();
  });

  it('computes exponential cooldown capped at 6 hours', () => {
    expect(computeRsshubCooldownSec(1)).toBe(300);
    expect(computeRsshubCooldownSec(2)).toBe(600);
    expect(computeRsshubCooldownSec(3)).toBe(1200);
    expect(computeRsshubCooldownSec(8)).toBe(21600);
    expect(computeRsshubCooldownSec(50)).toBe(21600);
  });

  it('orders candidates: sticky first, then weight desc, cooling last, transport isolated', () => {
    const db = openDatabase(':memory:');
    setPool(db, [
      { url: 'https://a.example', weight: 1 },
      { url: 'https://b.example', weight: 2 },
      { url: 'https://c.example', weight: 3 }
    ]);
    const now = 1_700_000_000_000;
    const rand = () => 0.5;

    let order = orderRsshubCandidates(db, { now, transport: 'direct', limit: 3, rand });
    expect(order.map((r) => r.base_url)).toEqual(['https://c.example', 'https://b.example', 'https://a.example']);

    order = orderRsshubCandidates(db, {
      now,
      transport: 'direct',
      stickyBase: 'https://a.example',
      limit: 3,
      rand
    });
    expect(order.map((r) => r.base_url)).toEqual(['https://a.example', 'https://c.example', 'https://b.example']);

    // c 直接抓取失败进入冷却 -> 掉到队尾
    markRsshubInstanceFailure(db, 'https://c.example', 'direct', now, 'HTTP 503');
    order = orderRsshubCandidates(db, { now: now + 1_000, transport: 'direct', limit: 3, rand });
    expect(order.map((r) => r.base_url)).toEqual(['https://b.example', 'https://a.example', 'https://c.example']);

    // 代理出口的健康状态独立：b 只在代理通道失败过，不影响直连排序
    markRsshubInstanceFailure(db, 'https://b.example', 'proxy', now + 1_000, 'HTTP 503');
    const direct = orderRsshubCandidates(db, { now: now + 2_000, transport: 'direct', limit: 3, rand });
    expect(direct.map((r) => r.base_url)).toEqual(['https://b.example', 'https://a.example', 'https://c.example']);
    // 代理通道里只有 b 被冷却，所以健康的 c（权重最高）排第一、b 掉到队尾；直连通道不受影响
    const proxy = orderRsshubCandidates(db, { now: now + 2_000, transport: 'proxy', limit: 3, rand });
    expect(proxy.map((r) => r.base_url)).toEqual(['https://c.example', 'https://a.example', 'https://b.example']);
    db.close();
  });

  it('excludes disabled instances', () => {
    const db = openDatabase(':memory:');
    setPool(db, [{ url: 'https://a.example' }, { url: 'https://b.example' }]);
    db.prepare("UPDATE rsshub_instances SET enabled = 0 WHERE base_url = 'https://a.example'").run();
    const order = orderRsshubCandidates(db, {
      now: Date.now(),
      transport: 'direct',
      limit: 5,
      rand: () => 0.5
    });
    expect(order.map((r) => r.base_url)).toEqual(['https://b.example']);
    db.close();
  });
});

describe('rsshub feed fetching', () => {
  function setup() {
    const db = openDatabase(':memory:');
    const config = loadConfig({ dbPath: ':memory:', appToken: 't', hmacSecret: 'h' });
    return { db, config };
  }

  it('fails over to the next instance, records health, and stores last_instance', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');

    fetchWithTransportMock.mockImplementation(async (url: string) => {
      if (url.startsWith('https://hub1.example')) {
        throw Object.assign(new Error('connect ECONNREFUSED'), { code: 'ECONNREFUSED' });
      }
      return rssResponse('来自 hub2 的订阅');
    });

    const res = await fetchFeedById(db, config, feedId);
    expect(res.status).toBe('ok');
    expect(res.added).toBe(1);
    expect(fetchWithTransportMock.mock.calls.map((c) => c[0])).toEqual([
      'https://hub1.example/github/issue/mock',
      'https://hub2.example/github/issue/mock'
    ]);

    const feed = db.prepare('SELECT last_instance FROM feeds WHERE id = ?').get(feedId) as {
      last_instance: string | null;
    };
    expect(feed.last_instance).toBe('https://hub2.example');

    const h1 = readHealth(db, 'https://hub1.example');
    expect(h1?.consecutive_failures).toBe(1);
    expect(h1?.cooldown_until).toBeGreaterThan(Date.now());
    const h2 = readHealth(db, 'https://hub2.example');
    expect(h2?.consecutive_failures).toBe(0);
    expect(h2?.last_success_at).toBeGreaterThan(0);
    db.close();
  });

  it('sends conditional headers only to the sticky instance and swaps when it 404s', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');
    db.prepare(
      "UPDATE feeds SET last_instance = 'https://hub1.example', etag = '\"old\"', last_modified = 'Mon, 01 Jan 2024 00:00:00 GMT' WHERE id = ?"
    ).run(feedId);

    fetchWithTransportMock.mockImplementation(async (url: string) => {
      if (url.startsWith('https://hub1.example')) {
        return new Response('not found', { status: 404 });
      }
      return rssResponse('hub2 ok');
    });

    const res = await fetchFeedById(db, config, feedId);
    expect(res.status).toBe('ok');

    const calls = fetchWithTransportMock.mock.calls;
    expect(calls.length).toBe(2);
    expect(calls[0][0]).toBe('https://hub1.example/github/issue/mock');
    expect(calls[0][1].headers['If-None-Match']).toBe('"old"');
    expect(calls[1][0]).toBe('https://hub2.example/github/issue/mock');
    expect(calls[1][1].headers['If-None-Match']).toBeUndefined();
    expect(calls[1][1].headers['If-Modified-Since']).toBeUndefined();

    // 404 属于路由问题，不冷却实例
    const h1 = readHealth(db, 'https://hub1.example');
    expect(h1?.consecutive_failures ?? 0).toBe(0);
    const feed = db.prepare('SELECT last_instance, etag FROM feeds WHERE id = ?').get(feedId) as {
      last_instance: string;
      etag: string | null;
    };
    expect(feed.last_instance).toBe('https://hub2.example');
    expect(feed.etag).toBe('"etag-1"');
    db.close();
  });

  it('keeps sticky instance first and treats 304 as not_modified', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');
    db.prepare(
      "UPDATE feeds SET last_instance = 'https://hub2.example', etag = '\"old\"' WHERE id = ?"
    ).run(feedId);

    fetchWithTransportMock.mockImplementation(async () => new Response(null, { status: 304 }));

    const res = await fetchFeedById(db, config, feedId);
    expect(res.status).toBe('not_modified');
    expect(fetchWithTransportMock).toHaveBeenCalledTimes(1);
    expect(fetchWithTransportMock.mock.calls[0][0]).toBe('https://hub2.example/github/issue/mock');
    expect(fetchWithTransportMock.mock.calls[0][1].headers['If-None-Match']).toBe('"old"');
    const h2 = readHealth(db, 'https://hub2.example');
    expect(h2?.last_success_at).toBeGreaterThan(0);
    db.close();
  });

  it('cools an instance that returns 200 html instead of a feed', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');

    fetchWithTransportMock.mockImplementation(async (url: string) => {
      if (url.startsWith('https://hub1.example')) {
        return new Response('<html><body>Just a moment...</body></html>', {
          status: 200,
          headers: { 'Content-Type': 'text/html' }
        });
      }
      return rssResponse('hub2 ok');
    });

    const res = await fetchFeedById(db, config, feedId);
    expect(res.status).toBe('ok');
    const h1 = readHealth(db, 'https://hub1.example');
    expect(h1?.consecutive_failures).toBe(1);
    expect(h1?.cooldown_until).toBeGreaterThan(Date.now());
    const feed = db.prepare('SELECT last_instance FROM feeds WHERE id = ?').get(feedId) as {
      last_instance: string;
    };
    expect(feed.last_instance).toBe('https://hub2.example');
    db.close();
  });

  it('reports an aggregated error and backs off the feed when every instance fails', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');

    fetchWithTransportMock.mockImplementation(async (url: string) => {
      if (url.startsWith('https://hub1.example')) {
        return new Response('busy', { status: 503 });
      }
      throw Object.assign(new Error('connect ETIMEDOUT'), { code: 'ETIMEDOUT' });
    });

    const res = await fetchFeedById(db, config, feedId);
    expect(res.status).toBe('error');
    expect(res.error).toContain('RSSHub 实例均失败');
    expect(res.error).toContain('hub1.example(HTTP 503)');
    expect(res.error).toContain('hub2.example');

    const feed = db.prepare(
      'SELECT consecutive_failures, next_fetch_at, last_error FROM feeds WHERE id = ?'
    ).get(feedId) as { consecutive_failures: number; next_fetch_at: number; last_error: string };
    expect(feed.consecutive_failures).toBe(1);
    expect(feed.last_error).toContain('RSSHub 实例均失败');
    expect(feed.next_fetch_at).toBeGreaterThan(Date.now() + 250_000);
    expect(readHealth(db, 'https://hub1.example')?.cooldown_until).toBeGreaterThan(Date.now());
    expect(readHealth(db, 'https://hub2.example')?.cooldown_until).toBeGreaterThan(Date.now());
    db.close();
  });

  it('skips cooling instances in favour of healthy ones on the next fetch', async () => {
    const { db, config } = setup();
    setPool(db, [{ url: 'https://hub1.example', weight: 2 }, { url: 'https://hub2.example', weight: 1 }]);
    const feedId = insertFeed(db, 'rsshub://github/issue/mock');

    fetchWithTransportMock.mockImplementation(async (url: string) => {
      if (url.startsWith('https://hub1.example')) return new Response('busy', { status: 503 });
      return rssResponse('hub2 ok');
    });
    await fetchFeedById(db, config, feedId);

    // 失效实例进入冷却后，第二次抓取应从 hub2 开始，不再先撞 hub1
    fetchWithTransportMock.mockClear();
    fetchWithTransportMock.mockImplementation(async () => new Response('busy', { status: 503 }));
    await fetchFeedById(db, config, feedId);
    const urls = fetchWithTransportMock.mock.calls.map((c) => c[0] as string);
    expect(urls[0]).toBe('https://hub2.example/github/issue/mock');
    db.close();
  });
});

describe('POST /api/feeds with rsshub:// urls', () => {
  function createHarness() {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'token', hmacSecret: 'hmac' });
    const db = openDatabase(':memory:');
    const scheduler = new FeedScheduler(db, config);
    const app = createApp(db, config, scheduler);
    return { db, config, app };
  }

  it('accepts, normalizes, fetches through the pool, and returns the created feed', async () => {
    const { db, app } = createHarness();
    setPool(db, [{ url: 'https://hub1.example' }]);
    fetchWithTransportMock.mockImplementation(async () => rssResponse('RSSHub Mock'));

    const res = await app.request('/api/feeds', {
      method: 'POST',
      headers: { Authorization: 'Bearer token', 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: 'rsshub:///github/issue/mock' })
    });
    expect(res.status).toBe(201);
    const body = (await res.json()) as { feed: { url: string; title: string }; refresh: { status: string } };
    expect(body.feed.url).toBe('rsshub://github/issue/mock');
    expect(body.feed.title).toBe('RSSHub Mock');
    expect(body.refresh.status).toBe('ok');
    expect(fetchWithTransportMock.mock.calls[0][0]).toBe('https://hub1.example/github/issue/mock');
    db.close();
  });

  it('rejects empty rsshub routes and non-http schemes with 400', async () => {
    const { db, app } = createHarness();
    for (const url of ['rsshub://', 'rsshub:///', 'ftp://example.com/feed.xml', '']) {
      const res = await app.request('/api/feeds', {
        method: 'POST',
        headers: { Authorization: 'Bearer token', 'Content-Type': 'application/json' },
        body: JSON.stringify({ url })
      });
      expect(res.status, url).toBe(400);
    }
    db.close();
  });
});
