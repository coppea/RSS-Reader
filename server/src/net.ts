import { ProxyAgent, fetch as undiciFetch } from 'undici';
import type { AppConfig } from './config.js';
import { assertSafeUrl } from './ssrf.js';

interface ErrLike {
  name?: string;
  code?: string;
  errno?: number | string;
  message?: string;
  hostname?: string;
  host?: string;
  cause?: unknown;
}

export function formatFetchError(err: unknown): string {
  if (!err || typeof err !== 'object') {
    return String(err);
  }

  const chain: ErrLike[] = [];
  let cur: unknown = err;
  for (let i = 0; i < 4 && cur && typeof cur === 'object'; i++) {
    const obj = cur as ErrLike;
    chain.push(obj);
    cur = obj.cause;
  }

  const top = chain[0];
  const root = chain.length > 1 ? chain[chain.length - 1] : top;

  const isTimeout = chain.some(
    (e) =>
      e.name === 'AbortError' ||
      e.name === 'TimeoutError' ||
      e.code === 'ABORT_ERR'
  );
  if (isTimeout) {
    return '请求超时 (TIMEOUT)';
  }

  const code = chain.find((e) => typeof e.code === 'string' && e.code)?.code;
  const host = chain.find((e) => e.hostname || e.host)?.hostname ?? chain.find((e) => e.host)?.host;

  if (code === 'UND_ERR_CONNECT_TIMEOUT' || code === 'ETIMEDOUT') {
    return `连接超时 (${code}${host ? `: ${host}` : ''})`;
  }
  if (code === 'ECONNRESET' || code === 'UND_ERR_SOCKET' || code === 'EPIPE') {
    return `连接被重置/中断 (${code})`;
  }
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') {
    return `DNS 解析失败 (${code}${host ? `: ${host}` : ''})`;
  }
  if (code === 'ECONNREFUSED') {
    return `连接被拒绝 (ECONNREFUSED${host ? `: ${host}` : ''})`;
  }
  if (code && (code.startsWith('CERT_') || code.startsWith('ERR_TLS_') || code === 'DEPTH_ZERO_SELF_SIGNED_CERT')) {
    return `TLS 证书错误 (${code})`;
  }

  const topMsg = (top.message || top.name || 'Error').trim();
  const rootMsg = (root.message || '').trim();

  if (chain.length > 1) {
    const detailParts: string[] = [];
    if (code) detailParts.push(code);
    if (rootMsg && rootMsg !== topMsg) detailParts.push(rootMsg);
    if (detailParts.length > 0) {
      return `${topMsg} (${detailParts.join(': ')})`;
    }
  }

  if (code && !topMsg.includes(code)) {
    return `${topMsg} (${code})`;
  }
  return topMsg;
}

const netProxyAgentCache = new Map<string, ProxyAgent>();

function getNetProxyAgent(proxyUrl: string): ProxyAgent {
  let agent = netProxyAgentCache.get(proxyUrl);
  if (!agent) {
    agent = new ProxyAgent(proxyUrl);
    netProxyAgentCache.set(proxyUrl, agent);
  }
  return agent;
}

export interface TransportFetchOptions {
  headers?: Record<string, string>;
  timeoutMs: number;
  useProxy: boolean;
  config: AppConfig;
}

export async function fetchViaRelay(
  url: string,
  headers: Record<string, string> | undefined,
  timeoutMs: number,
  config: AppConfig
): Promise<Awaited<ReturnType<typeof undiciFetch>>> {
  if (!config.relayUrl) {
    throw new Error('未配置 RELAY_URL');
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs + 5000);
  try {
    const relayHeaders: Record<string, string> = {
      'Content-Type': 'application/json'
    };
    if (config.relaySecret) {
      relayHeaders['X-Relay-Secret'] = config.relaySecret;
    }
    return await undiciFetch(config.relayUrl, {
      method: 'POST',
      headers: relayHeaders,
      body: JSON.stringify({ url, headers: headers || {} }),
      signal: controller.signal
    });
  } finally {
    clearTimeout(timer);
  }
}

export async function fetchWithTransport(
  url: string,
  opts: TransportFetchOptions
): Promise<Awaited<ReturnType<typeof undiciFetch>>> {
  if (opts.useProxy) {
    if (opts.config.relayUrl) {
      return fetchViaRelay(url, opts.headers, opts.timeoutMs, opts.config);
    }
    if (opts.config.outboundProxy) {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), opts.timeoutMs);
      try {
        return await undiciFetch(url, {
          method: 'GET',
          headers: opts.headers,
          redirect: 'follow',
          dispatcher: getNetProxyAgent(opts.config.outboundProxy),
          signal: controller.signal
        });
      } finally {
        clearTimeout(timer);
      }
    }
    throw new Error('已开启「走代理」，但未配置 RELAY_URL 或 OUTBOUND_PROXY');
  }

  await assertSafeUrl(url);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), opts.timeoutMs);
  try {
    return await undiciFetch(url, {
      method: 'GET',
      headers: opts.headers,
      redirect: 'follow',
      signal: controller.signal
    });
  } finally {
    clearTimeout(timer);
  }
}
