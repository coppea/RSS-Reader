import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import { runExtraction, sanitizeReaderHtml } from '../src/extract-worker.js';

describe('video extraction & detection', () => {
  it('preserves whitelisted video iframes/videos and strips untrusted iframes & scripts', () => {
    const dirty = `
      <p>介绍</p>
      <iframe src="https://player.bilibili.com/player.html?bvid=BV1NfSYz1EUN&autoplay=1&p=1" title="bilibili"></iframe>
      <iframe src="https://evil.example/phish.html"></iframe>
      <video src="https://cdn.example.com/demo.mp4" autoplay></video>
      <script>alert(1)</script>
    `;
    const { html } = sanitizeReaderHtml(dirty);
    expect(html).toContain('player.bilibili.com/player.html');
    expect(html).toContain('autoplay=0');
    expect(html).not.toContain('autoplay=1');
    expect(html).not.toContain('evil.example');
    expect(html).not.toContain('<script');
    expect(html).toContain('<video');
    expect(html).toContain('controls');
    expect(html).toContain('playsinline');
  });

  it('retains short video-only HTML containing Bilibili iframe during extraction', async () => {
    const html = `<!doctype html><html><body><article><p>短标题</p><iframe src="https://player.bilibili.com/player.html?bvid=BV1NfSYz1EUN&isOutside=true"></iframe></article></body></html>`;
    const res = await runExtraction({ html, url: 'https://www.bohaishibei.com/post/115977/', mode: 'extract' });
    expect(res.html).toContain('player.bilibili.com/player.html');
  });

  it('exposes has_video=true on timeline for Feed entries containing Bilibili links', async () => {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: 'sec' });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const headers = { Authorization: 'Bearer tok' };
    const now = Date.now();

    const feedId = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://feed.luobo8.com/', 'https://www.bohaishibei.com/', '博海拾贝', '图文', 0, ?)").run(now).lastInsertRowid
    );
    const eVid = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'v1', 'https://www.bohaishibei.com/post/115977/', '蜘蛛侠侠客行', '介绍', ?, ?, ?, 'h1')").run(feedId, now, now, now).lastInsertRowid
    );
    db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, '介绍', ?)").run(
      eVid,
      '<p>蜘蛛侠</p><a href="https://www.bilibili.com/video/BV1NfSYz1EUN/">https://www.bilibili.com/video/BV1NfSYz1EUN/</a>',
      now
    );

    const eText = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 't1', 'https://www.bohaishibei.com/post/115978/', '纯文字文章', '内容', ?, ?, ?, 'h2')").run(feedId, now - 1000, now, now).lastInsertRowid
    );
    db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>普通文字</p>', '普通文字', ?)").run(eText, now);

    const tl = await (await app.request('/api/timeline', { headers })).json() as {
      items: Array<{ title: string; has_video: boolean }>;
    };
    const vidItem = tl.items.find((i) => i.title === '蜘蛛侠侠客行');
    const txtItem = tl.items.find((i) => i.title === '纯文字文章');
    expect(vidItem?.has_video).toBe(true);
    expect(txtItem?.has_video).toBe(false);
  });
});
