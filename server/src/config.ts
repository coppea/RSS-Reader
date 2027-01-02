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
  outboundProxy: string | null;
  relayUrl: string | null;
  relaySecret: string | null;
  /** 追加到内置种子之外的 RSSHub 实例地址（环境变量 RSSHUB_INSTANCES，逗号分隔） */
  rsshubInstances: string[];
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
  imgCacheDir: string | null;
  imgCacheMaxBytes: number;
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
  const hmacSecret = rawSecret || crypto.createHash('sha256').update(`rss-reader-hmac:${appToken}`).digest('hex');

  const dataDir = path.resolve(overrides.dataDir ?? process.env.DATA_DIR ?? path.join(projectRoot, 'data'));
  const dbPath = overrides.dbPath ?? path.join(dataDir, 'rss.db');

  const outboundProxy = (overrides.outboundProxy ?? process.env.OUTBOUND_PROXY ?? '').trim() || null;
  const relayUrl = (overrides.relayUrl ?? process.env.RELAY_URL ?? '').trim() || null;
  const relaySecret = (overrides.relaySecret ?? process.env.RELAY_SECRET ?? '').trim() || null;
  const rsshubInstances = (
    overrides.rsshubInstances ?? (process.env.RSSHUB_INSTANCES ?? '').split(',')
  )
    .map((s) => s.trim().replace(/\/+$/, ''))
    .filter((s) => /^https?:\/\//i.test(s));

  const rawTranslateProvider = (overrides.aiTranslateProvider ?? process.env.AI_TRANSLATE_PROVIDER ?? 'bilibili').trim();
  const aiTranslateProvider: AiTranslateProvider =
    rawTranslateProvider === 'shared' || rawTranslateProvider === 'custom' ? rawTranslateProvider : 'bilibili';

  const rawImgCacheDir = overrides.imgCacheDir !== undefined ? overrides.imgCacheDir : process.env.IMG_CACHE_DIR;
  const imgCacheDir =
    rawImgCacheDir === null
      ? null
      : typeof rawImgCacheDir === 'string' && rawImgCacheDir.trim()
        ? path.resolve(rawImgCacheDir.trim())
        : dbPath === ':memory:'
          ? null
          : path.join(dataDir, 'img-cache');
  const rawImgCacheMaxBytes = Number(overrides.imgCacheMaxBytes ?? process.env.IMG_CACHE_MAX_BYTES ?? 128 * 1024 * 1024);
  const imgCacheMaxBytes = Number.isFinite(rawImgCacheMaxBytes) && rawImgCacheMaxBytes > 0
    ? Math.trunc(rawImgCacheMaxBytes)
    : 128 * 1024 * 1024;

  return {
    port: Number(overrides.port ?? process.env.PORT ?? 3000),
    dataDir,
    dbPath,
    appToken,
    hmacSecret,
    outboundProxy,
    relayUrl,
    relaySecret,
    rsshubInstances,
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
    aiTargetLang: (overrides.aiTargetLang ?? process.env.AI_TARGET_LANG ?? 'zh-CN').trim(),
    imgCacheDir,
    imgCacheMaxBytes
  };
}
