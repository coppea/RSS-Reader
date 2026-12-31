import { describe, expect, it, vi } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';

const extractMock = vi.hoisted(() => vi.fn());

vi.mock('../src/extractor.js', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../src/extractor.js')>();
  return { ...actual, extractFullArticle: extractMock };
});

describe('extract endpoint applies read-time rewrites', () => {
  it('returns rewritten extracted_html after re-extraction without mutating stored content', async () => {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: 'sec' });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const headers = { Authorization: 'Bearer tok', 'Content-Type': 'application/json' };
    const now = Date.now();

    const feedId = Number(
      db
        .prepare(
          "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://feed.luobo8.com/', 'https://www.bohaishibei.com/', '博海拾贝', '图文', 0, ?)"
        )
        .run(now).lastInsertRowid
    );
    const entryId = Number(
      db
        .prepare(
          "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://www.bohaishibei.com/post/116148/', '测试文章', '摘要', ?, ?, ?, 'h1')"
        )
        .run(feedId, now, now, now).lastInsertRowid
    );
    db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>正文。</p>', '正文。', ?)").run(
      entryId,
      now
    );

    // Rule persisted with replayAfter: rewrites are merged into entries.rule_actions_json
    const createRes = await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '清理博海拾贝尾注',
        scope: 'global',
        match: { mode: 'any', conditions: [] },
        actions: {
          rewrites: [
            { target: 'html', pattern: '\\s*<p[^>]*>[^<]*版权归原作者所有[\\s\\S]*?</p>', replacement: '', isRegex: true },
            { target: 'html', pattern: '\\s*<p[^>]*>\\s*分享\\s*<\\/p>', replacement: '', isRegex: true }
          ]
        },
        replayAfter: true
      })
    });
    expect(createRes.status).toBe(201);

    const rawExtracted =
      '<div><p>正文。</p></div> <p>本文内容来自网络，版权归原作者所有。转载请注明出处： <a href="https://www.bohaishibei.com/post/116148/" target="_blank" rel="noopener noreferrer">https://www.bohaishibei.com/post/116148/</a></p>  <p>分享</p>';
    extractMock.mockImplementation(async (_db: unknown, _config: unknown, id: number) => {
      db.prepare("UPDATE contents SET extracted_html = ?, extraction_status = 'ok' WHERE entry_id = ?").run(rawExtracted, id);
      return { status: 'ok', method: 'defuddle' };
    });

    const res = await app.request(`/api/entries/${entryId}/extract`, { method: 'POST', headers });
    expect(res.status).toBe(200);
    const payload = (await res.json()) as { status: string; extracted_html: string | null };
    expect(payload.status).toBe('ok');
    expect(payload.extracted_html).toBe('<div><p>正文。</p></div>');

    // Stored extracted_html stays raw; only read responses are rewritten
    const stored = db.prepare('SELECT extracted_html FROM contents WHERE entry_id = ?').get(entryId) as {
      extracted_html: string;
    };
    expect(stored.extracted_html).toBe(rawExtracted);
  });
});
