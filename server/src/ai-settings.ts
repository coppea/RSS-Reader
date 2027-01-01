import type {
  AiSettingsPublic,
  AiTranslateDisplay,
  AiTranslateProvider,
  UpdateAiSettingsInput
} from './types.js';
import type { AppConfig } from './config.js';
import type { RssDatabase } from './db.js';

export const BILIBILI_TRANSLATE_BASE_URL = 'https://index-translate.bilibili.com/v1';
export const DEFAULT_TRANSLATE_MODEL = 'Index-Translate-9B';
const AI_SETTINGS_KEY = 'ai_settings';

export interface EffectiveAiSettings {
  summaryBaseUrl: string;
  summaryApiKey: string;
  summaryModels: string;
  summaryPromptExtra: string;
  summaryBackground: boolean;
  translateProvider: AiTranslateProvider;
  translateBaseUrl: string;
  translateApiKey: string;
  translateModel: string;
  targetLang: string;
  defaultTranslateDisplay: AiTranslateDisplay;
}

interface StoredAiSettings {
  summaryBaseUrl?: string;
  summaryApiKey?: string;
  summaryModels?: string;
  summaryPromptExtra?: string;
  summaryBackground?: boolean;
  translateProvider?: AiTranslateProvider;
  translateBaseUrl?: string;
  translateApiKey?: string;
  translateModel?: string;
  targetLang?: string;
  defaultTranslateDisplay?: AiTranslateDisplay;
}

function normalizeBaseUrl(raw: string): string {
  return raw.trim().replace(/\/+$/, '');
}

function normalizeProvider(raw: unknown, fallback: AiTranslateProvider): AiTranslateProvider {
  if (raw === 'bilibili' || raw === 'shared' || raw === 'custom') return raw;
  return fallback;
}

function normalizeDisplay(raw: unknown, fallback: AiTranslateDisplay): AiTranslateDisplay {
  if (raw === 'bilingual' || raw === 'translated') return raw;
  return fallback;
}

export function maskApiKey(key: string): string {
  const trimmed = key.trim();
  if (!trimmed) return '';
  if (trimmed.length <= 8) return '***';
  return `${trimmed.slice(0, 4)}***${trimmed.slice(-4)}`;
}

function readStoredSettings(db: RssDatabase): StoredAiSettings {
  const row = db.prepare('SELECT value FROM settings WHERE key = ?').get(AI_SETTINGS_KEY) as
    | { value: string }
    | undefined;
  if (!row?.value) return {};
  try {
    const parsed = JSON.parse(row.value) as StoredAiSettings;
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

export function loadEffectiveAiSettings(db: RssDatabase, config: AppConfig): EffectiveAiSettings {
  const stored = readStoredSettings(db);
  return {
    summaryBaseUrl: normalizeBaseUrl(stored.summaryBaseUrl ?? config.aiBaseUrl ?? ''),
    summaryApiKey: (stored.summaryApiKey ?? config.aiApiKey ?? '').trim(),
    summaryModels: (stored.summaryModels ?? config.aiModels ?? '').trim(),
    summaryPromptExtra: (stored.summaryPromptExtra ?? '').trim(),
    summaryBackground: stored.summaryBackground === true,
    translateProvider: normalizeProvider(stored.translateProvider, config.aiTranslateProvider || 'bilibili'),
    translateBaseUrl: normalizeBaseUrl(
      stored.translateBaseUrl ?? config.aiTranslateBaseUrl ?? BILIBILI_TRANSLATE_BASE_URL
    ),
    translateApiKey: (stored.translateApiKey ?? config.aiTranslateApiKey ?? '').trim(),
    translateModel: (stored.translateModel ?? config.aiTranslateModel ?? DEFAULT_TRANSLATE_MODEL).trim(),
    targetLang: (stored.targetLang ?? config.aiTargetLang ?? 'zh-CN').trim() || 'zh-CN',
    defaultTranslateDisplay: normalizeDisplay(stored.defaultTranslateDisplay, 'bilingual')
  };
}

export function toPublicAiSettings(effective: EffectiveAiSettings): AiSettingsPublic {
  return {
    summaryBaseUrl: effective.summaryBaseUrl,
    summaryHasApiKey: Boolean(effective.summaryApiKey),
    summaryApiKeyPreview: maskApiKey(effective.summaryApiKey),
    summaryModels: effective.summaryModels,
    summaryPromptExtra: effective.summaryPromptExtra,
    summaryBackground: effective.summaryBackground,
    translateProvider: effective.translateProvider,
    translateBaseUrl: effective.translateBaseUrl,
    translateHasApiKey: Boolean(effective.translateApiKey),
    translateApiKeyPreview: maskApiKey(effective.translateApiKey),
    translateModel: effective.translateModel,
    targetLang: effective.targetLang,
    defaultTranslateDisplay: effective.defaultTranslateDisplay
  };
}

export function saveAiSettings(
  db: RssDatabase,
  config: AppConfig,
  patch: UpdateAiSettingsInput
): AiSettingsPublic {
  const existingStored = readStoredSettings(db);
  const next: StoredAiSettings = { ...existingStored };

  if (patch.summaryBaseUrl !== undefined) {
    next.summaryBaseUrl = normalizeBaseUrl(String(patch.summaryBaseUrl));
  }
  if (patch.summaryModels !== undefined) {
    next.summaryModels = String(patch.summaryModels).trim();
  }
  if (patch.summaryPromptExtra !== undefined) {
    next.summaryPromptExtra = String(patch.summaryPromptExtra).trim().slice(0, 1000);
  }
  if (patch.summaryBackground !== undefined) {
    next.summaryBackground = patch.summaryBackground === true;
  }
  if (patch.clearSummaryApiKey) {
    next.summaryApiKey = '';
  } else if (typeof patch.summaryApiKey === 'string' && patch.summaryApiKey.trim()) {
    next.summaryApiKey = patch.summaryApiKey.trim();
  }

  if (patch.translateProvider !== undefined) {
    next.translateProvider = normalizeProvider(patch.translateProvider, 'bilibili');
  }
  if (patch.translateBaseUrl !== undefined) {
    next.translateBaseUrl = normalizeBaseUrl(String(patch.translateBaseUrl)) || BILIBILI_TRANSLATE_BASE_URL;
  }
  if (patch.translateModel !== undefined) {
    next.translateModel = String(patch.translateModel).trim() || DEFAULT_TRANSLATE_MODEL;
  }
  if (patch.clearTranslateApiKey) {
    next.translateApiKey = '';
  } else if (typeof patch.translateApiKey === 'string' && patch.translateApiKey.trim()) {
    next.translateApiKey = patch.translateApiKey.trim();
  }

  if (typeof patch.targetLang === 'string' && patch.targetLang.trim()) {
    next.targetLang = patch.targetLang.trim();
  }
  if (patch.defaultTranslateDisplay !== undefined) {
    next.defaultTranslateDisplay = normalizeDisplay(patch.defaultTranslateDisplay, 'bilingual');
  }

  db.prepare(`
    INSERT INTO settings (key, value) VALUES (?, ?)
    ON CONFLICT(key) DO UPDATE SET value = excluded.value
  `).run(AI_SETTINGS_KEY, JSON.stringify(next));

  return toPublicAiSettings(loadEffectiveAiSettings(db, config));
}
