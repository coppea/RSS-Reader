export type ContentCleanupMode = 'off' | 'mark' | 'remove';

export interface Feed {
  id: number;
  url: string;
  site_url: string;
  title: string;
  group_name: string;
  icon_url: string | null;
  enabled: boolean;
  poll_interval_sec: number;
  fetch_fulltext_on_ingest: boolean;
  use_proxy: boolean;
  content_cleanup_mode: ContentCleanupMode;
  etag: string | null;
  last_modified: string | null;
  last_fetched_at: number | null;
  next_fetch_at: number;
  consecutive_failures: number;
  last_error: string | null;
  unread_count: number;
  total_count: number;
  created_at: number;
}

export interface CreateFeedInput {
  url: string;
  title?: string;
  group_name?: string;
  poll_interval_sec?: number;
  fetch_fulltext_on_ingest?: boolean;
  use_proxy?: boolean;
  content_cleanup_mode?: ContentCleanupMode;
}

export interface UpdateFeedInput {
  title?: string;
  group_name?: string;
  enabled?: boolean;
  poll_interval_sec?: number;
  fetch_fulltext_on_ingest?: boolean;
  use_proxy?: boolean;
  content_cleanup_mode?: ContentCleanupMode;
}

export type EntryFilter = 'all' | 'unread' | 'starred' | 'hidden';

export type RuleScope = 'global' | 'group' | 'feed';
export type RuleField = 'title' | 'plain_text' | 'author' | 'url' | 'domain' | 'feed_title';
export type RuleOperator = 'contains' | 'not_contains' | 'equals' | 'regex';

export interface RuleCondition {
  field: RuleField;
  op: RuleOperator;
  value: string;
  caseSensitive?: boolean;
}

export interface RuleMatch {
  mode: 'all' | 'any';
  conditions: RuleCondition[];
}

export interface RuleRewrite {
  target: 'title' | 'html';
  pattern: string;
  replacement: string;
  isRegex?: boolean;
}

export interface RuleActions {
  hide?: boolean;
  collapse?: boolean;
  mark_read?: boolean;
  star?: boolean;
  label?: string;
  auto_extract?: boolean;
  skip_ai?: boolean;
  auto_summary?: boolean;
  auto_translate?: boolean;
  rewrites?: RuleRewrite[];
}

export interface RuleHit {
  ruleId: number;
  ruleName: string;
  summary: string[];
}

export interface Rule {
  id: number;
  name: string;
  scope: RuleScope;
  feed_id: number | null;
  group_name: string | null;
  priority: number;
  enabled: boolean;
  match: RuleMatch;
  actions: RuleActions;
  updated_at: number;
}

export interface CreateRuleInput {
  name: string;
  scope: RuleScope;
  feed_id?: number | null;
  group_name?: string | null;
  priority?: number;
  enabled?: boolean;
  match: RuleMatch;
  actions: RuleActions;
  replayAfter?: boolean;
}

export interface UpdateRuleInput {
  name?: string;
  scope?: RuleScope;
  feed_id?: number | null;
  group_name?: string | null;
  priority?: number;
  enabled?: boolean;
  match?: RuleMatch;
  actions?: RuleActions;
  replayAfter?: boolean;
}

export interface RulePreviewSample {
  id: number;
  feed_title: string;
  title: string;
  published_at: number;
}

export interface RulePreviewResult {
  checked: number;
  matched: number;
  samples: RulePreviewSample[];
}

export interface RuleReplayResult {
  processed: number;
  hidden: number;
  collapsed: number;
  labeled: number;
  durationMs: number;
}

export interface EntrySummary {
  id: number;
  feed_id: number;
  feed_title: string;
  feed_site_url: string;
  url: string;
  title: string;
  author: string | null;
  snippet: string;
  published_at: number;
  fetched_at: number;
  updated_at: number;
  read: boolean;
  starred: boolean;
  rule_state: string;
  labels: string[];
  rule_hits: RuleHit[];
  skip_ai: boolean;
  auto_summary: boolean;
  auto_translate: boolean;
  has_video: boolean;
  thumbnail_url: string | null;
  thumbnail_proxy_url: string | null;
  thumbnail_host: string | null;
  extraction_status: 'none' | 'ok' | 'failed';
}

export interface EntryDetail extends EntrySummary {
  feed_html: string;
  extracted_html: string | null;
  plain_text: string;
  extraction_error: string | null;
}

export interface TimelineResponse {
  items: EntrySummary[];
  nextCursor: string | null;
  hasMore: boolean;
  unreadTotal: number;
}

export interface SyncResponse {
  feeds: Feed[];
  entries: EntrySummary[];
  nextSinceTs: number;
  nextSinceId: number;
  hasMore: boolean;
  unreadTotal: number;
  serverTime: number;
}

export interface BatchEntryContentsInput {
  ids: number[];
}

export interface BatchEntryContentsResponse {
  items: EntryDetail[];
  missingIds: number[];
}

export interface HealthResponse {
  ok: boolean;
  uptimeSec: number;
  feedCount: number;
  entryCount: number;
  unreadCount: number;
  dueFeedCount: number;
  timestamp: number;
}

export interface OpmlImportResult {
  added: number;
  skipped: number;
  total: number;
  errors: string[];
}

export interface RefreshFeedResult {
  feedId: number;
  status: 'ok' | 'not_modified' | 'error';
  added: number;
  skipped: number;
  error?: string;
}

export interface ImgHostPolicy {
  host: string;
  need_proxy: boolean;
  referer_mode: 'entry_origin' | 'empty' | 'host_root' | 'custom';
  custom_referer: string | null;
  updated_at: number;
}

// M3: AI Summary & Bilingual Translation
export type AiTranslateProvider = 'bilibili' | 'shared' | 'custom';
export type AiTranslateDisplay = 'bilingual' | 'translated';
export type AiTranslateMode = 'original' | 'bilingual' | 'translated';

export interface AiSettingsPublic {
  summaryBaseUrl: string;
  summaryHasApiKey: boolean;
  summaryApiKeyPreview: string;
  summaryModels: string;
  summaryPromptExtra: string;
  summaryBackground: boolean;
  translateProvider: AiTranslateProvider;
  translateBaseUrl: string;
  translateHasApiKey: boolean;
  translateApiKeyPreview: string;
  translateModel: string;
  targetLang: string;
  defaultTranslateDisplay: AiTranslateDisplay;
}

export interface UpdateAiSettingsInput {
  summaryBaseUrl?: string;
  summaryApiKey?: string;
  clearSummaryApiKey?: boolean;
  summaryModels?: string;
  summaryPromptExtra?: string;
  summaryBackground?: boolean;
  translateProvider?: AiTranslateProvider;
  translateBaseUrl?: string;
  translateApiKey?: string;
  clearTranslateApiKey?: boolean;
  translateModel?: string;
  targetLang?: string;
  defaultTranslateDisplay?: AiTranslateDisplay;
}

export interface AiSummaryPayload {
  markdown: string;
  provider: string;
  model: string;
  cached: boolean;
  createdAt: number;
}

export interface AiTranslationPayload {
  title: string | null;
  blocks: Record<string, string>;
  provider: string;
  model: string;
  lang: string;
  cached: boolean;
  skippedSameLang?: boolean;
  createdAt: number;
}

export interface AiEntryCacheResponse {
  summary: AiSummaryPayload | null;
  translation: AiTranslationPayload | null;
}

export interface AiTestResult {
  ok: boolean;
  channel: 'summary' | 'translate';
  model?: string;
  latencyMs: number;
  sample?: string;
  error?: string;
}

// Data Governance & Maintenance
export interface RetentionStatus {
  retentionDays: number;
  lastPurgeAt: number | null;
  totalEntries: number;
  starredEntries: number;
  expirableEntries: number;
}

export interface PurgeResult {
  deleted: number;
  remaining: number;
  retentionDays: number;
  ranAt: number;
}

export interface BatchEntryStateInput {
  ids: number[];
  read?: boolean;
  starred?: boolean;
}

export interface BatchEntryStateResponse {
  updated: number;
  ids: number[];
}
