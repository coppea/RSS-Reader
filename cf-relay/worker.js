/**
 * rss-reader Cloudflare Worker 海外源拉取中继（零依赖单文件）
 *
 * 部署方式：
 * 1. 登录 Cloudflare Dashboard -> Workers & Pages -> Create Worker -> 粘贴本文件内容并部署
 * 2. 在 Worker Settings -> Variables and Secrets 中添加 Secret：RELAY_SECRET
 * 3. 在 Worker Settings -> Domains & Routes 中绑定你的【自定义域名】（*.workers.dev 在国内大陆不可直连）
 * 4. 在 1Panel rss-reader 容器环境变量中配置：
 *    - RELAY_URL=https://你的自定义域名/fetch
 *    - RELAY_SECRET=与上方一致的密钥
 */

const ALLOWED_HEADERS = new Set([
  'user-agent',
  'accept',
  'accept-language',
  'if-none-match',
  'if-modified-since',
  'referer'
]);

const RESPONSE_HEADERS_TO_COPY = [
  'content-type',
  'etag',
  'last-modified',
  'content-length'
];

const UPSTREAM_TIMEOUT_MS = 15000;

function safeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function isPrivateIpLiteral(rawHost) {
  const host = rawHost.replace(/^\[|\]$/g, '').toLowerCase();
  if (!host) return true;
  if (host === 'localhost' || host.endsWith('.local') || host.endsWith('.internal')) return true;

  // IPv4 literal check
  const m4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (m4) {
    const a = Number(m4[1]);
    const b = Number(m4[2]);
    const c = Number(m4[3]);
    const d = Number(m4[4]);
    if (a > 255 || b > 255 || c > 255 || d > 255) return true;
    if (a === 0 || a === 10 || a === 127) return true;
    if (a === 100 && b >= 64 && b <= 127) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
    if (a === 192 && b === 0 && (c === 0 || c === 2)) return true;
    if (a === 198 && (b === 18 || b === 19)) return true;
    if (a >= 224) return true;
    return false;
  }

  // IPv6 literal check
  if (host.includes(':')) {
    if (host === '::' || host === '::1') return true;
    if (host.startsWith('::ffff:')) {
      return isPrivateIpLiteral(host.slice(7));
    }
    const first = parseInt(host.split(':')[0] || '0', 16);
    if (Number.isNaN(first)) return true;
    if ((first & 0xfe00) === 0xfc00) return true; // fc00::/7
    if ((first & 0xffc0) === 0xfe80) return true; // fe80::/10
    if ((first & 0xff00) === 0xff00) return true; // ff00::/8
    return false;
  }

  return false;
}

function validateTargetUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return { ok: false, error: 'Invalid target URL' };
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return { ok: false, error: `Disallowed protocol: ${parsed.protocol}` };
  }
  if (parsed.username || parsed.password) {
    return { ok: false, error: 'Credentials in URL are not allowed' };
  }
  if (isPrivateIpLiteral(parsed.hostname)) {
    return { ok: false, error: `Disallowed target host: ${parsed.hostname}` };
  }
  return { ok: true, url: parsed.toString() };
}

function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8' }
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (url.pathname === '/health') {
      if (request.method !== 'GET') {
        return jsonResponse({ error: 'Method Not Allowed' }, 405);
      }
      return jsonResponse({ ok: true, service: 'rss-cf-relay' }, 200);
    }

    if (url.pathname !== '/fetch') {
      return jsonResponse({ error: 'Not Found' }, 404);
    }

    if (request.method !== 'POST') {
      return jsonResponse({ error: 'Method Not Allowed' }, 405);
    }

    const expectedSecret = env && typeof env.RELAY_SECRET === 'string' ? env.RELAY_SECRET.trim() : '';
    const providedSecret = (request.headers.get('x-relay-secret') || '').trim();
    if (!expectedSecret || !safeEqual(providedSecret, expectedSecret)) {
      return jsonResponse({ error: 'Forbidden' }, 403);
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return jsonResponse({ error: 'Invalid JSON body' }, 400);
    }

    const check = validateTargetUrl(typeof body?.url === 'string' ? body.url.trim() : '');
    if (!check.ok) {
      return jsonResponse({ error: check.error }, 400);
    }

    const outHeaders = new Headers();
    if (body.headers && typeof body.headers === 'object') {
      for (const [k, v] of Object.entries(body.headers)) {
        const lk = k.toLowerCase();
        if (ALLOWED_HEADERS.has(lk) && typeof v === 'string' && v.trim()) {
          outHeaders.set(lk, v);
        }
      }
    }
    if (!outHeaders.has('user-agent')) {
      outHeaders.set(
        'user-agent',
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
      );
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), UPSTREAM_TIMEOUT_MS);

    let upstream;
    try {
      upstream = await fetch(check.url, {
        method: 'GET',
        headers: outHeaders,
        redirect: 'follow',
        signal: controller.signal
      });
    } catch (err) {
      clearTimeout(timer);
      const isTimeout = err && err.name === 'AbortError';
      return jsonResponse(
        { error: isTimeout ? 'Upstream request timed out (15s)' : `Upstream fetch failed: ${err?.message || String(err)}` },
        502
      );
    } finally {
      clearTimeout(timer);
    }

    if (upstream.status === 304) {
      return new Response(null, {
        status: 304,
        headers: { 'x-upstream-status': '304' }
      });
    }

    const respHeaders = new Headers();
    for (const h of RESPONSE_HEADERS_TO_COPY) {
      const val = upstream.headers.get(h);
      if (val) respHeaders.set(h, val);
    }
    respHeaders.set('x-upstream-status', String(upstream.status));
    if (upstream.url) {
      respHeaders.set('x-final-url', upstream.url);
    }

    return new Response(upstream.body, {
      status: upstream.status,
      headers: respHeaders
    });
  }
};
