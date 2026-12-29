import type {
  CreateFeedInput,
  CreateRuleInput,
  EntryDetail,
  EntryFilter,
  Feed,
  OpmlImportResult,
  RefreshFeedResult,
  Rule,
  RulePreviewResult,
  RuleReplayResult,
  TimelineResponse,
  UpdateFeedInput,
  UpdateRuleInput
} from '@rss-reader/shared';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function request<T>(url: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(url, {
    credentials: 'same-origin',
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(init.headers || {})
    }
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
  return (await res.json()) as T;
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
    request<{ feed: Feed; refresh: RefreshFeedResult }>('/api/feeds', {
      method: 'POST',
      body: JSON.stringify(input)
    }),
  updateFeed: (id: number, input: UpdateFeedInput) =>
    request<Feed>(`/api/feeds/${id}`, {
      method: 'PATCH',
      body: JSON.stringify(input)
    }),
  deleteFeed: (id: number) =>
    request<{ ok: boolean }>(`/api/feeds/${id}`, { method: 'DELETE' }),
  refreshFeed: (id: number) =>
    request<RefreshFeedResult>(`/api/feeds/${id}/refresh`, { method: 'POST' }),
  refreshAllFeeds: () =>
    request<{ results: RefreshFeedResult[] }>('/api/feeds/refresh-all', { method: 'POST' }),
  seedDefaults: () =>
    request<{ added: number; skipped: number }>('/api/feeds/seed-defaults', { method: 'POST' }),
  importOpml: (xml: string) =>
    request<OpmlImportResult>('/api/feeds/import-opml', {
      method: 'POST',
      body: JSON.stringify({ xml })
    }),

  getTimeline: (params: {
    feedId?: number | null;
    filter: EntryFilter;
    q?: string;
    cursor?: string | null;
    limit?: number;
  }) => {
    const qs = new URLSearchParams();
    qs.set('filter', params.filter);
    qs.set('limit', String(params.limit ?? 30));
    if (params.feedId) qs.set('feedId', String(params.feedId));
    if (params.q && params.q.trim()) qs.set('q', params.q.trim());
    if (params.cursor) qs.set('cursor', params.cursor);
    return request<TimelineResponse>(`/api/timeline?${qs.toString()}`);
  },

  getEntry: (id: number) => request<EntryDetail>(`/api/entries/${id}`),
  extractEntry: (id: number) =>
    request<{
      status: 'ok' | 'failed';
      method: string;
      error: string | null;
      extracted_html: string | null;
      plain_text: string;
    }>(`/api/entries/${id}/extract`, { method: 'POST' }),

  updateEntryState: (id: number, patch: { read?: boolean; starred?: boolean }) =>
    request<{ id: number; read: boolean; starred: boolean; updated_at: number }>(
      `/api/entries/${id}/state`,
      { method: 'POST', body: JSON.stringify(patch) }
    ),
  markAllRead: (feedId?: number | null) =>
    request<{ updated: number }>('/api/entries/mark-all-read', {
      method: 'POST',
      body: JSON.stringify(feedId ? { feedId } : {})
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
    request<RuleReplayResult>('/api/rules/replay', { method: 'POST' })
};

export function formatRelativeTime(ts: number): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return '刚刚';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`;
  if (diffSec < 86400 * 7) return `${Math.floor(diffSec / 86400)} 天前`;
  const d = new Date(ts);
  return `${d.getMonth() + 1}/${d.getDate()}`;
}
