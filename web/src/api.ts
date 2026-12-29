import type {
  AiEntryCacheResponse,
  AiSettingsPublic,
  AiTestResult,
  BatchEntryStateInput,
  BatchEntryStateResponse,
  CreateFeedInput,
  CreateRuleInput,
  EntryDetail,
  EntryFilter,
  Feed,
  OpmlImportResult,
  PurgeResult,
  RefreshFeedResult,
  RetentionStatus,
  Rule,
  RulePreviewResult,
  RuleReplayResult,
  SaveUrlInput,
  SaveUrlResponse,
  TimelineResponse,
  UpdateAiSettingsInput,
  UpdateFeedInput,
  UpdateRuleInput
} from '@rss-reader/shared';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function fetchWithTimeout(
  url: string,
  init: RequestInit = {},
  timeoutMs = 20_000
): Promise<Response> {
  const ctrl = new AbortController();
  let timedOut = false;
  const callerSignal = init.signal;

  const onCallerAbort = () => ctrl.abort(callerSignal?.reason);
  if (callerSignal) {
    if (callerSignal.aborted) {
      throw callerSignal.reason ?? new DOMException('Aborted', 'AbortError');
    }
    callerSignal.addEventListener('abort', onCallerAbort, { once: true });
  }

  const timer = setTimeout(() => {
    timedOut = true;
    ctrl.abort();
  }, timeoutMs);

  try {
    return await fetch(url, {
      credentials: 'same-origin',
      ...init,
      signal: ctrl.signal
    });
  } catch (err) {
    if (timedOut) {
      throw new Error('请求超时，请检查网络或重试');
    }
    throw err;
  } finally {
    clearTimeout(timer);
    if (callerSignal) {
      callerSignal.removeEventListener('abort', onCallerAbort);
    }
  }
}

async function request<T>(url: string, init: RequestInit = {}, timeoutMs = 20_000): Promise<T> {
  const res = await fetchWithTimeout(
    url,
    {
      ...init,
      headers: {
        'Content-Type': 'application/json',
        ...(init.headers || {})
      }
    },
    timeoutMs
  );
  if (!res.ok) {
    let message = `HTTP ${res.status}`;
    try {
      const data = (await res.json()) as { error?: string };
      if (data.error) message = data.error;
    } catch {
      // ignore json parse failure
    }
    throw new ApiError(res.status, message);
  }
  return (await res.json()) as T;
}

const ENTRY_CACHE_MAX = 20;
const entryDetailCache = new Map<number, EntryDetail>();

export function getCachedEntry(id: number): EntryDetail | null {
  const hit = entryDetailCache.get(id);
  if (!hit) return null;
  entryDetailCache.delete(id);
  entryDetailCache.set(id, hit);
  return hit;
}

export function setCachedEntry(detail: EntryDetail): void {
  entryDetailCache.delete(detail.id);
  entryDetailCache.set(detail.id, detail);
  if (entryDetailCache.size > ENTRY_CACHE_MAX) {
    const oldest = entryDetailCache.keys().next().value;
    if (oldest !== undefined) entryDetailCache.delete(oldest);
  }
}

export function patchCachedEntry(id: number, patch: Partial<EntryDetail>): void {
  const cur = entryDetailCache.get(id);
  if (cur) entryDetailCache.set(id, { ...cur, ...patch });
}

export function clearEntryCache(): void {
  entryDetailCache.clear();
}

export const api = {
  checkSession: () => request<{ authenticated: boolean }>('/api/session'),
  login: (token: string) =>
    request<{ authenticated: boolean }>('/api/session', {
      method: 'POST',
      body: JSON.stringify({ token })
    }),
  logout: () => request<{ authenticated: boolean }>('/api/session', { method: 'DELETE' }),

  listFeeds: () => request<Feed[]>('/api/feeds'),
  createFeed: (input: CreateFeedInput) =>
    request<{ feed: Feed; refresh: RefreshFeedResult }>(
      '/api/feeds',
      {
        method: 'POST',
        body: JSON.stringify(input)
      },
      60_000
    ),
  updateFeed: (id: number, input: UpdateFeedInput) =>
    request<Feed>(`/api/feeds/${id}`, {
      method: 'PATCH',
      body: JSON.stringify(input)
    }),
  deleteFeed: (id: number) =>
    request<{ ok: boolean }>(`/api/feeds/${id}`, { method: 'DELETE' }),
  refreshFeed: (id: number) =>
    request<RefreshFeedResult>(`/api/feeds/${id}/refresh`, { method: 'POST' }, 60_000),
  refreshAllFeeds: () =>
    request<{ results: RefreshFeedResult[] }>('/api/feeds/refresh-all', { method: 'POST' }, 90_000),
  seedDefaults: () =>
    request<{ added: number; skipped: number }>('/api/feeds/seed-defaults', { method: 'POST' }),
  importOpml: (xml: string) =>
    request<OpmlImportResult>(
      '/api/feeds/import-opml',
      {
        method: 'POST',
        body: JSON.stringify({ xml })
      },
      60_000
    ),
  exportOpml: async (): Promise<string> => {
    const res = await fetchWithTimeout('/api/feeds/export-opml', {}, 30_000);
    if (!res.ok) throw new ApiError(res.status, `HTTP ${res.status}`);
    return res.text();
  },

  getRetentionStatus: () => request<RetentionStatus>('/api/maintenance/retention'),
  updateRetentionDays: (retentionDays: number) =>
    request<RetentionStatus>('/api/maintenance/retention', {
      method: 'PUT',
      body: JSON.stringify({ retentionDays })
    }),
  purgeOldEntries: (retentionDays?: number) =>
    request<PurgeResult>(
      '/api/maintenance/purge',
      {
        method: 'POST',
        body: JSON.stringify(retentionDays !== undefined ? { retentionDays } : {})
      },
      60_000
    ),

  getTimeline: (
    params: {
      feedId?: number | null;
      group?: string | null;
      label?: string | null;
      filter: EntryFilter;
      q?: string;
      cursor?: string | null;
      limit?: number;
    },
    signal?: AbortSignal
  ) => {
    const qs = new URLSearchParams();
    qs.set('filter', params.filter);
    qs.set('limit', String(params.limit ?? 30));
    if (params.feedId) qs.set('feedId', String(params.feedId));
    if (params.group && params.group.trim()) qs.set('group', params.group.trim());
    if (params.label && params.label.trim()) qs.set('label', params.label.trim());
    if (params.q && params.q.trim()) qs.set('q', params.q.trim());
    if (params.cursor) qs.set('cursor', params.cursor);
    return request<TimelineResponse>(`/api/timeline?${qs.toString()}`, { signal });
  },

  getEntry: (id: number, signal?: AbortSignal) =>
    request<EntryDetail>(`/api/entries/${id}`, { signal }),
  extractEntry: (id: number) =>
    request<{
      status: 'ok' | 'failed';
      method: string;
      error: string | null;
      extracted_html: string | null;
      plain_text: string;
    }>(`/api/entries/${id}/extract`, { method: 'POST' }, 60_000),

  updateEntryState: (id: number, patch: { read?: boolean; starred?: boolean }) =>
    request<{ id: number; read: boolean; starred: boolean; updated_at: number }>(
      `/api/entries/${id}/state`,
      { method: 'POST', body: JSON.stringify(patch) }
    ),
  saveUrl: (input: SaveUrlInput) =>
    request<SaveUrlResponse>(
      '/api/entries/save-url',
      {
        method: 'POST',
        body: JSON.stringify(input)
      },
      60_000
    ),
  batchEntryState: (input: BatchEntryStateInput) =>
    request<BatchEntryStateResponse>('/api/entries/batch-state', {
      method: 'POST',
      body: JSON.stringify(input)
    }),
  markAllRead: (opts?: { feedId?: number | null; group?: string | null }) =>
    request<{ updated: number }>('/api/entries/mark-all-read', {
      method: 'POST',
      body: JSON.stringify({
        ...(opts?.feedId ? { feedId: opts.feedId } : {}),
        ...(opts?.group ? { group: opts.group } : {})
      })
    }),

  reportImgHost: (host: string) =>
    request<{ ok: boolean; host: string }>('/api/img-hosts/report', {
      method: 'POST',
      body: JSON.stringify({ host })
    }).catch(() => undefined),

  listRules: () => request<Rule[]>('/api/rules'),
  createRule: (input: CreateRuleInput) =>
    request<{ rule: Rule; replay: RuleReplayResult | null }>('/api/rules', {
      method: 'POST',
      body: JSON.stringify(input)
    }),
  updateRule: (id: number, input: UpdateRuleInput) =>
    request<{ rule: Rule; replay: RuleReplayResult | null }>(`/api/rules/${id}`, {
      method: 'PATCH',
      body: JSON.stringify(input)
    }),
  deleteRule: (id: number, replay = true) =>
    request<{ ok: boolean; replay: RuleReplayResult | null }>(`/api/rules/${id}?replay=${replay ? '1' : '0'}`, {
      method: 'DELETE'
    }),
  previewRule: (input: CreateRuleInput) =>
    request<RulePreviewResult>('/api/rules/preview', {
      method: 'POST',
      body: JSON.stringify(input)
    }),
  replayRules: () =>
    request<RuleReplayResult>('/api/rules/replay', { method: 'POST' }, 60_000),

  // M3 AI endpoints
  getAiSettings: () => request<AiSettingsPublic>('/api/ai/settings'),
  updateAiSettings: (input: UpdateAiSettingsInput) =>
    request<AiSettingsPublic>('/api/ai/settings', {
      method: 'PUT',
      body: JSON.stringify(input)
    }),
  testAiChannel: (channel: 'summary' | 'translate') =>
    request<AiTestResult>(
      '/api/ai/test',
      {
        method: 'POST',
        body: JSON.stringify({ channel })
      },
      60_000
    ),
  getEntryAiCache: (id: number, sourceMode: 'feed' | 'extracted', lang?: string) => {
    const qs = new URLSearchParams({ sourceMode });
    if (lang) qs.set('lang', lang);
    return request<AiEntryCacheResponse>(`/api/entries/${id}/ai/cache?${qs.toString()}`);
  }
};

export async function streamPostSse(
  url: string,
  body: unknown,
  onEvent: (event: string, data: unknown) => void,
  signal?: AbortSignal
): Promise<void> {
  const res = await fetch(url, {
    method: 'POST',
    credentials: 'same-origin',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream'
    },
    body: JSON.stringify(body),
    signal
  });

  if (!res.ok) {
    let message = `HTTP ${res.status}`;
    try {
      const data = (await res.json()) as { error?: string };
      if (data.error) message = data.error;
    } catch {
      // ignore json parse failure
    }
    throw new ApiError(res.status, message);
  }

  if (!res.body) {
    throw new Error('响应流为空');
  }

  const reader = res.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';

  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');

    let sepIdx: number;
    while ((sepIdx = buffer.indexOf('\n\n')) !== -1) {
      const frame = buffer.slice(0, sepIdx);
      buffer = buffer.slice(sepIdx + 2);
      if (!frame.trim()) continue;

      let eventName = 'message';
      const dataLines: string[] = [];
      for (const line of frame.split('\n')) {
        if (line.startsWith('event:')) {
          eventName = line.slice(6).trim();
        } else if (line.startsWith('data:')) {
          dataLines.push(line.slice(5).trimStart());
        }
      }
      if (dataLines.length === 0) continue;
      const rawData = dataLines.join('\n');
      let parsed: unknown = rawData;
      try {
        parsed = JSON.parse(rawData);
      } catch {
        // keep raw string
      }
      onEvent(eventName, parsed);
    }
  }
}

export function formatRelativeTime(ts: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return '刚刚';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`;
  if (diffSec < 86400 * 7) return `${Math.floor(diffSec / 86400)} 天前`;
  const d = new Date(ts);
  return `${d.getMonth() + 1}/${d.getDate()}`;
}
