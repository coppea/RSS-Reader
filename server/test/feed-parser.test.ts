import iconv from 'iconv-lite';
import { describe, expect, it } from 'vitest';
import { parseFeed } from '../src/feed-parser.js';

describe('feed-parser', () => {
  it('parses RSS 2.0 and clamps future published_at', () => {
    const now = Date.UTC(2026, 11, 29, 2, 0, 0);
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
      <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
        <channel>
          <title>Test Blog</title>
          <link>https://example.com/</link>
          <item>
            <title>Hello RSS</title>
            <link>https://example.com/post-1</link>
            <guid>post-1</guid>
            <pubDate>Tue, 29 Dec 2030 00:00:00 GMT</pubDate>
            <content:encoded><![CDATA[<p>Full <strong>article</strong></p>]]></content:encoded>
          </item>
        </channel>
      </rss>`;

    const feed = parseFeed(Buffer.from(xml, 'utf-8'), 'https://example.com/feed.xml', 'application/rss+xml', now);
    expect(feed.title).toBe('Test Blog');
    expect(feed.items).toHaveLength(1);
    expect(feed.items[0].guid).toBe('post-1');
    expect(feed.items[0].rawHtml).toContain('Full <strong>article</strong>');
    expect(feed.items[0].publishedAt).toBe(now);
  });

  it('parses Atom feeds', () => {
    const xml = `<?xml version="1.0" encoding="utf-8"?>
      <feed xmlns="http://www.w3.org/2005/Atom">
        <title>Atom Feed</title>
        <link href="https://atom.example.com/" rel="alternate" />
        <entry>
          <id>tag:atom:1</id>
          <title>Atom Entry</title>
          <link href="https://atom.example.com/1" rel="alternate" />
          <author><name>Alice</name></author>
          <published>2026-12-28T10:00:00Z</published>
          <content type="html">&lt;p&gt;Body text&lt;/p&gt;</content>
        </entry>
      </feed>`;

    const feed = parseFeed(Buffer.from(xml, 'utf-8'), 'https://atom.example.com/feed.atom');
    expect(feed.title).toBe('Atom Feed');
    expect(feed.items[0].author).toBe('Alice');
    expect(feed.items[0].url).toBe('https://atom.example.com/1');
  });

  it('decodes GBK-encoded Chinese RSS cleanly', () => {
    const xml = `<?xml version="1.0" encoding="gb2312"?>
      <rss version="2.0">
        <channel>
          <title>中文测试源</title>
          <link>https://gbk.example.com/</link>
          <item>
            <title>你好世界</title>
            <link>https://gbk.example.com/1</link>
            <description>这是一段GBK编码的中文摘要</description>
          </item>
        </channel>
      </rss>`;
    const gbkBuf = iconv.encode(xml, 'gbk');
    const feed = parseFeed(gbkBuf, 'https://gbk.example.com/rss.xml', 'application/xml');
    expect(feed.title).toBe('中文测试源');
    expect(feed.items[0].title).toBe('你好世界');
    expect(feed.items[0].rawHtml).toContain('GBK编码的中文摘要');
  });
});
