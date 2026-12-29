import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { EntryFilter, EntrySummary, Feed, Rule } from '@rss-reader/shared';
import { api, ApiError, formatRelativeTime } from './api';
import { applyReaderPrefs, loadReaderPrefs, saveReaderPrefs, type ReaderPrefs } from './prefs';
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
  const [selectedGroup, setSelectedGroup] = useState<string | null>(null);
  const [selectedLabel, setSelectedLabel] = useState<string | null>(null);
  const [searchInput, setSearchInput] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [unreadTotal, setUnreadTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [refreshing, setRefreshing] = useState(false);

  const [prefs, setPrefs] = useState<ReaderPrefs>(() => loadReaderPrefs());
  const [openArticleId, setOpenArticleId] = useState<number | null>(null);
  const [feedsOpen, setFeedsOpen] = useState(false);
  const [rulesOpen, setRulesOpen] = useState(false);
  const [aiSettingsOpen, setAiSettingsOpen] = useState(false);
  const [defaultTranslateDisplay, setDefaultTranslateDisplay] = useState<'bilingual' | 'translated'>('bilingual');
  const [expandedCollapsedIds, setExpandedCollapsedIds] = useState<Set<number>>(new Set());
  const savedScrollYRef = useRef(0);
  const lastSyncAtRef = useRef(0);
  const reportedThumbHostsRef = useRef<Set<string>>(new Set());
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  useEffect(() => {
    applyReaderPrefs(prefs);
  }, [prefs]);

  const handleChangePrefs = useCallback((patch: Partial<ReaderPrefs>) => {
    setPrefs((prev) => {
      const next = { ...prev, ...patch };
      saveReaderPrefs(next);
      return next;
    });
  }, []);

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
    async (opts: { reset: boolean; cursor?: string | null; silent?: boolean }) => {
      if (!opts.silent) {
        if (opts.reset) setLoading(true);
        else setLoadingMore(true);
      }

      try {
        const res = await api.getTimeline({
          feedId: selectedFeedId,
          group: selectedFeedId ? null : selectedGroup,
          label: selectedLabel,
          filter,
          q: searchQuery,
          cursor: opts.reset ? null : opts.cursor
        });
        lastSyncAtRef.current = Date.now();
        setItems((prev) => (opts.reset ? res.items : [...prev, ...res.items]));
        setNextCursor(res.nextCursor);
        setHasMore(res.hasMore);
        setUnreadTotal(res.unreadTotal);
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          setAuth('out');
        } else if (!opts.silent) {
          showToast(err instanceof Error ? err.message : '加载时间线失败');
        }
      } finally {
        if (!opts.silent) {
          setLoading(false);
          setLoadingMore(false);
        }
      }
    },
    [selectedFeedId, selectedGroup, selectedLabel, filter, searchQuery, showToast]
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

  // Silent foreground refresh when returning to PWA after 3+ minutes away
  useEffect(() => {
    if (auth !== 'in') return;
    function onVisibilityChange() {
      if (document.visibilityState !== 'visible') return;
      if (openArticleId !== null || feedsOpen || rulesOpen || aiSettingsOpen) return;
      if (Date.now() - lastSyncAtRef.current < 3 * 60 * 1000) return;
      void loadFeeds();
      void loadTimeline({ reset: true, silent: true });
    }
    document.addEventListener('visibilitychange', onVisibilityChange);
    return () => document.removeEventListener('visibilitychange', onVisibilityChange);
  }, [auth, openArticleId, feedsOpen, rulesOpen, aiSettingsOpen, loadFeeds, loadTimeline]);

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

  function handleNavigateArticle(id: number) {
    setOpenArticleId(id);
    history.replaceState({ view: 'article', id }, '', `#entry-${id}`);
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
      const res = await api.markAllRead({
        feedId: selectedFeedId,
        group: selectedFeedId ? null : selectedGroup
      });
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

  const groupsSummary = useMemo(() => {
    const map = new Map<string, number>();
    for (const f of feeds) {
      const g = f.group_name || '默认';
      map.set(g, (map.get(g) ?? 0) + f.unread_count);
    }
    return Array.from(map.entries()).map(([name, unread]) => ({ name, unread }));
  }, [feeds]);

  const navigableItems = useMemo(
    () => items.filter((it) => it.rule_state !== 'hidden'),
    [items]
  );

  if (auth === 'checking') {
    return <div className="login-page">加载中…</div>;
  }

  if (auth === 'out') {
    return <LoginView onSuccess={() => setAuth('in')} />;
  }

  const selectedFeed = feeds.find((f) => f.id === selectedFeedId) || null;
  const currentIdx = openArticleId !== null ? navigableItems.findIndex((i) => i.id === openArticleId) : -1;
  const prevEntry =
    currentIdx > 0 ? { id: navigableItems[currentIdx - 1].id, title: navigableItems[currentIdx - 1].title } : null;
  const nextEntry =
    currentIdx >= 0 && currentIdx < navigableItems.length - 1
      ? { id: navigableItems[currentIdx + 1].id, title: navigableItems[currentIdx + 1].title }
      : null;

  return (
    <div className="app-shell">
      <header className="app-header">
        <div className="header-inner">
          <div className="brand">
            <img src="/icon-192.png" alt="RSS" className="brand-icon" width={26} height={26} />
            <h1>{selectedFeed ? selectedFeed.title : selectedGroup ? selectedGroup : '全部订阅'}</h1>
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

        {groupsSummary.length > 1 && (
          <div className="group-bar" role="tablist" aria-label="分组筛选">
            <button
              type="button"
              className={`group-chip ${!selectedGroup && !selectedFeedId ? 'active' : ''}`}
              onClick={() => {
                setSelectedFeedId(null);
                setSelectedGroup(null);
              }}
            >
              全部分组
            </button>
            {groupsSummary.map((g) => (
              <button
                key={g.name}
                type="button"
                className={`group-chip ${selectedGroup === g.name && !selectedFeedId ? 'active' : ''}`}
                onClick={() => {
                  setSelectedFeedId(null);
                  setSelectedGroup(g.name);
                }}
              >
                {g.name}
                {g.unread > 0 && <span className="group-chip-count">{g.unread}</span>}
              </button>
            ))}
          </div>
        )}
      </header>

      <main className="timeline-view">
        {(selectedFeed || selectedGroup || selectedLabel) && (
          <div className="active-filter-bar">
            <span>
              当前筛选：
              {[
                selectedFeed ? `源「${selectedFeed.title}」` : null,
                !selectedFeed && selectedGroup ? `分组「${selectedGroup}」` : null,
                selectedLabel ? `标签「${selectedLabel}」` : null
              ]
                .filter(Boolean)
                .join(' · ')}
            </span>
            <button
              type="button"
              className="btn btn-xs btn-outline"
              onClick={() => {
                setSelectedFeedId(null);
                setSelectedGroup(null);
                setSelectedLabel(null);
              }}
            >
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
                          <button
                            key={lbl}
                            type="button"
                            className="label-pill label-pill-btn"
                            title={`按标签「${lbl}」筛选`}
                            onClick={(e) => {
                              e.stopPropagation();
                              setSelectedLabel(selectedLabel === lbl ? null : lbl);
                            }}
                          >
                            {lbl}
                          </button>
                        ))}
                      </div>
                      <div className="item-right-meta">
                        {item.starred && <span className="star-mark">★</span>}
                        <span className="time-text">{formatRelativeTime(item.published_at)}</span>
                      </div>
                    </div>
                    <div className="feed-item-main">
                      <div className="feed-item-text">
                        <h3 className="feed-item-title">{item.title}</h3>
                        {item.snippet && <p className="feed-item-summary">{item.snippet}</p>}
                      </div>
                      {prefs.showThumbnails && item.thumbnail_url && (
                        <img
                          src={item.thumbnail_url}
                          alt=""
                          loading="lazy"
                          decoding="async"
                          className="feed-thumb"
                          referrerPolicy="no-referrer"
                          onError={(e) => {
                            const img = e.currentTarget;
                            if (img.dataset.retriedProxy !== '1' && item.thumbnail_proxy_url) {
                              img.dataset.retriedProxy = '1';
                              img.src = item.thumbnail_proxy_url;
                              const h = item.thumbnail_host;
                              if (h && !reportedThumbHostsRef.current.has(h)) {
                                reportedThumbHostsRef.current.add(h);
                                void api.reportImgHost(h);
                              }
                            } else {
                              img.style.display = 'none';
                            }
                          }}
                        />
                      )}
                    </div>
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
        feeds={feeds}
        defaultTranslateDisplay={defaultTranslateDisplay}
        prefs={prefs}
        onChangePrefs={handleChangePrefs}
        prevEntry={prevEntry}
        nextEntry={nextEntry}
        onNavigateEntry={handleNavigateArticle}
        onBack={handleCloseSheet}
        onOpenAiSettings={handleOpenAiSettings}
        onStateChange={handleEntryStateChange}
        onToast={showToast}
      />

      <FeedsSheet
        open={feedsOpen}
        feeds={feeds}
        selectedFeedId={selectedFeedId}
        selectedGroup={selectedGroup}
        prefs={prefs}
        onChangePrefs={handleChangePrefs}
        onBack={handleCloseSheet}
        onSelectFeed={(id) => {
          setSelectedGroup(null);
          setSelectedFeedId(id);
        }}
        onSelectGroup={(g) => {
          setSelectedFeedId(null);
          setSelectedGroup(g);
        }}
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
