import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { fetchWithTransport, formatFetchError } from '../src/net.js';
// @ts-expect-error zero-dependency JS Cloudflare Worker module
import cfRelay from '../../cf-relay/worker.js';

describe('net error formatting & transport', () => {
  it('formats AbortError, connect timeout, reset, DNS, and plain errors clearly', () => {
    const abortErr = new Error('The operation was aborted');
    abortErr.name = 'AbortError';
    expect(formatFetchError(abortErr)).toBe('请求超时 (TIMEOUT)');

    const timeoutCause = Object.assign(new Error('Connect Timeout Error'), { code: 'UND_ERR_CONNECT_TIMEOUT' });
    expect(formatFetchError(new TypeError('fetch failed', { cause: timeoutCause }))).toContain('连接超时');
    expect(formatFetchError(new TypeError('fetch failed', { cause: timeoutCause }))).toContain('UND_ERR_CONNECT_TIMEOUT');

    const resetCause = Object.assign(new Error('socket hang up'), { code: 'ECONNRESET' });
    expect(formatFetchError(new TypeError('fetch failed', { cause: resetCause }))).toContain('ECONNRESET');

    const dnsCause = Object.assign(new Error('getaddrinfo ENOTFOUND feeds.example.com'), {
      code: 'ENOTFOUND',
      hostname: 'feeds.example.com'
    });
    expect(formatFetchError(new TypeError('fetch failed', { cause: dnsCause }))).toContain('DNS 解析失败');
    expect(formatFetchError(new TypeError('fetch failed', { cause: dnsCause }))).toContain('feeds.example.com');

    expect(formatFetchError(new Error('HTTP 503'))).toBe('HTTP 503');
  });

  it('throws clear error when useProxy is enabled without relay or outbound proxy', async () => {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'tok', relayUrl: '', outboundProxy: '' });
    await expect(
      fetchWithTransport('https://example.com/feed.xml', {
        timeoutMs: 3000,
        useProxy: true,
        config
      })
    ).rejects.toThrow('RELAY_URL');
  });
});

describe('cf-relay worker', () => {
  const env = { RELAY_SECRET: 'super-secret' };

  it('returns 200 on GET /health', async () => {
    const res = await cfRelay.fetch(new Request('https://relay.example.com/health'), env);
    expect(res.status).toBe(200);
    const body = (await res.json()) as { ok: boolean; service: string };
    expect(body.ok).toBe(true);
    expect(body.service).toBe('rss-cf-relay');
  });

  it('rejects missing or wrong X-Relay-Secret with 403', async () => {
    const res1 = await cfRelay.fetch(
      new Request('https://relay.example.com/fetch', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ url: 'https://example.com/' })
      }),
      env
    );
    expect(res1.status).toBe(403);

    const res2 = await cfRelay.fetch(
      new Request('https://relay.example.com/fetch', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Relay-Secret': 'wrong' },
        body: JSON.stringify({ url: 'https://example.com/' })
      }),
      env
    );
    expect(res2.status).toBe(403);
  });

  it('blocks localhost and private IP targets with 400', async () => {
    for (const target of ['http://127.0.0.1/secret', 'http://localhost:3000/api/health', 'http://192.168.1.1/']) {
      const res = await cfRelay.fetch(
        new Request('https://relay.example.com/fetch', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-Relay-Secret': 'super-secret' },
          body: JSON.stringify({ url: target })
        }),
        env
      );
      expect(res.status).toBe(400);
    }
  });
});
