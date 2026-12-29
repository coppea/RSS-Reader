import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { openDatabase, syncEntryFts } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';

vi.mock('../src/net.js', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/net.js')>();
  return {
    ...actual,
    fetchWithTransport: vi.fn(async (url: string) => {
      const xml = `<?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0"><channel>
          <title>Mock Feed</title>
          <link>https://mock.example/</link>
          <item>
            <guid>mock-item-1</guid>
            <title>Mock Entry Title</title>
            <link>${url.replace(/\/feed.*$/, '')}/post/1</link>
            <description><![CDATA[<p>Hello world <img src="https://cdn.hotlink.example/pic.jpg"></p>]]></description>
          </item>
        </channel></rss>`;
      return new Response(xml, {
        status: 200,
        headers: { 'Content-Type': 'application/rss+xml; charset=utf-8' }
      });
    })
  };
});

function createHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'secret-token',
    hmacSecret: 'hmac-test-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  const headers = {
    Authorization: 'Bearer secret-token',
    'Content-Type': 'application/json'
  };
  return { app, db, config, headers };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('full feature API integration', () => {
  it('handles session lifecycle: GET, invalid POST, valid POST, DELETE', async () => {
    const { app } = createHarness();

    const unauth = await (await app.request('/api/session')).json() as { authenticated: boolean };
    expect(unauth.authenticated).toBe(false);

    const badLogin = await app.request('/api/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: 'wrong-token' })
    });
    expect(badLogin.status).toBe(401);

    const okLogin = await app.request('/api/session', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token: 'secret-token' })
    });
    expect(okLogin.status).toBe(200);
    const cookie = okLogin.headers.get('set-cookie')?.split(';')[0] ?? '';
    expect(cookie).toContain('rss_session=');

    const authed = await (await app.request('/api/session', { headers: { Cookie: cookie } })).json() as {
      authenticated: boolean;
    };
    expect(authed.authenticated).toBe(true);

    const logout = await app.request('/api/session', { method: 'DELETE' });
    expect(logout.status).toBe(200);
    expect(logout.headers.get('set-cookie')).toContain('Max-Age=0');
  });

  it('supports feed CRUD, validation, duplicate check, and FTS cleanup on delete', async () => {
    const { app, db, headers } = createHarness();

    const badUrl = await app.request('/api/feeds', {
      method: 'POST',
      headers,
      body: JSON.stringify({ url: 'ftp://invalid.example/rss' })
    });
    expect(badUrl.status).toBe(400);

    const createdRes = await app.request('/api/feeds', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        url: 'https://mock.example/feed.xml',
        title: '自定义备注',
        group_name: '科技',
        use_proxy: true,
        fetch_fulltext_on_ingest: true
      })
    });
    expect(createdRes.status).toBe(201);
    const created = await createdRes.json() as {
      feed: { id: number; title: string; group_name: string; use_proxy: boolean; fetch_fulltext_on_ingest: boolean };
      refresh: { status: string; added: number };
    };
    expect(created.feed.title).toBe('自定义备注');
    expect(created.feed.group_name).toBe('科技');
    expect(created.feed.use_proxy).toBe(true);
    expect(created.feed.fetch_fulltext_on_ingest).toBe(true);
    expect(created.refresh.added).toBe(1);

    const dup = await app.request('/api/feeds', {
      method: 'POST',
      headers,
      body: JSON.stringify({ url: 'https://mock.example/feed.xml' })
    });
    expect(dup.status).toBe(409);

    const feedId = created.feed.id;
    const emptyTitle = await app.request(`/api/feeds/${feedId}`, {
      method: 'PATCH',
      headers,
      body: JSON.stringify({ title: '   ' })
    });
    expect(emptyTitle.status).toBe(400);

    const missingFeed = await app.request('/api/feeds/99999', {
      method: 'PATCH',
      headers,
      body: JSON.stringify({ title: 'Nope' })
    });
    expect(missingFeed.status).toBe(404);

    const patched = await (await app.request(`/api/feeds/${feedId}`, {
      method: 'PATCH',
      headers,
      body: JSON.stringify({
        title: '新名称',
        group_name: '精选',
        enabled: false,
        use_proxy: false,
        fetch_fulltext_on_ingest: false
      })
    })).json() as {
      title: string;
      group_name: string;
      enabled: boolean;
      use_proxy: boolean;
      fetch_fulltext_on_ingest: boolean;
    };
    expect(patched.title).toBe('新名称');
    expect(patched.group_name).toBe('精选');
    expect(patched.enabled).toBe(false);
    expect(patched.use_proxy).toBe(false);
    expect(patched.fetch_fulltext_on_ingest).toBe(false);

    const deleted = await app.request(`/api/feeds/${feedId}`, { method: 'DELETE', headers });
    expect(deleted.status).toBe(200);
    expect((db.prepare('SELECT COUNT(*) AS c FROM entries WHERE feed_id = ?').get(feedId) as { c: number }).c).toBe(0);

    const deletedAgain = await app.request(`/api/feeds/${feedId}`, { method: 'DELETE', headers });
    expect(deletedAgain.status).toBe(404);
  });

  it('supports OPML import validation, dedupe, and export round-trip', async () => {
    const { app, headers } = createHarness();

    const empty = await app.request('/api/feeds/import-opml', {
      method: 'POST',
      headers,
      body: JSON.stringify({ xml: '   ' })
    });
    expect(empty.status).toBe(400);

    const opmlXml = `<?xml version="1.0" encoding="UTF-8"?>
      <opml version="2.0"><body>
        <outline text="阅读" title="阅读">
          <outline type="rss" text="Feed Alpha" title="Feed Alpha" xmlUrl="https://alpha.example/rss.xml" htmlUrl="https://alpha.example/"/>
          <outline type="rss" text="Feed Beta" title="Feed Beta" xmlUrl="https://beta.example/feed" htmlUrl="https://beta.example/"/>
        </outline>
      </body></opml>`;

    const first = await (await app.request('/api/feeds/import-opml', {
      method: 'POST',
      headers,
      body: JSON.stringify({ xml: opmlXml })
    })).json() as { added: number; skipped: number; total: number };
    expect(first.added).toBe(2);
    expect(first.skipped).toBe(0);

    const second = await (await app.request('/api/feeds/import-opml', {
      method: 'POST',
      headers,
      body: JSON.stringify({ xml: opmlXml })
    })).json() as { added: number; skipped: number };
    expect(second.added).toBe(0);
    expect(second.skipped).toBe(2);

    const exportRes = await app.request('/api/feeds/export-opml', { headers });
    expect(exportRes.status).toBe(200);
    const exported = await exportRes.text();
    expect(exported).toContain('https://alpha.example/rss.xml');
    expect(exported).toContain('Feed Beta');
  });

  it('supports timeline filters, entry state, mark-all-read scopes, hotlink fallback reporting, and hidden unread parity', async () => {
    const { app, db, headers } = createHarness();
    const now = Date.now();

    const f1 = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://a.example/rss', 'https://a.example/', '源A', '分组A', 0, ?)").run(now).lastInsertRowid
    );
    const f2 = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://b.example/rss', 'https://b.example/', '源B', '分组B', 0, ?)").run(now).lastInsertRowid
    );

    const insertEntry = (feedId: number, guid: string, title: string, html: string, ts: number) => {
      const id = Number(
        db.prepare("INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, ?, 'https://a.example/p', ?, '摘要', ?, ?, ?, 'h')").run(feedId, guid, title, ts, now, now).lastInsertRowid
      );
      db.prepare('INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)').run(id, html, title, now);
      syncEntryFts(db, id, title, title);
      return id;
    };

    const eNormal = insertEntry(f1, 'g1', '普通文章', '<p>正文 <img src="https://img.guard.example/1.jpg"></p>', now - 1000);
    const eCollapsed = insertEntry(f1, 'g2', '【推广】特价包邮', '<p>线报内容</p>', now - 2000);
    const eHidden = insertEntry(f1, 'g3', '【广告】屏蔽内容', '<p>广告内容</p>', now - 3000);
    const eGroupB = insertEntry(f2, 'g4', '分组B文章', '<p>B内容</p>', now - 4000);

    // Create collapse + hide rules and replay
    await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '折叠推广',
        scope: 'feed',
        feed_id: f1,
        match: { mode: 'any', conditions: [{ field: 'title', op: 'contains', value: '推广' }] },
        actions: { collapse: true, label: '推广' },
        replayAfter: false
      })
    });
    await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '隐藏广告',
        scope: 'global',
        match: { mode: 'any', conditions: [{ field: 'title', op: 'contains', value: '广告' }] },
        actions: { hide: true, skip_ai: true },
        replayAfter: true
      })
    });

    // Verify unread_count on /api/feeds matches /api/timeline unreadTotal (hidden excluded)
    const feeds = await (await app.request('/api/feeds', { headers })).json() as Array<{ id: number; unread_count: number }>;
    const f1Unread = feeds.find((f) => f.id === f1)?.unread_count;
    const f2Unread = feeds.find((f) => f.id === f2)?.unread_count;
    expect(f1Unread).toBe(2); // eNormal + eCollapsed (eHidden excluded!)
    expect(f2Unread).toBe(1);

    const tlUnread = await (await app.request('/api/timeline?filter=unread', { headers })).json() as {
      items: Array<{ id: number; rule_state: string; labels: string[]; rule_hits: Array<{ ruleName: string }> }>;
      unreadTotal: number;
    };
    expect(tlUnread.unreadTotal).toBe(3);
    const collapsedItem = tlUnread.items.find((i) => i.id === eCollapsed);
    expect(collapsedItem?.rule_state).toBe('collapsed');
    expect(collapsedItem?.labels).toContain('推广');
    expect(collapsedItem?.rule_hits[0]?.ruleName).toBe('折叠推广');

    // Label filter
    const tlLabel = await (await app.request(`/api/timeline?label=${encodeURIComponent('推广')}`, { headers })).json() as {
      items: Array<{ id: number }>;
    };
    expect(tlLabel.items.map((i) => i.id)).toEqual([eCollapsed]);

    // Hidden filter
    const tlHidden = await (await app.request('/api/timeline?filter=hidden', { headers })).json() as {
      items: Array<{ id: number; skip_ai: boolean }>;
    };
    expect(tlHidden.items.map((i) => i.id)).toEqual([eHidden]);
    expect(tlHidden.items[0].skip_ai).toBe(true);

    // Group & feedId filter
    const tlGroupB = await (await app.request(`/api/timeline?group=${encodeURIComponent('分组B')}`, { headers })).json() as {
      items: Array<{ id: number }>;
    };
    expect(tlGroupB.items.map((i) => i.id)).toEqual([eGroupB]);

    // Entry detail initially uses direct-first with data-proxy-src & data-img-host
    const detail1 = await (await app.request(`/api/entries/${eNormal}`, { headers })).json() as { feed_html: string };
    expect(detail1.feed_html).toContain('data-proxy-src="/img?u=');
    expect(detail1.feed_html).toContain('data-img-host="img.guard.example"');

    // After reporting hotlink host, entry switches directly to /img? proxy
    const reportRes = await app.request('/api/img-hosts/report', {
      method: 'POST',
      headers,
      body: JSON.stringify({ host: 'img.guard.example' })
    });
    expect(reportRes.status).toBe(200);
    const detail2 = await (await app.request(`/api/entries/${eNormal}`, { headers })).json() as { feed_html: string };
    expect(detail2.feed_html).toContain('src="/img?u=');
    expect(detail2.feed_html).toContain('data-proxied="1"');

    // Entry state toggle (star + read) & starred filter
    const stateRes = await (await app.request(`/api/entries/${eNormal}/state`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ read: true, starred: true })
    })).json() as { read: boolean; starred: boolean };
    expect(stateRes.read).toBe(true);
    expect(stateRes.starred).toBe(true);

    const tlStarred = await (await app.request('/api/timeline?filter=starred', { headers })).json() as {
      items: Array<{ id: number }>;
    };
    expect(tlStarred.items.map((i) => i.id)).toEqual([eNormal]);

    // mark-all-read scoped to feedId
    const markFeed = await (await app.request('/api/entries/mark-all-read', {
      method: 'POST',
      headers,
      body: JSON.stringify({ feedId: f1 })
    })).json() as { updated: number };
    expect(markFeed.updated).toBe(2); // eCollapsed + eHidden (still unread in DB)

    // mark-all-read scoped to group
    const markGroup = await (await app.request('/api/entries/mark-all-read', {
      method: 'POST',
      headers,
      body: JSON.stringify({ group: '分组B' })
    })).json() as { updated: number };
    expect(markGroup.updated).toBe(1);
  });

  it('supports AI channel connectivity testing for unconfigured and mocked endpoints', async () => {
    const { app, headers } = createHarness();

    const unconfigured = await (await app.request('/api/ai/test', {
      method: 'POST',
      headers,
      body: JSON.stringify({ channel: 'summary' })
    })).json() as { ok: boolean; error?: string };
    expect(unconfigured.ok).toBe(false);
    expect(unconfigured.error).toBeTruthy();

    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({
        summaryBaseUrl: 'https://llm.example/v1',
        summaryApiKey: 'sk-test-123456',
        summaryModels: 'gpt-4o-mini',
        translateProvider: 'bilibili'
      })
    });

    vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
      return new Response(
        JSON.stringify({
          choices: [{ message: { content: 'OK' } }]
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const sumRes = await (await app.request('/api/ai/test', {
      method: 'POST',
      headers,
      body: JSON.stringify({ channel: 'summary' })
    })).json() as { ok: boolean; model?: string };
    expect(sumRes.ok).toBe(true);
    expect(sumRes.model).toBe('gpt-4o-mini');

    const trRes = await (await app.request('/api/ai/test', {
      method: 'POST',
      headers,
      body: JSON.stringify({ channel: 'translate' })
    })).json() as { ok: boolean; model?: string };
    expect(trRes.ok).toBe(true);
    expect(trRes.model).toBeTruthy();
  });
});
