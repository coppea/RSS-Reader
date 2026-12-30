import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState, type TouchEvent } from 'react';
import { READ_LATER_FEED_URL, type AiTranslateProvider, type EntryFilter, type EntrySummary, type Feed, type Rule } from '@rss-reader/shared';
import { api, ApiError, clearEntryCache, formatRelativeTime, patchCachedEntry } from './api';
import {
  applyReaderPrefs,
  loadDefaultFilter,
  loadReaderPrefs,
  saveDefaultFilter,
  saveReaderPrefs,
  type DefaultTimelineFilter,
  type ReaderPrefs
} from './prefs';
import { LoginView } from './components/LoginView';
import type { ScopedViewTarget } from './components/SubscriptionsTab';
import { ConfirmDialog } from './components/ConfirmDialog';

const ArticleSheet = lazy(() =>
  import('./components/ArticleSheet').then((m) => ({ default: m.ArticleSheet }))
);
const SubscriptionsTab = lazy(() =>
  import('./components/SubscriptionsTab').then((m) => ({ default: m.SubscriptionsTab }))
);
const SettingsTab = lazy(() =>
  import('./components/SettingsTab').then((m) => ({ default: m.SettingsTab }))
);
const ReadingSettingsSheet = lazy(() =>
  import('./components/ReadingSettingsSheet').then((m) => ({ default: m.ReadingSettingsSheet }))
);
const DataSettingsSheet = lazy(() =>
  import('./components/DataSettingsSheet').then((m) => ({ default: m.DataSettingsSheet }))
);
const RulesSheet = lazy(() =>
  import('./components/RulesSheet').then((m) => ({ default: m.RulesSheet }))
);
const AiSettingsSheet = lazy(() =>
  import('./components/AiSettingsSheet').then((m) => ({ default: m.AiSettingsSheet }))
);
const FeedEditorModal = lazy(() =>
  import('./components/FeedEditorModal').then((m) => ({ default: m.FeedEditorModal }))
);
import {
  IconBack,
  IconCheckCheck,
  IconChevronDown,
  IconEyeOff,
  IconMore,
  IconNewspaper,
  IconRefresh,
  IconRss,
  IconSearch,
  IconSettings,
  IconStar
} from './components/Icons';

type MainTab = 'timeline' | 'feeds' | 'settings';
type SheetKind = 'reading' | 'data' | 'rules' | 'ai' | null;

const PRIMARY_FILTERS: Array<{ value: EntryFilter; label: string }> = [
  { value: 'unread', label: '未读' },
  { value: 'all', label: '全部' },
  { value: 'starred', label: '星标' }
];

export default function App() {
  const [auth, setAuth] = useState<'checking' | 'in' | 'out'>('checking');
  const [feeds, setFeeds] = useState<Feed[]>([]);
  const [rules, setRules] = useState<Rule[]>([]);
  const [items, setItems] = useState<EntrySummary[]>([]);
  const [defaultFilter, setDefaultFilter] = useState<DefaultTimelineFilter>(() => loadDefaultFilter());
  const [filter, setFilter] = useState<EntryFilter>(() => loadDefaultFilter());
  const [scopedView, setScopedView] = useState<ScopedViewTarget | null>(null);
  const [selectedLabel, setSelectedLabel] = useState<string | null>(null);
  const [searchInput, setSearchInput] = useState('');
  const [searchQuery, setSearchQuery] = useState('');
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [unreadTotal, setUnreadTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [loadMoreError, setLoadMoreError] = useState<string | null>(null);
  const [feedsError, setFeedsError] = useState<string | null>(null);
  const [rulesError, setRulesError] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  const [activeTab, setActiveTab] = useState<MainTab>('timeline');
  const [activeSheet, setActiveSheet] = useState<SheetKind>(null);
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const [confirmMarkAll, setConfirmMarkAll] = useState(false);

  const [prefs, setPrefs] = useState<ReaderPrefs>(() => loadReaderPrefs());
  const [openArticleId, setOpenArticleId] = useState<number | null>(null);
  const [editingFeedFromArticle, setEditingFeedFromArticle] = useState<Feed | null>(null);
  const [defaultTranslateDisplay, setDefaultTranslateDisplay] = useState<'bilingual' | 'translated'>('bilingual');
  const [translateProvider, setTranslateProvider] = useState<AiTranslateProvider | null>(null);
  const [retentionDays, setRetentionDays] = useState<number | null>(null);
  const [expandedCollapsedIds, setExpandedCollapsedIds] = useState<Set<number>>(new Set());

  const savedScrollYRef = useRef(0);
  const lastSyncAtRef = useRef(0);
  const reportedThumbHostsRef = useRef<Set<string>>(new Set());
  const ptrStartYRef = useRef<number | null>(null);
  const ptrPullRef = useRef(0);
  const ptrIndicatorRef = useRef<HTMLDivElement | null>(null);
  const timelineAbortRef = useRef<AbortController | null>(null);
  const timelineDirtyRef = useRef(false);
  const rulesLoadedRef = useRef(false);
  const aiLoadedRef = useRef(false);
  const retentionLoadedRef = useRef(false);
  const moreMenuRef = useRef<HTMLDivElement | null>(null);
  const loadMoreRef = useRef<HTMLDivElement | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const isTimelineView = scopedView !== null || activeTab === 'timeline';
  const effectiveFeedId = scopedView?.feedId ?? null;
  const effectiveGroup = scopedView && !scopedView.feedId ? scopedView.group : null;
  const isHiddenLocked = scopedView?.filter === 'hidden';
  const effectiveFilter: EntryFilter = isHiddenLocked ? 'hidden' : filter;

  useEffect(() => {
    applyReaderPrefs(prefs);
  }, [prefs]);

  useEffect(() => {
    if (!moreMenuOpen) return;
    function onDocClick(e: MouseEvent) {
      if (moreMenuRef.current && !moreMenuRef.current.contains(e.target as Node)) {
        setMoreMenuOpen(false);
      }
    }
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [moreMenuOpen]);

  const handleChangePrefs = useCallback((patch: Partial<ReaderPrefs>) => {
    setPrefs((prev) => {
      const next = { ...prev, ...patch };
      saveReaderPrefs(next);
      return next;
    });
  }, []);

  const handleChangeDefaultFilter = useCallback((next: DefaultTimelineFilter) => {
    setDefaultFilter(next);
    saveDefaultFilter(next);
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
      setFeedsError(null);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setAuth('out');
      } else {
        setFeedsError(err instanceof Error ? err.message : '加载订阅源失败');
      }
    }
  }, []);

  const loadRules = useCallback(async () => {
    try {
      const list = await api.listRules();
      setRules(list);
      setRulesError(null);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        setAuth('out');
      } else {
        setRulesError(err instanceof Error ? err.message : '加载规则失败');
      }
    }
  }, []);

  const loadTimeline = useCallback(
    async (opts: { reset: boolean; cursor?: string | null; silent?: boolean }) => {
      if (opts.reset && timelineAbortRef.current) {
        timelineAbortRef.current.abort();
      }
      const ctrl = new AbortController();
      if (opts.reset) {
        timelineAbortRef.current = ctrl;
      }

      if (!opts.silent) {
        if (opts.reset) setLoading(true);
        else setLoadingMore(true);
      }
      setLoadMoreError(null);

      try {
        const res = await api.getTimeline(
          {
            feedId: effectiveFeedId,
            group: effectiveGroup,
            label: selectedLabel,
            filter: effectiveFilter,
            q: searchQuery,
            cursor: opts.reset ? null : opts.cursor
          },
          ctrl.signal
        );
        if (ctrl.signal.aborted) return;
        lastSyncAtRef.current = Date.now();
        timelineDirtyRef.current = false;
        setItems((prev) => (opts.reset ? res.items : [...prev, ...res.items]));
        setNextCursor(res.nextCursor);
        setHasMore(res.hasMore);
        setUnreadTotal(res.unreadTotal);
        setLoadMoreError(null);
      } catch (err) {
        if (ctrl.signal.aborted || (err instanceof DOMException && err.name === 'AbortError')) {
          return;
        }
        if (err instanceof ApiError && err.status === 401) {
          setAuth('out');
        } else {
          const msg = err instanceof Error ? err.message : opts.reset ? '加载时间线失败' : '加载更多失败';
          if (!opts.reset) setLoadMoreError(msg);
          if (!opts.silent) showToast(msg);
        }
      } finally {
        if (opts.reset && timelineAbortRef.current === ctrl) {
          timelineAbortRef.current = null;
        }
        if (!ctrl.signal.aborted && !opts.silent) {
          setLoading(false);
          setLoadingMore(false);
        }
      }
    },
    [effectiveFeedId, effectiveGroup, selectedLabel, effectiveFilter, searchQuery, showToast]
  );

  // Cold start: fetch ONLY feeds + timeline (2 calls instead of 5); defer rules/ai/retention until needed
  useEffect(() => {
    if (auth !== 'in') return;
    void loadFeeds();
  }, [auth, loadFeeds]);

  useEffect(() => {
    if (auth !== 'in') return;
    void loadTimeline({ reset: true });
  }, [auth, loadTimeline]);

  // Refresh timeline lazily when returning to the tab if a mutation happened while away
  useEffect(() => {
    if (auth !== 'in' || !isTimelineView) return;
    if (timelineDirtyRef.current) {
      timelineDirtyRef.current = false;
      void loadTimeline({ reset: true, silent: true });
    }
  }, [auth, isTimelineView, loadTimeline]);

  // Lazy-load secondary settings summaries only when entering Settings / Rules / AI / Article
  useEffect(() => {
    if (auth !== 'in') return;
    const needSettings = activeTab === 'settings' || activeSheet !== null;
    if ((needSettings || activeSheet === 'rules') && !rulesLoadedRef.current) {
      rulesLoadedRef.current = true;
      void loadRules();
    }
    if ((needSettings || openArticleId !== null) && !aiLoadedRef.current) {
      aiLoadedRef.current = true;
      void api.getAiSettings()
        .then((s) => {
          setDefaultTranslateDisplay(s.defaultTranslateDisplay);
          setTranslateProvider(s.translateProvider);
        })
        .catch(() => {
          aiLoadedRef.current = false;
        });
    }
    if (needSettings && !retentionLoadedRef.current) {
      retentionLoadedRef.current = true;
      void api.getRetentionStatus()
        .then((r) => setRetentionDays(r.retentionDays))
        .catch(() => {
          retentionLoadedRef.current = false;
        });
    }
  }, [auth, activeTab, activeSheet, openArticleId, loadRules]);

  // Silent foreground refresh when returning to PWA after 3+ minutes away
  useEffect(() => {
    if (auth !== 'in') return;
    function onVisibilityChange() {
      if (document.visibilityState !== 'visible') return;
      if (openArticleId !== null || activeSheet !== null) return;
      if (Date.now() - lastSyncAtRef.current < 3 * 60 * 1000) return;
      void loadFeeds();
      if (isTimelineView) {
        void loadTimeline({ reset: true, silent: true });
      }
    }
    document.addEventListener('visibilitychange', onVisibilityChange);
    return () => document.removeEventListener('visibilitychange', onVisibilityChange);
  }, [auth, openArticleId, activeSheet, isTimelineView, loadFeeds, loadTimeline]);

  useEffect(() => {
    const t = window.setTimeout(() => setSearchQuery(searchInput.trim()), 280);
    return () => window.clearTimeout(t);
  }, [searchInput]);

  useEffect(() => {
    const anyOpen = openArticleId !== null || activeSheet !== null;
    document.body.classList.toggle('sheet-open', anyOpen);
  }, [openArticleId, activeSheet]);

  useEffect(() => {
    function onPopState(e: PopStateEvent) {
      const state = e.state as {
        view?: string;
        id?: number;
        scoped?: ScopedViewTarget;
      } | null;
      if (state?.view === 'article' && state.id) {
        setActiveSheet(null);
        setOpenArticleId(state.id);
      } else if (state?.view === 'reading') {
        setOpenArticleId(null);
        setActiveSheet('reading');
      } else if (state?.view === 'data') {
        setOpenArticleId(null);
        setActiveSheet('data');
      } else if (state?.view === 'rules') {
        setOpenArticleId(null);
        setActiveSheet('rules');
      } else if (state?.view === 'ai') {
        setOpenArticleId(null);
        setActiveSheet('ai');
      } else if (state?.view === 'scoped' && state.scoped) {
        setOpenArticleId(null);
        setActiveSheet(null);
        setScopedView(state.scoped);
        setSelectedLabel(null);
        setSearchInput('');
        setSearchQuery('');
        if (state.scoped.filter && state.scoped.filter !== 'hidden') {
          setFilter(state.scoped.filter);
        }
      } else {
        setOpenArticleId(null);
        setActiveSheet(null);
        setScopedView(null);
        setSelectedLabel(null);
        requestAnimationFrame(() => {
          window.scrollTo(0, savedScrollYRef.current);
        });
      }
    }
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, []);

  function snapshotScroll() {
    if (openArticleId === null && activeSheet === null) {
      savedScrollYRef.current = window.scrollY;
    }
  }

  function handleOpenArticle(id: number) {
    snapshotScroll();
    setActiveSheet(null);
    setOpenArticleId(id);
    history.pushState({ view: 'article', id }, '', `#entry-${id}`);
  }

  function handleNavigateArticle(id: number) {
    setOpenArticleId(id);
    history.replaceState({ view: 'article', id }, '', `#entry-${id}`);
  }

  function handleOpenSheet(kind: Exclude<SheetKind, null>) {
    snapshotScroll();
    setOpenArticleId(null);
    setActiveSheet(kind);
    if (kind === 'rules') void loadRules();
    history.pushState({ view: kind }, '', `#${kind}`);
  }

  function handleOpenScoped(target: ScopedViewTarget) {
    snapshotScroll();
    setOpenArticleId(null);
    setActiveSheet(null);
    setMoreMenuOpen(false);
    setSelectedLabel(null);
    setSearchInput('');
    setSearchQuery('');
    setExpandedCollapsedIds(new Set());
    if (target.filter && target.filter !== 'hidden') {
      setFilter(target.filter);
    } else if (!target.filter) {
      setFilter(defaultFilter);
    }
    setScopedView(target);
    history.pushState({ view: 'scoped', scoped: target }, '', '#list');
    window.scrollTo(0, 0);
  }

  function handleCloseOverlay() {
    const state = history.state as { view?: string } | null;
    if (
      state?.view === 'article' ||
      state?.view === 'reading' ||
      state?.view === 'data' ||
      state?.view === 'rules' ||
      state?.view === 'ai' ||
      state?.view === 'scoped'
    ) {
      history.back();
    } else {
      setOpenArticleId(null);
      setActiveSheet(null);
      setScopedView(null);
      setSelectedLabel(null);
      requestAnimationFrame(() => window.scrollTo(0, savedScrollYRef.current));
    }
  }

  function handleSelectTab(tab: MainTab) {
    setMoreMenuOpen(false);
    if (scopedView) {
      setScopedView(null);
      setSelectedLabel(null);
    }
    if (activeTab === tab) {
      window.scrollTo({ top: 0, behavior: 'smooth' });
      return;
    }
    setActiveTab(tab);
    setSearchInput('');
    setSearchQuery('');
    setSelectedLabel(null);
    window.scrollTo(0, 0);
  }

  const handleRetentionUpdated = useCallback((status: { retentionDays: number }) => {
    setRetentionDays(status.retentionDays);
  }, []);

  function handleEntryStateChange(
    id: number,
    patch: { read?: boolean; starred?: boolean },
    feedId?: number
  ) {
    patchCachedEntry(id, patch);
    const existing = items.find((it) => it.id === id);
    const targetFeedId = feedId ?? existing?.feed_id ?? null;
    const unreadDelta =
      patch.read !== undefined
        ? existing
          ? existing.read !== patch.read
            ? patch.read
              ? -1
              : 1
            : 0
          : patch.read
            ? -1
            : 1
        : 0;

    setItems((prev) => prev.map((it) => (it.id === id ? { ...it, ...patch } : it)));
    if (unreadDelta !== 0) {
      setUnreadTotal((u) => Math.max(0, u + unreadDelta));
      if (targetFeedId !== null) {
        setFeeds((prev) =>
          prev.map((f) =>
            f.id === targetFeedId
              ? { ...f, unread_count: Math.max(0, f.unread_count + unreadDelta) }
              : f
          )
        );
      }
    }
  }

  async function handleRefresh() {
    if (refreshing) return;
    setRefreshing(true);
    try {
      let added = 0;
      const isReadLaterView =
        effectiveFeedId !== null &&
        feeds.some((f) => f.id === effectiveFeedId && f.url === READ_LATER_FEED_URL);
      if (isReadLaterView) {
        // Read-later is a virtual list; just reload latest items.
      } else if (effectiveFeedId) {
        const res = await api.refreshFeed(effectiveFeedId);
        added = res.added;
      } else {
        const res = await api.refreshAllFeeds();
        added = res.results.reduce((s, r) => s + r.added, 0);
      }
      await loadFeeds();
      await loadTimeline({ reset: true });
      showToast(added > 0 ? `刷新完成，新增 ${added} 条` : '已是最新');
    } catch (err) {
      showToast(err instanceof Error ? err.message : '刷新失败');
    } finally {
      setRefreshing(false);
      updatePtrVisual(0);
    }
  }

  async function handleMarkAllRead() {
    try {
      const res = await api.markAllRead({
        feedId: effectiveFeedId,
        group: effectiveGroup
      });
      await loadFeeds();
      await loadTimeline({ reset: true });
      showToast(`已将 ${res.updated} 条标为已读`);
    } catch {
      showToast('操作失败');
    }
  }

  async function handleLogout() {
    try {
      await api.logout();
    } catch {
      // Ignore network/server errors so user can always exit local session.
    } finally {
      clearEntryCache();
      rulesLoadedRef.current = false;
      aiLoadedRef.current = false;
      retentionLoadedRef.current = false;
      timelineDirtyRef.current = false;
      setActiveSheet(null);
      setOpenArticleId(null);
      setScopedView(null);
      setFeedsError(null);
      setRulesError(null);
      setLoadMoreError(null);
      setAuth('out');
    }
  }

  // Lightweight touch pull-to-refresh on timeline using direct DOM updates (zero React re-renders)
  function updatePtrVisual(pullPx: number, isRefreshing = false) {
    ptrPullRef.current = pullPx;
    const el = ptrIndicatorRef.current;
    if (!el) return;
    const show = pullPx > 8 || isRefreshing;
    el.style.display = show ? 'flex' : 'none';
    el.style.height = `${isRefreshing ? 36 : Math.max(0, pullPx * 0.65)}px`;
    el.textContent = isRefreshing ? '正在刷新…' : pullPx >= 52 ? '松开立即刷新' : '下拉刷新';
  }

  function onTouchStart(e: TouchEvent<HTMLElement>) {
    if (refreshing || window.scrollY > 2) return;
    ptrStartYRef.current = e.touches[0]?.clientY ?? null;
  }

  function onTouchMove(e: TouchEvent<HTMLElement>) {
    if (ptrStartYRef.current === null || refreshing) return;
    if (window.scrollY > 2) {
      ptrStartYRef.current = null;
      updatePtrVisual(0);
      return;
    }
    const delta = (e.touches[0]?.clientY ?? 0) - ptrStartYRef.current;
    updatePtrVisual(delta > 0 ? Math.min(72, delta * 0.45) : 0);
  }

  function onTouchEnd() {
    if (ptrStartYRef.current === null) return;
    ptrStartYRef.current = null;
    if (ptrPullRef.current >= 52 && !refreshing) {
      updatePtrVisual(0, true);
      void handleRefresh();
    } else {
      updatePtrVisual(0);
    }
  }

  // Auto-load next timeline page when scrolling near bottom
  useEffect(() => {
    if (!isTimelineView || openArticleId !== null || activeSheet !== null) return;
    if (!hasMore || loadingMore || loading || loadMoreError) return;
    const node = loadMoreRef.current;
    if (!node || typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          void loadTimeline({ reset: false, cursor: nextCursor });
        }
      },
      { rootMargin: '200px' }
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, [isTimelineView, openArticleId, activeSheet, hasMore, loadingMore, loading, loadMoreError, nextCursor, loadTimeline]);

  const regularFeeds = useMemo(
    () => feeds.filter((f) => f.url !== READ_LATER_FEED_URL),
    [feeds]
  );

  const hasFeedError = useMemo(
    () => regularFeeds.some((f) => Boolean(f.last_error?.trim())),
    [regularFeeds]
  );

  const enabledRulesCount = useMemo(
    () => rules.filter((r) => r.enabled).length,
    [rules]
  );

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

  const currentIdx = openArticleId !== null ? navigableItems.findIndex((i) => i.id === openArticleId) : -1;
  const prevEntry =
    currentIdx > 0 ? { id: navigableItems[currentIdx - 1].id, title: navigableItems[currentIdx - 1].title } : null;
  const nextEntry =
    currentIdx >= 0 && currentIdx < navigableItems.length - 1
      ? { id: navigableItems[currentIdx + 1].id, title: navigableItems[currentIdx + 1].title }
      : null;

  const showBottomTabs = openArticleId === null && activeSheet === null && scopedView === null;
  const headerTitle = scopedView ? scopedView.title : '阅读';

  return (
    <div className="app-shell">
      <div
        className="tab-page"
        style={{ display: isTimelineView ? undefined : 'none' }}
        onTouchStart={onTouchStart}
        onTouchMove={onTouchMove}
        onTouchEnd={onTouchEnd}
      >
          <header className="app-header">
            <div className="header-inner">
              <div className="brand">
                {scopedView && (
                  <button
                    type="button"
                    className="icon-btn header-back-btn"
                    onClick={handleCloseOverlay}
                  >
                    <IconBack size={16} />
                    <span>{activeTab === 'feeds' ? '订阅' : '阅读'}</span>
                  </button>
                )}
                <h1>{headerTitle}</h1>
              </div>

              <div className="header-actions" ref={moreMenuRef}>
                {scopedView ? (
                  !isHiddenLocked && items.some((it) => !it.read) && (
                    <button
                      type="button"
                      className="icon-btn icon-btn-round"
                      aria-label="全部标为已读"
                      title="全部标为已读"
                      onClick={() => setConfirmMarkAll(true)}
                    >
                      <IconCheckCheck size={18} />
                    </button>
                  )
                ) : (
                  <div className="more-menu-wrap">
                    <button
                      type="button"
                      className="icon-btn icon-btn-round"
                      aria-label="更多操作"
                      aria-expanded={moreMenuOpen}
                      onClick={() => setMoreMenuOpen((v) => !v)}
                    >
                      <IconMore size={18} />
                    </button>
                    {moreMenuOpen && (
                      <div className="more-menu-panel" role="menu">
                        <button
                          type="button"
                          className="more-menu-item"
                          role="menuitem"
                          onClick={() => {
                            setMoreMenuOpen(false);
                            setConfirmMarkAll(true);
                          }}
                        >
                          <IconCheckCheck size={16} />
                          <span>全部标为已读</span>
                        </button>
                        <button
                          type="button"
                          className="more-menu-item"
                          role="menuitem"
                          disabled={refreshing}
                          onClick={() => {
                            setMoreMenuOpen(false);
                            void handleRefresh();
                          }}
                        >
                          <IconRefresh size={16} />
                          <span>{refreshing ? '刷新中…' : '刷新全部订阅'}</span>
                        </button>
                        <button
                          type="button"
                          className="more-menu-item has-divider"
                          role="menuitem"
                          onClick={() => {
                            handleOpenScoped({
                              feedId: null,
                              group: null,
                              filter: 'hidden',
                              title: '规则隐藏'
                            });
                          }}
                        >
                          <IconEyeOff size={16} />
                          <span>查看规则隐藏</span>
                        </button>
                      </div>
                    )}
                  </div>
                )}
              </div>
            </div>

            <div className="toolbar toolbar-stacked">
              {!isHiddenLocked && (
                <div className="segmented-control" role="tablist" aria-label="文章筛选">
                  {PRIMARY_FILTERS.map((f) => (
                    <button
                      key={f.value}
                      type="button"
                      role="tab"
                      aria-selected={effectiveFilter === f.value}
                      className={`segmented-btn ${effectiveFilter === f.value ? 'active' : ''}`}
                      onClick={() => setFilter(f.value)}
                    >
                      {f.label}
                    </button>
                  ))}
                </div>
              )}
              <div className="search-wrap">
                <IconSearch size={15} className="search-icon" />
                <input
                  type="search"
                  className="search-input has-icon"
                  placeholder={scopedView ? '搜索当前列表…' : '搜索标题或正文…'}
                  value={searchInput}
                  onChange={(e) => setSearchInput(e.target.value)}
                />
              </div>
            </div>
          </header>

          <div
            ref={ptrIndicatorRef}
            className="ptr-indicator"
            style={{
              display: refreshing ? 'flex' : 'none',
              height: refreshing ? 36 : 0
            }}
          >
            {refreshing ? '正在刷新…' : '下拉刷新'}
          </div>

          <main className={`timeline-view ${showBottomTabs ? 'has-bottom-tabs' : ''}`}>
            {selectedLabel && (
              <div className="active-filter-bar">
                <span>标签筛选：「{selectedLabel}」</span>
                <button
                  type="button"
                  className="btn btn-xs btn-outline"
                  onClick={() => setSelectedLabel(null)}
                >
                  清除
                </button>
              </div>
            )}

            {loading ? (
              <div className="state-box">加载中…</div>
            ) : items.length === 0 ? (
              <div className="state-box">
                <p>
                  {feeds.length === 0
                    ? '还没有任何订阅源'
                    : isHiddenLocked
                      ? '当前没有被规则隐藏的文章'
                      : '当前筛选下没有文章'}
                </p>
                {feeds.length === 0 && (
                  <button
                    type="button"
                    className="btn btn-accent"
                    onClick={() => handleSelectTab('feeds')}
                  >
                    前往「订阅」添加源
                  </button>
                )}
              </div>
            ) : (
              <>
                <ul className="feed-list ios-group-card">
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
                          <span className="collapsed-title">{item.title || '无标题'}</span>
                          <span className="collapsed-reason">
                            {item.rule_hits[0]?.ruleName || '规则命中'}
                          </span>
                          <IconChevronDown size={14} className="ios-chevron" />
                        </li>
                      );
                    }

                    return (
                      <li
                        key={item.id}
                        className={`feed-item ${item.read ? 'is-read' : ''}`}
                        onClick={() => handleOpenArticle(item.id)}
                      >
                        <div className="feed-item-main">
                          <div className="feed-item-text">
                            <div className="item-left-meta" style={{ marginBottom: 5 }}>
                              {!item.read && <span className="unread-dot" aria-label="未读" />}
                              <span className="source-tag">{item.feed_title}</span>
                              <span className="time-text">{formatRelativeTime(item.published_at)}</span>
                              {item.has_video && <span className="video-badge">视频</span>}
                              {item.prefer_iframe && <span className="view-pill">原页</span>}
                              {item.starred && <IconStar size={13} className="star-icon-inline" fill="currentColor" />}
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
                            <h3 className="feed-item-title">{item.title || '无标题'}</h3>
                            {item.snippet && <p className="feed-item-summary">{item.snippet}</p>}
                            {isHiddenLocked && item.rule_hits.length > 0 && (
                              <div className="hidden-reason">
                                命中规则：{item.rule_hits.map((h) => h.ruleName).join('、')}
                              </div>
                            )}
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
                      </li>
                    );
                  })}
                </ul>

                <div ref={loadMoreRef} className="timeline-footer">
                  {hasMore ? (
                    loadMoreError ? (
                      <>
                        <span className="ios-timeline-footer-hint" style={{ color: 'var(--danger)' }}>
                          加载失败：{loadMoreError}
                        </span>
                        <button
                          type="button"
                          className="btn btn-outline"
                          disabled={loadingMore}
                          onClick={() => void loadTimeline({ reset: false, cursor: nextCursor })}
                        >
                          重试
                        </button>
                      </>
                    ) : (
                      <button
                        type="button"
                        className="btn btn-outline"
                        disabled={loadingMore}
                        onClick={() => void loadTimeline({ reset: false, cursor: nextCursor })}
                      >
                        {loadingMore ? '加载更多…' : '加载更多'}
                      </button>
                    )
                  ) : (
                    <span className="ios-timeline-footer-hint">下拉同步最新文章</span>
                  )}
                </div>
              </>
            )}
          </main>
        </div>

      <Suspense fallback={null}>
        {!scopedView && activeTab === 'feeds' && (
          <SubscriptionsTab
            feeds={feeds}
            feedsError={feedsError}
            onRetryLoad={() => void loadFeeds()}
            onOpenScoped={handleOpenScoped}
            onFeedsChanged={async () => {
              await loadFeeds();
              if (isTimelineView) {
                await loadTimeline({ reset: true, silent: true });
              } else {
                timelineDirtyRef.current = true;
              }
            }}
            onFeedDeleted={() => {
              setScopedView(null);
            }}
            onToast={showToast}
          />
        )}

        {!scopedView && activeTab === 'settings' && (
          <SettingsTab
            feedsCount={regularFeeds.length}
            unreadTotal={unreadTotal}
            prefs={prefs}
            enabledRulesCount={enabledRulesCount}
            translateProvider={translateProvider}
            retentionDays={retentionDays}
            onOpenReadingSettings={() => handleOpenSheet('reading')}
            onOpenAiSettings={() => handleOpenSheet('ai')}
            onOpenRules={() => handleOpenSheet('rules')}
            onOpenDataSettings={() => handleOpenSheet('data')}
            onLogout={handleLogout}
          />
        )}
      </Suspense>

      {showBottomTabs && (
        <nav className="bottom-tab-bar" aria-label="主导航">
          <button
            type="button"
            className={`bottom-tab-item ${activeTab === 'timeline' ? 'active' : ''}`}
            onClick={() => handleSelectTab('timeline')}
          >
            <span className="bottom-tab-icon">
              <IconNewspaper size={20} />
              {unreadTotal > 0 && (
                <span className="tab-badge">{unreadTotal > 99 ? '99+' : unreadTotal}</span>
              )}
            </span>
            <span className="bottom-tab-label">阅读</span>
          </button>
          <button
            type="button"
            className={`bottom-tab-item ${activeTab === 'feeds' ? 'active' : ''}`}
            onClick={() => handleSelectTab('feeds')}
          >
            <span className="bottom-tab-icon">
              <IconRss size={20} />
              {hasFeedError && <span className="tab-dot" aria-label="存在异常订阅源" />}
            </span>
            <span className="bottom-tab-label">订阅</span>
          </button>
          <button
            type="button"
            className={`bottom-tab-item ${activeTab === 'settings' ? 'active' : ''}`}
            onClick={() => handleSelectTab('settings')}
          >
            <span className="bottom-tab-icon">
              <IconSettings size={20} />
            </span>
            <span className="bottom-tab-label">设置</span>
          </button>
        </nav>
      )}

      <Suspense fallback={null}>
        {openArticleId !== null && (
          <ArticleSheet
            entryId={openArticleId}
            open
            feeds={feeds}
            defaultTranslateDisplay={defaultTranslateDisplay}
            prevEntry={prevEntry}
            nextEntry={nextEntry}
            onNavigateEntry={handleNavigateArticle}
            onBack={handleCloseOverlay}
            onOpenAiSettings={() => handleOpenSheet('ai')}
            onOpenFeed={(feed) =>
              handleOpenScoped({
                feedId: feed.id,
                group: null,
                title: feed.title
              })
            }
            onEditFeed={(feed) => setEditingFeedFromArticle(feed)}
            onStateChange={handleEntryStateChange}
            onToast={showToast}
          />
        )}

        {editingFeedFromArticle !== null && (
          <FeedEditorModal
            open
            editingFeed={editingFeedFromArticle}
            onClose={() => setEditingFeedFromArticle(null)}
            onSaved={async () => {
              await loadFeeds();
              if (isTimelineView) {
                await loadTimeline({ reset: true, silent: true });
              } else {
                timelineDirtyRef.current = true;
              }
            }}
            onDeleted={(deletedFeedId) => {
              setEditingFeedFromArticle(null);
              setOpenArticleId(null);
              if (scopedView?.feedId === deletedFeedId) {
                setScopedView(null);
              }
            }}
            onToast={showToast}
          />
        )}

        {activeSheet === 'reading' && (
          <ReadingSettingsSheet
            open
            prefs={prefs}
            defaultFilter={defaultFilter}
            onChangePrefs={handleChangePrefs}
            onChangeDefaultFilter={handleChangeDefaultFilter}
            onBack={handleCloseOverlay}
          />
        )}

        {activeSheet === 'data' && (
          <DataSettingsSheet
            open
            onBack={handleCloseOverlay}
            onRetentionUpdated={handleRetentionUpdated}
            onDataChanged={async () => {
              clearEntryCache();
              await loadFeeds();
              if (isTimelineView) {
                await loadTimeline({ reset: true, silent: true });
              } else {
                timelineDirtyRef.current = true;
              }
            }}
            onToast={showToast}
          />
        )}

        {activeSheet === 'rules' && (
          <RulesSheet
            open
            rules={rules}
            feeds={feeds}
            rulesError={rulesError}
            onRetryLoad={() => void loadRules()}
            onBack={handleCloseOverlay}
            onRulesChanged={async () => {
              clearEntryCache();
              await loadRules();
              await loadFeeds();
              if (isTimelineView) {
                await loadTimeline({ reset: true });
              } else {
                timelineDirtyRef.current = true;
              }
            }}
            onToast={showToast}
          />
        )}

        {activeSheet === 'ai' && (
          <AiSettingsSheet
            open
            onBack={handleCloseOverlay}
            onSaved={(s) => {
              setDefaultTranslateDisplay(s.defaultTranslateDisplay);
              setTranslateProvider(s.translateProvider);
            }}
            onToast={showToast}
          />
        )}
      </Suspense>

      <ConfirmDialog
        open={confirmMarkAll}
        title="全部标为已读？"
        message={
          effectiveFeedId
            ? `将「${headerTitle}」的未读文章全部标为已读。`
            : effectiveGroup
              ? `将分组「${effectiveGroup}」下的未读文章全部标为已读。`
              : '将所有订阅源的未读文章全部标为已读。'
        }
        confirmLabel="确认"
        destructive
        onCancel={() => setConfirmMarkAll(false)}
        onConfirm={() => {
          setConfirmMarkAll(false);
          void handleMarkAllRead();
        }}
      />

      {toast && <div className="toast">{toast}</div>}
    </div>
  );
}
