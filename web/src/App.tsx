import { useCallback, useEffect, useRef, useState } from 'react';
import type { EntryFilter, EntrySummary, Feed, Rule } from '@rss-reader/shared';
import { api, ApiError, formatRelativeTime } from './api';
import { LoginView } from './components/LoginView';
import { ArticleSheet } from './components/ArticleSheet';
import { FeedsSheet } from './components/FeedsSheet';
import { RulesSheet } from './components/RulesSheet';
import { AiSettingsSheet } from './components/AiSettingsSheet';

export default function App() {
  const [auth, setAuth] = useState<'checking' | 'in' | 'out'>('checking');
  const [feeds, setFeeds] = useState<Feed[]>([]);
  const [rules, setRules] = useState<Rule[]>([]);
  const [items, setItems] = useState<EntrySummary[]>([]);
  const [filter, setFilter] = useState<EntryFilter>('all');
  const [selectedFeedId, setSelectedFeedId] = useState<number | null>(null);
  const [searchInput, setSearchInput] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [unreadTotal, setUnreadTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [refreshing, setRefreshing] = useState(false);

  const [openArticleId, setOpenArticleId] = useState<number | null>(null);
  const [feedsOpen, setFeedsOpen] = useState(false);
  const [rulesOpen, setRulesOpen] = useState(false);
  const [aiSettingsOpen, setAiSettingsOpen] = useState(false);
  const [defaultTranslateDisplay, setDefaultTranslateDisplay] = useState<'bilingual' | 'translated'>('bilingual');
  const [expandedCollapsedIds, setExpandedCollapsedIds] = useState<Set<number>>(new Set());
  const savedScrollYRef = useRef(0);
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToast(null), 2600);
  }, []);

  useEffect(() => {
    api.checkSession()
      .then((res) => setAuth(res.authenticated ? 'in' : 'out'))
      .catch(() => setAuth('out'));
  }, []);

  const loadFeeds = useCallback(async () => {
    try {
      const list = await api.listFeeds();
      setFeeds(list);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) setAuth('out');
    }
  }, []);

  const loadRules = useCallback(async () => {
    try {
      const list = await api.listRules();
      setRules(list);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) setAuth('out');
    }
  }, []);

  const loadTimeline = useCallback(
    async (opts: { reset: boolean; cursor?: string | null }) => {
      if (opts.reset) setLoading(true);
      else setLoadingMore(true);

      try {
        const res = await api.getTimeline({
          feedId: selectedFeedId,
          filter,
          q: searchQuery,
          cursor: opts.reset ? null : opts.cursor
        });
        setItems((prev) => (opts.reset ? res.items : [...prev, ...res.items]));
        setNextCursor(res.nextCursor);
        setHasMore(res.hasMore);
        setUnreadTotal(res.unreadTotal);
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          setAuth('out');
        } else {
          showToast(err instanceof Error ? err.message : '加载时间线失败');
        }
      } finally {
        setLoading(false);
        setLoadingMore(false);
      }
    },
    [selectedFeedId, filter, searchQuery, showToast]
  );

  useEffect(() => {
    if (auth !== 'in') return;
    void loadFeeds();
    void loadRules();
    void api.getAiSettings()
      .then((s) => setDefaultTranslateDisplay(s.defaultTranslateDisplay))
      .catch(() => undefined);
  }, [auth, loadFeeds, loadRules]);

  useEffect(() => {
    if (auth !== 'in') return;
    void loadTimeline({ reset: true });
  }, [auth, loadTimeline]);

  useEffect(() => {
    const t = window.setTimeout(() => setSearchQuery(searchInput.trim()), 280);
    return () => window.clearTimeout(t);
  }, [searchInput]);

  useEffect(() => {
    const anyOpen = openArticleId !== null || feedsOpen || rulesOpen || aiSettingsOpen;
    document.body.classList.toggle('sheet-open', anyOpen);
  }, [openArticleId, feedsOpen, rulesOpen, aiSettingsOpen]);

  useEffect(() => {
    function onPopState(e: PopStateEvent) {
      const state = e.state as { view?: string; id?: number } | null;
      if (state?.view === 'article' && state.id) {
        setFeedsOpen(false);
        setRulesOpen(false);
        setAiSettingsOpen(false);
        setOpenArticleId(state.id);
      } else if (state?.view === 'feeds') {
        setOpenArticleId(null);
        setRulesOpen(false);
        setAiSettingsOpen(false);
        setFeedsOpen(true);
      } else if (state?.view === 'rules') {
        setOpenArticleId(null);
        setFeedsOpen(false);
        setAiSettingsOpen(false);
        setRulesOpen(true);
      } else if (state?.view === 'ai') {
        setOpenArticleId(null);
        setFeedsOpen(false);
        setRulesOpen(false);
        setAiSettingsOpen(true);
      } else {
        setOpenArticleId(null);
        setFeedsOpen(false);
        setRulesOpen(false);
        setAiSettingsOpen(false);
        requestAnimationFrame(() => {
          window.scrollTo(0, savedScrollYRef.current);
        });
      }
    }
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, []);

  function snapshotScroll() {
    if (openArticleId === null && !feedsOpen && !rulesOpen && !aiSettingsOpen) {
      savedScrollYRef.current = window.scrollY;
    }
  }

  function handleOpenArticle(id: number) {
    snapshotScroll();
    setFeedsOpen(false);
    setRulesOpen(false);
    setAiSettingsOpen(false);
    setOpenArticleId(id);
    history.pushState({ view: 'article', id }, '', `#entry-${id}`);
  }

  function handleOpenFeeds() {
    snapshotScroll();
    setOpenArticleId(null);
    setRulesOpen(false);
    setAiSettingsOpen(false);
    setFeedsOpen(true);
    history.pushState({ view: 'feeds' }, '', '#feeds');
  }

  function handleOpenRules() {
    snapshotScroll();
    setOpenArticleId(null);
    setFeedsOpen(false);
    setAiSettingsOpen(false);
    setRulesOpen(true);
    void loadRules();
    history.pushState({ view: 'rules' }, '', '#rules');
  }

  function handleOpenAiSettings() {
    snapshotScroll();
    setOpenArticleId(null);
    setFeedsOpen(false);
    setRulesOpen(false);
    setAiSettingsOpen(true);
    history.pushState({ view: 'ai' }, '', '#ai');
  }

  function handleCloseSheet() {
    const state = history.state as { view?: string } | null;
    if (
      state?.view === 'article' ||
      state?.view === 'feeds' ||
      state?.view === 'rules' ||
      state?.view === 'ai'
    ) {
      history.back();
    } else {
      setOpenArticleId(null);
      setFeedsOpen(false);
      setRulesOpen(false);
      setAiSettingsOpen(false);
      requestAnimationFrame(() => window.scrollTo(0, savedScrollYRef.current));
    }
  }

  function handleEntryStateChange(id: number, patch: { read?: boolean; starred?: boolean }) {
    setItems((prev) =>
      prev.map((it) => {
        if (it.id !== id) return it;
        const wasRead = it.read;
        const nextRead = patch.read ?? it.read;
        if (wasRead !== nextRead) {
          setUnreadTotal((u) => Math.max(0, u + (nextRead ? -1 : 1)));
        }
        return { ...it, ...patch };
      })
    );
    void loadFeeds();
  }

  async function handleRefresh() {
    setRefreshing(true);
    try {
      const res = await api.refreshAllFeeds();
      const added = res.results.reduce((s, r) => s + r.added, 0);
      await loadFeeds();
      await loadTimeline({ reset: true });
      showToast(added > 0 ? `刷新完成，新增 ${added} 条` : '已是最新');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '刷新失败');
    } finally {
      setRefreshing(false);
    }
  }

  async function handleMarkAllRead() {
    try {
      const res = await api.markAllRead(selectedFeedId);
      await loadFeeds();
      await loadTimeline({ reset: true });
      showToast(`已将 ${res.updated} 条标为已读`);
    } catch {
      showToast('操作失败');
    }
  }

  async function handleLogout() {
    await api.logout();
    setFeedsOpen(false);
    setRulesOpen(false);
    setAiSettingsOpen(false);
    setOpenArticleId(null);
    setAuth('out');
  }

  if (auth === 'checking') {
    return <div className="login-page">加载中…</div>;
  }

  if (auth === 'out') {
    return <LoginView onSuccess={() => setAuth('in')} />;
  }

  const selectedFeed = feeds.find((f) => f.id === selectedFeedId) || null;

  return (
    <div className="app-shell">
      <header className="app-header">
        <div className="header-inner">
          <div className="brand">
            <img src="/icon-192.png" alt="RSS" className="brand-icon" width={26} height={26} />
            <h1>{selectedFeed ? selectedFeed.title : '全部订阅'}</h1>
            <span className="unread-pill">{unreadTotal}</span>
          </div>
          <div className="header-actions">
            <button type="button" className="icon-btn" onClick={handleRefresh} disabled={refreshing}>
              {refreshing ? '…' : '刷新'}
            </button>
            <button type="button" className="icon-btn" onClick={handleOpenAiSettings}>
              AI
            </button>
            <button type="button" className="icon-btn" onClick={handleOpenRules}>
              规则
            </button>
            <button type="button" className="icon-btn icon-btn-primary" onClick={handleOpenFeeds}>
              源
            </button>
          </div>
        </div>

        <div className="toolbar">
          <div className="filter-tabs">
            {(['all', 'unread', 'starred', 'hidden'] as EntryFilter[]).map((f) => (
              <button
                key={f}
                type="button"
                className={`tab-chip ${filter === f ? 'active' : ''}`}
                onClick={() => setFilter(f)}
              >
                {f === 'all' ? '全部' : f === 'unread' ? '未读' : f === 'starred' ? '星标' : '隐藏'}
              </button>
            ))}
          </div>
          <input
            type="search"
            className="search-input"
            placeholder="搜索…"
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
          />
        </div>
      </header>

      <main className="timeline-view">
        {selectedFeed && (
          <div className="active-filter-bar">
            <span>当前筛选：{selectedFeed.title}</span>
            <button type="button" className="btn btn-xs btn-outline" onClick={() => setSelectedFeedId(null)}>
              清除
            </button>
          </div>
        )}

        {loading ? (
          <div className="state-box">加载中…</div>
        ) : items.length === 0 ? (
          <div className="state-box">
            <p>{feeds.length === 0 ? '还没有任何订阅源' : '当前筛选下没有文章'}</p>
            {feeds.length === 0 && (
              <button type="button" className="btn btn-accent" onClick={handleOpenFeeds}>
                去添加 / 导入示例源
              </button>
            )}
          </div>
        ) : (
          <>
            <ul className="feed-list">
              {items.map((item) => {
                const isCollapsed = item.rule_state === 'collapsed' && !expandedCollapsedIds.has(item.id);
                if (isCollapsed) {
                  return (
                    <li
                      key={item.id}
                      className="feed-item feed-item-collapsed"
                      onClick={() => {
                        setExpandedCollapsedIds((prev) => {
                          const next = new Set(prev);
                          next.add(item.id);
                          return next;
                        });
                      }}
                    >
                      <span className="collapsed-badge">折叠</span>
                      <span className="collapsed-title">{item.title}</span>
                      <span className="meta-muted">
                        {item.rule_hits[0]?.ruleName || '规则命中'} · 展开
                      </span>
                    </li>
                  );
                }

                return (
                  <li
                    key={item.id}
                    className={`feed-item ${item.read ? 'is-read' : ''}`}
                    onClick={() => handleOpenArticle(item.id)}
                  >
                    <div className="feed-item-top">
                      <div className="item-left-meta">
                        <span className="source-tag">{item.feed_title}</span>
                        {item.has_video && <span className="video-badge" title="含视频">▶ 视频</span>}
                        {item.prefer_iframe && <span className="view-pill">原页</span>}
                        {item.labels.slice(0, 2).map((lbl) => (
                          <span key={lbl} className="label-pill">{lbl}</span>
                        ))}
                      </div>
                      <div className="item-right-meta">
                        {item.starred && <span className="star-mark">★</span>}
                        <span className="time-text">{formatRelativeTime(item.published_at)}</span>
                      </div>
                    </div>
                    <h3 className="feed-item-title">{item.title}</h3>
                    {item.snippet && <p className="feed-item-summary">{item.snippet}</p>}
                    {filter === 'hidden' && item.rule_hits.length > 0 && (
                      <div className="hidden-reason">
                        命中规则：{item.rule_hits.map((h) => h.ruleName).join('、')}
                      </div>
                    )}
                  </li>
                );
              })}
            </ul>

            <div className="timeline-footer">
              {hasMore ? (
                <button
                  type="button"
                  className="btn btn-outline"
                  disabled={loadingMore}
                  onClick={() => void loadTimeline({ reset: false, cursor: nextCursor })}
                >
                  {loadingMore ? '加载中…' : '加载更多'}
                </button>
              ) : (
                <span className="meta-muted">已显示全部匹配条目</span>
              )}
              {filter !== 'hidden' && items.some((i) => !i.read) && (
                <button type="button" className="btn btn-xs btn-outline" onClick={handleMarkAllRead}>
                  全部标已读
                </button>
              )}
            </div>
          </>
        )}
      </main>

      <ArticleSheet
        entryId={openArticleId}
        open={openArticleId !== null}
        defaultTranslateDisplay={defaultTranslateDisplay}
        onBack={handleCloseSheet}
        onOpenAiSettings={handleOpenAiSettings}
        onStateChange={handleEntryStateChange}
        onToast={showToast}
      />

      <FeedsSheet
        open={feedsOpen}
        feeds={feeds}
        selectedFeedId={selectedFeedId}
        onBack={handleCloseSheet}
        onSelectFeed={(id) => setSelectedFeedId(id)}
        onFeedsChanged={async () => {
          await loadFeeds();
          await loadTimeline({ reset: true });
        }}
        onLogout={handleLogout}
        onToast={showToast}
      />

      <RulesSheet
        open={rulesOpen}
        rules={rules}
        feeds={feeds}
        onBack={handleCloseSheet}
        onRulesChanged={async () => {
          await loadRules();
          await loadFeeds();
          await loadTimeline({ reset: true });
        }}
        onToast={showToast}
      />

      <AiSettingsSheet
        open={aiSettingsOpen}
        onBack={handleCloseSheet}
        onSaved={(s) => setDefaultTranslateDisplay(s.defaultTranslateDisplay)}
        onToast={showToast}
      />

      {toast && <div className="toast show">{toast}</div>}
    </div>
  );
}
