import crypto from 'node:crypto';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { AiTranslateProvider } from './types.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const projectRoot = path.resolve(__dirname, '../..');

export interface AppConfig {
  port: number;
  dataDir: string;
  dbPath: string;
  appToken: string;
  hmacSecret: string;
  imgProxyBaseUrl: string | null;
  outboundProxy: string | null;
  relayUrl: string | null;
  relaySecret: string | null;
  pollTickSec: number;
  fetchConcurrency: number;
  isProduction: boolean;
  aiBaseUrl: string;
  aiApiKey: string;
  aiModels: string;
  aiTranslateProvider: AiTranslateProvider;
  aiTranslateBaseUrl: string;
  aiTranslateApiKey: string;
  aiTranslateModel: string;
  aiTargetLang: string;
}

export function normalizeImgProxyBaseUrl(raw: string | null | undefined): string | null {
  const trimmed = (raw ?? '').trim();
  if (!trimmed) return null;
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error('IMG_PROXY_BASE_URL must be a valid http(s) origin URL');
  }
  if ((parsed.protocol !== 'http:' && parsed.protocol !== 'https:') || parsed.username || parsed.password) {
    throw new Error('IMG_PROXY_BASE_URL must be a valid http(s) origin URL');
  }
  let cleanPath = parsed.pathname.replace(/\/+$/, '');
  if (cleanPath === '/img' || cleanPath.endsWith('/img')) {
    cleanPath = cleanPath.slice(0, -4).replace(/\/+$/, '');
  }
  return `${parsed.origin}${cleanPath}`;
}

export function loadConfig(overrides: Partial<AppConfig> = {}): AppConfig {
  const isProduction = process.env.NODE_ENV === 'production';
  const rawToken = (overrides.appToken ?? process.env.APP_TOKEN ?? '').trim();

  if (isProduction && !rawToken) {
    throw new Error('APP_TOKEN environment variable is required in production');
  }

  const appToken = rawToken || 'dev-token';
  if (!rawToken && !isProduction) {
    console.warn('[config] APP_TOKEN not set; using default "dev-token" for non-production.');
  }

  const rawSecret = (overrides.hmacSecret ?? process.env.HMAC_SECRET ?? '').trim();
  const imgProxyBaseUrl = normalizeImgProxyBaseUrl(overrides.imgProxyBaseUrl ?? process.env.IMG_PROXY_BASE_URL ?? '');

  if (imgProxyBaseUrl && !rawSecret) {
    throw new Error('HMAC_SECRET is required when IMG_PROXY_BASE_URL is set');
  }

  const hmacSecret = rawSecret || crypto.createHash('sha256').update(`rss-reader-hmac:${appToken}`).digest('hex');

  const dataDir = path.resolve(overrides.dataDir ?? process.env.DATA_DIR ?? path.join(projectRoot, 'data'));
  const dbPath = overrides.dbPath ?? path.join(dataDir, 'rss.db');

  const outboundProxy = (overrides.outboundProxy ?? process.env.OUTBOUND_PROXY ?? '').trim() || null;
  const relayUrl = (overrides.relayUrl ?? process.env.RELAY_URL ?? '').trim() || null;
  const relaySecret = (overrides.relaySecret ?? process.env.RELAY_SECRET ?? '').trim() || null;

  const rawTranslateProvider = (overrides.aiTranslateProvider ?? process.env.AI_TRANSLATE_PROVIDER ?? 'bilibili').trim();
  const aiTranslateProvider: AiTranslateProvider =
    rawTranslateProvider === 'shared' || rawTranslateProvider === 'custom' ? rawTranslateProvider : 'bilibili';

  return {
    port: Number(overrides.port ?? process.env.PORT ?? 3000),
    dataDir,
    dbPath,
    appToken,
    hmacSecret,
    imgProxyBaseUrl,
    outboundProxy,
    relayUrl,
    relaySecret,
    pollTickSec: Math.max(10, Number(overrides.pollTickSec ?? process.env.POLL_TICK_SEC ?? 45)),
    fetchConcurrency: Math.max(1, Math.min(16, Number(overrides.fetchConcurrency ?? process.env.FETCH_CONCURRENCY ?? 4))),
    isProduction,
    aiBaseUrl: (overrides.aiBaseUrl ?? process.env.AI_BASE_URL ?? '').trim(),
    aiApiKey: (overrides.aiApiKey ?? process.env.AI_API_KEY ?? '').trim(),
    aiModels: (overrides.aiModels ?? process.env.AI_MODELS ?? process.env.AI_MODEL ?? '').trim(),
    aiTranslateProvider,
    aiTranslateBaseUrl: (overrides.aiTranslateBaseUrl ?? process.env.AI_TRANSLATE_BASE_URL ?? 'https://index-translate.bilibili.com/v1').trim(),
    aiTranslateApiKey: (overrides.aiTranslateApiKey ?? process.env.AI_TRANSLATE_API_KEY ?? '').trim(),
    aiTranslateModel: (overrides.aiTranslateModel ?? process.env.AI_TRANSLATE_MODEL ?? 'Index-Translate-9B').trim(),
    aiTargetLang: (overrides.aiTargetLang ?? process.env.AI_TARGET_LANG ?? 'zh-CN').trim()
  };
}
