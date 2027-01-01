import { describe, expect, it } from 'vitest';
import { openDatabase } from '../src/db.js';
import {
  resolveThumbnailUrl,
  rewriteHtmlImages,
  signImageUrl,
  verifyImageSignature
} from '../src/img-proxy.js';
import { extractFirstThumbnailUrl } from '../src/media-meta.js';

describe('server-side /img image proxy rewriting', () => {
  it('signs image URLs with HMAC and verifies them', () => {
    const secret = 'shared-hmac-secret';
    const signed = signImageUrl('https://assets.bohaishibei.com/a.webp', 'https://www.bohaishibei.com/', secret);
    expect(signed.startsWith('/img?u=')).toBe(true);
    const parsed = new URL(signed, 'https://rss.example.com');
    expect(verifyImageSignature(parsed.searchParams.get('u')!, parsed.searchParams.get('r')!, parsed.searchParams.get('s')!, secret)).toBe(true);
    expect(verifyImageSignature(parsed.searchParams.get('u')!, parsed.searchParams.get('r')!, 'bad', secret)).toBe(false);
  });

  it('rewrites hotlink hosts to signed /img URLs, keeps direct-first fallback, and strips srcset', () => {
    const db = openDatabase(':memory:');
    try {
      const secret = 'shared-hmac-secret';
      const html = [
        '<p><img alt="1" src="https://assets.bohaishibei.com/a/1.webp" srcset="https://assets.bohaishibei.com/a/1-480w.webp 480w, https://assets.bohaishibei.com/a/1-800w.webp 800w" sizes="100vw"></p>',
        '<p><img alt="2" src="https://cdn.example.com/2.jpg" srcset="https://cdn.example.com/2-480w.jpg 480w" sizes="100vw"></p>',
        '<p><img alt="data" src="data:image/png;base64,AAAA"></p>',
        '<p><img alt="already" src="/img?u=abc&r=&s=def"></p>'
      ].join('');
      const rewritten = rewriteHtmlImages(html, 'https://www.bohaishibei.com/', db, secret);

      // Hotlink host: src goes through /img, srcset/sizes dropped so the browser cannot bypass it.
      const hotTag = rewritten.match(/<img[^>]*alt="1"[^>]*>/)?.[0] ?? '';
      expect(hotTag).toContain('src="/img?u=');
      expect(hotTag).toContain('data-proxied="1"');
      expect(hotTag).toContain('data-img-host="assets.bohaishibei.com"');
      expect(hotTag).not.toContain('srcset=');
      expect(hotTag).not.toContain('sizes=');
      expect(hotTag).not.toContain('https://assets.bohaishibei.com');
      const parsed = new URL(hotTag.match(/src="([^"]+)"/)![1], 'https://rss.example.com');
      expect(verifyImageSignature(parsed.searchParams.get('u')!, parsed.searchParams.get('r')!, parsed.searchParams.get('s')!, secret)).toBe(true);

      // Direct-first host: src stays direct, proxy kept as onerror fallback, srcset dropped.
      const directTag = rewritten.match(/<img[^>]*alt="2"[^>]*>/)?.[0] ?? '';
      expect(directTag).toContain('src="https://cdn.example.com/2.jpg"');
      expect(directTag).not.toContain('srcset=');
      expect(directTag).not.toContain('sizes=');
      expect(directTag).toContain('data-proxy-src="/img?u=');
      expect(directTag).toContain('data-img-host="cdn.example.com"');

      // data: URLs and already-proxied URLs are left untouched.
      expect(rewritten).toContain('src="data:image/png;base64,AAAA"');
      expect(rewritten).toContain('src="/img?u=abc&r=&s=def"');
      expect(rewritten.match(/data-proxied="1"/g)).toHaveLength(1);
      expect(rewritten.match(/data-proxy-src=/g)).toHaveLength(1);
    } finally {
      db.close();
    }
  });

  it('resolves thumbnails through /img for hotlink hosts and direct-first for others', () => {
    const db = openDatabase(':memory:');
    try {
      const secret = 'shared-hmac-secret';
      const hotThumb = resolveThumbnailUrl('https://assets.bohaishibei.com/t.jpg', 'https://www.bohaishibei.com/', db, secret);
      expect(hotThumb.url?.startsWith('/img?u=')).toBe(true);
      expect(hotThumb.proxyUrl).toBeNull();

      const directThumb = resolveThumbnailUrl(
        extractFirstThumbnailUrl('<img src="https://cdn.example.com/t.jpg">'),
        'https://example.com/',
        db,
        secret
      );
      expect(directThumb.url).toBe('https://cdn.example.com/t.jpg');
      expect(directThumb.proxyUrl?.startsWith('/img?u=')).toBe(true);
    } finally {
      db.close();
    }
  });
});
