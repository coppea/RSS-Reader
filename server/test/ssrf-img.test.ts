import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { openDatabase } from '../src/db.js';
import { ImgDiskCache } from '../src/img-cache.js';
import { isPrivateIp } from '../src/ssrf.js';
import { reportHostNeedsProxy, shouldProxyHost, signImageUrl, verifyImageSignature } from '../src/img-proxy.js';
import { parseOpml } from '../src/opml.js';

describe('ssrf / img-proxy / opml', () => {
  it('blocks private and special-use IPs and allows public IPs', () => {
    expect(isPrivateIp('127.0.0.1')).toBe(true);
    expect(isPrivateIp('10.0.0.1')).toBe(true);
    expect(isPrivateIp('172.16.5.10')).toBe(true);
    expect(isPrivateIp('192.168.1.1')).toBe(true);
    expect(isPrivateIp('169.254.169.254')).toBe(true);
    expect(isPrivateIp('100.64.0.1')).toBe(true);
    expect(isPrivateIp('::1')).toBe(true);
    expect(isPrivateIp('::ffff:127.0.0.1')).toBe(true);
    expect(isPrivateIp('fc00::1')).toBe(true);
    expect(isPrivateIp('fe80::1')).toBe(true);

    expect(isPrivateIp('1.1.1.1')).toBe(false);
    expect(isPrivateIp('8.8.8.8')).toBe(false);
    expect(isPrivateIp('223.5.5.5')).toBe(false);
  });

  it('signs and verifies image proxy URLs safely', () => {
    const secret = 'test-secret-123';
    const signed = signImageUrl('https://assets.bohaishibei.com/a.webp', 'https://www.bohaishibei.com/', secret);
    const params = new URL(signed, 'http://localhost').searchParams;
    const u = params.get('u')!;
    const r = params.get('r')!;
    const s = params.get('s')!;

    expect(verifyImageSignature(u, r, s, secret)).toBe(true);
    expect(verifyImageSignature(u, r, s + 'x', secret)).toBe(false);
    expect(verifyImageSignature(u, r, s, 'other-secret')).toBe(false);
  });

  it('parses nested OPML groups and deduplicates URLs', () => {
    const opml = `<?xml version="1.0" encoding="UTF-8"?>
      <opml version="2.0">
        <body>
          <outline text="科技" title="科技">
            <outline text="异次元" type="rss" xmlUrl="https://feed.iplaysoft.com/" htmlUrl="https://www.iplaysoft.com/" />
            <outline text="重复" type="rss" xmlUrl="https://feed.iplaysoft.com/" />
          </outline>
          <outline text="周刊" type="rss" xmlUrl="https://weekly.tw93.fun/rss.xml" />
        </body>
      </opml>`;
    const feeds = parseOpml(opml);
    expect(feeds).toHaveLength(2);
    expect(feeds[0].groupName).toBe('科技');
    expect(feeds[0].siteUrl).toBe('https://www.iplaysoft.com/');
    expect(feeds[1].groupName).toBe('默认');
  });

  it('caches img_host_policies per db instance and isolates independent databases', () => {
    const db1 = openDatabase(':memory:');
    const db2 = openDatabase(':memory:');
    try {
      expect(shouldProxyHost(db1, 'assets.bohaishibei.com')).toBe(true);
      expect(shouldProxyHost(db1, 'cdn.custom-test.example')).toBe(false);
      expect(shouldProxyHost(db2, 'cdn.custom-test.example')).toBe(false);

      reportHostNeedsProxy(db1, 'cdn.custom-test.example');
      expect(shouldProxyHost(db1, 'cdn.custom-test.example')).toBe(true);
      expect(shouldProxyHost(db2, 'cdn.custom-test.example')).toBe(false);
    } finally {
      db1.close();
      db2.close();
    }
  });

  it('persists images in bounded LRU ImgDiskCache and evicts oldest entries', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'rss-img-cache-'));
    try {
      const makeBytes = (fill: number, size: number): Uint8Array<ArrayBuffer> => {
        const buf = new Uint8Array(new ArrayBuffer(size));
        buf.fill(fill);
        return buf;
      };
      // Each entry has ~61 bytes metadata overhead + 50 payload bytes (~111 bytes); cap 260 allows 2 entries
      const cache = new ImgDiskCache(tmpDir, 260, 10, 1024);
      const a = makeBytes(1, 50);
      const b = makeBytes(2, 50);
      const c = makeBytes(3, 50);

      const etagA = cache.set('https://img.example/a.webp', 'image/webp', a);
      cache.set('https://img.example/b.webp', 'image/png', b);

      // Touch A so B becomes the LRU entry
      const hitA = cache.get('https://img.example/a.webp');
      expect(hitA).not.toBeNull();
      expect(hitA!.contentType).toBe('image/webp');
      expect(hitA!.etag).toBe(etagA);
      expect(Buffer.from(hitA!.bytes).equals(Buffer.from(a))).toBe(true);

      // Adding C should evict B (LRU) while keeping A & C
      cache.set('https://img.example/c.webp', 'image/jpeg', c);
      expect(cache.get('https://img.example/b.webp')).toBeNull();
      expect(cache.get('https://img.example/a.webp')).not.toBeNull();
      expect(cache.get('https://img.example/c.webp')).not.toBeNull();
      expect(cache.get('https://img.example/missing.webp')).toBeNull();
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });
});
