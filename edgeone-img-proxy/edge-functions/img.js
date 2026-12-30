const MAX_REDIRECTS = 5;
const MAX_IMG_BYTES = 10 * 1024 * 1024;
const IMG_TIMEOUT_MS = 10000;
const BROWSER_UA =
  'Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
const IMAGE_ACCEPT =
  'image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8';

const DEFAULT_HOST_POLICIES = {
  'assets.bohaishibei.com': { mode: 'entry_origin', customReferer: null },
  'mmbiz.qpic.cn': { mode: 'empty', customReferer: null },
  'picx.zhimg.com': { mode: 'empty', customReferer: null },
  'pic1.zhimg.com': { mode: 'empty', customReferer: null },
  'pic2.zhimg.com': { mode: 'empty', customReferer: null },
  'pic3.zhimg.com': { mode: 'empty', customReferer: null },
  'pic4.zhimg.com': { mode: 'empty', customReferer: null },
  'wx1.sinaimg.cn': { mode: 'custom', customReferer: 'https://weibo.com/' },
  'wx2.sinaimg.cn': { mode: 'custom', customReferer: 'https://weibo.com/' },
  'wx3.sinaimg.cn': { mode: 'custom', customReferer: 'https://weibo.com/' },
  'wx4.sinaimg.cn': { mode: 'custom', customReferer: 'https://weibo.com/' }
};

const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder('utf-8', { fatal: true });

function safeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function bytesToBase64Url(bytes) {
  let binary = '';
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function decodeBase64UrlUtf8(input) {
  if (!input) return '';
  if (!/^[A-Za-z0-9\-_]+$/.test(input)) {
    throw new Error('Invalid base64url characters');
  }
  const padded = input.replace(/-/g, '+').replace(/_/g, '/');
  const mod = padded.length % 4;
  if (mod === 1) throw new Error('Invalid base64url length');
  const base64 = mod === 0 ? padded : padded + '='.repeat(4 - mod);
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return textDecoder.decode(bytes);
}

async function computeHmacBase64Url(secret, message) {
  const key = await crypto.subtle.importKey(
    'raw',
    textEncoder.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const signature = await crypto.subtle.sign('HMAC', key, textEncoder.encode(message));
  return bytesToBase64Url(new Uint8Array(signature));
}

async function verifyImageSignature(u, r, s, secret) {
  if (!u || !s || !secret) return false;
  const expected = await computeHmacBase64Url(secret, `img:${u}:${r}`);
  return safeEqual(s, expected);
}

function isPrivateIpLiteral(rawHost) {
  const host = String(rawHost || '').replace(/^\[|\]$/g, '').toLowerCase();
  if (!host) return true;
  if (host === 'localhost' || host.endsWith('.local') || host.endsWith('.internal')) return true;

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

  if (host.includes(':')) {
    if (host === '::' || host === '::1') return true;
    if (host.startsWith('::ffff:')) {
      const rest = host.slice(7);
      if (rest.includes('.')) {
        return isPrivateIpLiteral(rest);
      }
      const hexParts = rest.split(':');
      if (hexParts.length === 2) {
        const hi = parseInt(hexParts[0] || '0', 16);
        const lo = parseInt(hexParts[1] || '0', 16);
        if (!Number.isNaN(hi) && !Number.isNaN(lo)) {
          const ipv4 = `${(hi >> 8) & 0xff}.${hi & 0xff}.${(lo >> 8) & 0xff}.${lo & 0xff}`;
          return isPrivateIpLiteral(ipv4);
        }
      }
      return true;
    }
    const first = parseInt(host.split(':')[0] || '0', 16);
    if (Number.isNaN(first)) return true;
    if ((first & 0xfe00) === 0xfc00) return true; // fc00::/7 ULA
    if ((first & 0xffc0) === 0xfe80) return true; // fe80::/10 link-local
    if ((first & 0xff00) === 0xff00) return true; // ff00::/8 multicast
    return false;
  }

  return false;
}

function validateImageUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return { ok: false, status: 400, error: 'Bad Request' };
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return { ok: false, status: 403, error: 'Blocked by SSRF policy' };
  }
  if (parsed.username || parsed.password) {
    return { ok: false, status: 403, error: 'Blocked by SSRF policy' };
  }
  if (isPrivateIpLiteral(parsed.hostname)) {
    return { ok: false, status: 403, error: 'Blocked by SSRF policy' };
  }
  return { ok: true, url: parsed };
}

function getSafeOrigin(rawUrl) {
  try {
    const parsed = new URL(rawUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return '';
    return `${parsed.origin}/`;
  } catch {
    return '';
  }
}

function buildCandidates(host, entryOrigin, hostRoot) {
  const candidates = [];
  const pushCandidate = (mode, referer) => {
    if (candidates.some((item) => item.mode === mode && item.referer === referer)) return;
    candidates.push({ mode, referer });
  };

  const policy = DEFAULT_HOST_POLICIES[host];
  if (policy) {
    if (policy.mode === 'custom' && policy.customReferer) {
      pushCandidate('custom', policy.customReferer);
    } else if (policy.mode === 'empty') {
      pushCandidate('empty', null);
    } else if (policy.mode === 'host_root' && hostRoot) {
      pushCandidate('host_root', hostRoot);
    } else if (entryOrigin) {
      pushCandidate('entry_origin', entryOrigin);
    }
  } else if (entryOrigin) {
    pushCandidate('entry_origin', entryOrigin);
  }

  if (entryOrigin) pushCandidate('entry_origin', entryOrigin);
  pushCandidate('empty', null);
  if (hostRoot) pushCandidate('host_root', hostRoot);
  return candidates;
}

function formatFetchError(err) {
  if (!err) return 'Unknown error';
  if (err.name === 'AbortError') return 'Timeout';
  return err.message ? String(err.message) : String(err);
}

async function fetchWithSafeRedirects(targetUrl, referer) {
  let current = targetUrl;

  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    const check = validateImageUrl(current);
    if (!check.ok) {
      const err = new Error(check.error);
      err.status = check.status;
      err.ssrfBlocked = true;
      throw err;
    }

    const reqHeaders = {
      'User-Agent': BROWSER_UA,
      Accept: IMAGE_ACCEPT
    };
    if (referer) {
      reqHeaders.Referer = referer;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), IMG_TIMEOUT_MS);
    let res;
    try {
      res = await fetch(check.url.toString(), {
        method: 'GET',
        headers: reqHeaders,
        redirect: 'manual',
        signal: controller.signal
      });
    } finally {
      clearTimeout(timer);
    }

    if (res.status >= 300 && res.status < 400) {
      const loc = res.headers.get('location');
      if (!loc) throw new Error('Redirect without Location header');
      await res.body?.cancel();
      current = new URL(loc, check.url.toString()).toString();
      continue;
    }
    return res;
  }

  throw new Error('Too many redirects');
}

async function readImageWithLimit(res) {
  const contentLength = Number(res.headers.get('content-length') || '0');
  if (Number.isFinite(contentLength) && contentLength > MAX_IMG_BYTES) {
    await res.body?.cancel();
    const err = new Error('Image exceeds maximum allowed size');
    err.status = 413;
    throw err;
  }
  if (!res.body) {
    return new Uint8Array(0);
  }
  const reader = res.body.getReader();
  const chunks = [];
  let total = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (!value) continue;
    total += value.byteLength;
    if (total > MAX_IMG_BYTES) {
      await reader.cancel();
      const err = new Error('Image exceeds maximum allowed size');
      err.status = 413;
      throw err;
    }
    chunks.push(value);
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return merged;
}

async function buildImageResponse(res, method) {
  const contentType = res.headers.get('content-type') || '';
  if (!contentType.toLowerCase().startsWith('image/')) {
    await res.body?.cancel();
    return new Response('Upstream is not an image', {
      status: 415,
      headers: {
        'Content-Type': 'text/plain; charset=utf-8',
        'Cache-Control': 'public, max-age=60'
      }
    });
  }

  let bytes;
  try {
    bytes = await readImageWithLimit(res);
  } catch (err) {
    if (err && err.status === 413) {
      return new Response('Image exceeds maximum allowed size', {
        status: 413,
        headers: { 'Content-Type': 'text/plain; charset=utf-8' }
      });
    }
    throw err;
  }

  return new Response(method === 'HEAD' ? null : bytes, {
    status: 200,
    headers: {
      'Content-Type': contentType,
      'Cache-Control': 'public, max-age=604800, immutable',
      'X-Content-Type-Options': 'nosniff',
      'Access-Control-Allow-Origin': '*'
    }
  });
}

async function fetchViaRelay(imgUrl, referer, relayUrl, relaySecret) {
  const relayHeaders = {
    'User-Agent': BROWSER_UA,
    Accept: IMAGE_ACCEPT
  };
  if (referer) {
    relayHeaders.Referer = referer;
  }

  const reqHeaders = {
    'Content-Type': 'application/json'
  };
  if (relaySecret) {
    reqHeaders['x-relay-secret'] = relaySecret;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), IMG_TIMEOUT_MS);
  try {
    return await fetch(relayUrl, {
      method: 'POST',
      headers: reqHeaders,
      body: JSON.stringify({ url: imgUrl, headers: relayHeaders }),
      signal: controller.signal
    });
  } finally {
    clearTimeout(timer);
  }
}

export async function onRequest(context) {
  const request = context && context.request;
  const method = request && request.method ? request.method.toUpperCase() : 'GET';
  if (method !== 'GET' && method !== 'HEAD') {
    return new Response('Method Not Allowed', {
      status: 405,
      headers: {
        'Content-Type': 'text/plain; charset=utf-8',
        Allow: 'GET, HEAD'
      }
    });
  }

  const env = (context && context.env) || {};
  const hmacSecret = typeof env.HMAC_SECRET === 'string' ? env.HMAC_SECRET.trim() : '';
  const relayUrl = typeof env.RELAY_URL === 'string' ? env.RELAY_URL.trim() : '';
  const relaySecret = typeof env.RELAY_SECRET === 'string' ? env.RELAY_SECRET.trim() : '';

  if (!hmacSecret) {
    return new Response('HMAC_SECRET is not configured', {
      status: 503,
      headers: {
        'Content-Type': 'text/plain; charset=utf-8',
        'Cache-Control': 'no-store'
      }
    });
  }

  const reqUrl = new URL(request.url);
  const u = reqUrl.searchParams.get('u') || '';
  const r = reqUrl.searchParams.get('r') || '';
  const s = reqUrl.searchParams.get('s') || '';

  const valid = await verifyImageSignature(u, r, s, hmacSecret);
  if (!valid) {
    return new Response('Forbidden', {
      status: 403,
      headers: { 'Content-Type': 'text/plain; charset=utf-8' }
    });
  }

  let imgUrl = '';
  let entryOrigin = '';
  try {
    imgUrl = decodeBase64UrlUtf8(u);
    entryOrigin = r ? getSafeOrigin(decodeBase64UrlUtf8(r)) : '';
  } catch {
    return new Response('Bad Request', {
      status: 400,
      headers: { 'Content-Type': 'text/plain; charset=utf-8' }
    });
  }

  const initialCheck = validateImageUrl(imgUrl);
  if (!initialCheck.ok) {
    return new Response(initialCheck.error, {
      status: initialCheck.status,
      headers: { 'Content-Type': 'text/plain; charset=utf-8' }
    });
  }

  const host = initialCheck.url.hostname.toLowerCase();
  const hostRoot = `${initialCheck.url.origin}/`;
  const candidates = buildCandidates(host, entryOrigin, hostRoot);

  let lastStatus = 502;
  let lastError = '';
  let sawNetworkError = false;

  for (let i = 0; i < candidates.length; i++) {
    const attempt = candidates[i];
    try {
      const res = await fetchWithSafeRedirects(initialCheck.url.toString(), attempt.referer);
      if (res.ok) {
        return await buildImageResponse(res, method);
      }
      lastStatus = res.status;
      lastError = `HTTP ${res.status}`;
      await res.body?.cancel();
      if (res.status !== 403 && res.status !== 401 && res.status !== 404) {
        break;
      }
    } catch (err) {
      if (err && err.ssrfBlocked) {
        return new Response(err.message || 'Blocked by SSRF policy', {
          status: err.status || 403,
          headers: { 'Content-Type': 'text/plain; charset=utf-8' }
        });
      }
      sawNetworkError = true;
      lastStatus = 502;
      lastError = formatFetchError(err);
    }
  }

  if (sawNetworkError && relayUrl) {
    const attempt = candidates[0] || { mode: 'empty', referer: null };
    try {
      const res = await fetchViaRelay(initialCheck.url.toString(), attempt.referer, relayUrl, relaySecret);
      if (res.ok) {
        return await buildImageResponse(res, method);
      }
      lastStatus = res.status;
      lastError = `Relay HTTP ${res.status}`;
      await res.body?.cancel();
    } catch (err) {
      lastError = `Relay: ${formatFetchError(err)}`;
    }
  }

  return new Response(`Image fetch failed (${lastError || lastStatus})`, {
    status: 502,
    headers: {
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'public, max-age=60'
    }
  });
}

export default onRequest;
