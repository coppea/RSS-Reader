import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { READ_LATER_FEED_URL, type EntryFilter, type Feed } from '@rss-reader/shared';
import { api, formatRelativeTime } from '../api';
import { ConfirmDialog } from './ConfirmDialog';
import { FeedEditorModal } from './FeedEditorModal';
import {
  IconAlert,
  IconBookmark,
  IconCheckCheck,
  IconChevronRight,
  IconChevronsDown,
  IconChevronsUp,
  IconEdit,
  IconEyeOff,
  IconFolder,
  IconInbox,
  IconLayers,
  IconMore,
  IconPlus,
  IconRefresh,
  IconSearch,
  IconStar
} from './Icons';

export interface ScopedViewTarget {
  feedId: number | null;
  group: string | null;
  filter?: EntryFilter;
  title: string;
}

interface SubscriptionsTabProps {
  feeds: Feed[];
  unreadTotal: number;
  feedsError?: string | null;
  onRetryLoad?: () => void;
  onOpenScoped: (target: ScopedViewTarget) => void;
  onFeedsChanged: () => Promise<void>;
  onFeedDeleted?: (feedId: number) => void;
  onToast: (msg: string) => void;
}

export function SubscriptionsTab({
  feeds,
  unreadTotal,
  feedsError,
  onRetryLoad,
  onOpenScoped,
  onFeedsChanged,
  onFeedDeleted,
  onToast
}: SubscriptionsTabProps) {
  const [search, setSearch] = useState('');
  const [busyId, setBusyId] = useState<number | null>(null);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editingFeed, setEditingFeed] = useState<Feed | null>(null);
  const [expandedGroups, setExpandedGroups] = useState<Set<string>>(new Set());
  const [expandInitialized, setExpandInitialized] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [confirmMarkAll, setConfirmMarkAll] = useState(false);
  const [saveUrlOpen, setSaveUrlOpen] = useState(false);
  const [saveUrlInput, setSaveUrlInput] = useState('');
  const [saveTitleInput, setSaveTitleInput] = useState('');
  const [saveUseProxy, setSaveUseProxy] = useState(false);
  const [saveStar, setSaveStar] = useState(false);
  const [savingUrl, setSavingUrl] = useState(false);
  const menuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!menuOpen) return;
    function onDocClick(e: MouseEvent) {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    }
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [menuOpen]);

  const readLaterFeed = useMemo(
    () => feeds.find((f) => f.url === READ_LATER_FEED_URL) ?? null,
    [feeds]
  );

  const regularFeeds = useMemo(
    () => feeds.filter((f) => f.url !== READ_LATER_FEED_URL),
    [feeds]
  );

  const grouped = useMemo(() => {
    const map = new Map<string, Feed[]>();
    for (const f of regularFeeds) {
      const g = f.group_name?.trim() || '默认';
      const list = map.get(g) ?? [];
      list.push(f);
      map.set(g, list);
    }
    return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0], 'zh-CN'));
  }, [regularFeeds]);

  const errorFeeds = useMemo(
    () => regularFeeds.filter((f) => Boolean(f.last_error?.trim())),
    [regularFeeds]
  );

  useEffect(() => {
    if (expandInitialized || grouped.length === 0) return;
    if (regularFeeds.length <= 12 || grouped.length <= 2) {
      setExpandedGroups(new Set(grouped.map(([name]) => name)));
    } else {
      setExpandedGroups(new Set());
    }
    setExpandInitialized(true);
  }, [expandInitialized, regularFeeds.length, grouped]);

  const query = search.trim().toLowerCase();
  const filteredGroups = useMemo(() => {
    if (!query) return grouped;
    return grouped
      .map(([name, list]) => {
        if (name.toLowerCase().includes(query)) return [name, list] as [string, Feed[]];
        const matched = list.filter(
          (f) => f.title.toLowerCase().includes(query) || f.url.toLowerCase().includes(query)
        );
        return matched.length > 0 ? ([name, matched] as [string, Feed[]]) : null;
      })
      .filter((item): item is [string, Feed[]] => item !== null);
  }, [grouped, query]);

  function toggleGroup(name: string) {
    setExpandedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(name)) next.delete(name);
      else next.add(name);
      return next;
    });
  }

  async function handleMarkAllRead() {
    try {
      const res = await api.markAllRead();
      await onFeedsChanged();
      onToast(`已标读 ${res.updated} 篇文章`);
    } catch {
      onToast('操作失败');
    }
  }

  async function handleRefreshOne(feed: Feed) {
    setBusyId(feed.id);
    try {
      const res = await api.refreshFeed(feed.id);
      await onFeedsChanged();
      if (res.status === 'ok') onToast(`「${feed.title}」新增 ${res.added} 条`);
      else if (res.status === 'not_modified') onToast(`「${feed.title}」无更新`);
      else onToast(`抓取失败：${res.error}`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '刷新失败');
    } finally {
      setBusyId(null);
    }
  }

  async function handleSeedDefaults() {
    try {
      const res = await api.seedDefaults();
      await onFeedsChanged();
      onToast(`示例源已导入：新增 ${res.added} 个，跳过 ${res.skipped} 个`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '导入失败');
    }
  }

  async function handleSaveUrl(e: FormEvent) {
    e.preventDefault();
    const url = saveUrlInput.trim();
    if (!url || savingUrl) return;
    setSavingUrl(true);
    try {
      const res = await api.saveUrl({
        url,
        title: saveTitleInput.trim() || undefined,
        use_proxy: saveUseProxy,
        star: saveStar
      });
      await onFeedsChanged();
      setSaveUrlOpen(false);
      setSaveUrlInput('');
      setSaveTitleInput('');
      setSaveUseProxy(false);
      setSaveStar(false);
      onToast(res.created ? `已存入稍后阅读：${res.entry.title}` : `已在稍后阅读中：${res.entry.title}`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '保存失败');
    } finally {
      setSavingUrl(false);
    }
  }

  return (
    <div className="tab-page">
      <header className="app-header">
        <div className="header-inner">
          <div className="brand">
            <h1>订阅</h1>
          </div>
          <div className="header-actions" ref={menuRef}>
            <button
              type="button"
              className="icon-btn icon-btn-round"
              aria-label="添加订阅源"
              title="添加订阅源"
              onClick={() => {
                setEditingFeed(null);
                setEditorOpen(true);
              }}
            >
              <IconPlus size={18} />
            </button>
            <div className="more-menu-wrap">
              <button
                type="button"
                className="icon-btn icon-btn-round"
                aria-label="更多操作"
                aria-expanded={menuOpen}
                onClick={() => setMenuOpen((v) => !v)}
              >
                <IconMore size={18} />
              </button>
              {menuOpen && (
                <div className="more-menu-panel" role="menu">
                  <button
                    type="button"
                    className="more-menu-item"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      setSaveUrlOpen(true);
                    }}
                  >
                    <IconBookmark size={16} />
                    <span>保存网页到稍后阅读</span>
                  </button>
                  <button
                    type="button"
                    className="more-menu-item has-divider"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      setExpandedGroups(new Set(grouped.map(([name]) => name)));
                    }}
                  >
                    <IconChevronsDown size={16} />
                    <span>全部展开</span>
                  </button>
                  <button
                    type="button"
                    className="more-menu-item"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      setExpandedGroups(new Set());
                    }}
                  >
                    <IconChevronsUp size={16} />
                    <span>全部收起</span>
                  </button>
                  <button
                    type="button"
                    className="more-menu-item has-divider"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      setConfirmMarkAll(true);
                    }}
                  >
                    <IconCheckCheck size={16} />
                    <span>全部标为已读</span>
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>
        <div className="toolbar">
          <div className="search-wrap">
            <IconSearch size={15} className="search-icon" />
            <input
              type="search"
              className="search-input has-icon"
              placeholder="搜索订阅源或分组…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
          </div>
        </div>
      </header>

      <main className="hub-container">
        {feedsError && regularFeeds.length > 0 && (
          <section className="ios-section">
            <div className="ios-group-card">
              <div className="ios-row is-static">
                <div className="ios-row-main">
                  <div className="ios-row-title">订阅列表刷新失败</div>
                  <div className="ios-row-sub is-danger">{feedsError}</div>
                </div>
                {onRetryLoad && (
                  <button type="button" className="btn btn-outline" onClick={onRetryLoad}>
                    重试
                  </button>
                )}
              </div>
            </div>
          </section>
        )}

        {!query && (
          <>
            <section className="ios-section">
              <div className="ios-section-header">智能视图</div>
              <div className="ios-group-card">
                <button
                  type="button"
                  className="ios-row ios-row-btn"
                  onClick={() => onOpenScoped({ feedId: null, group: null, filter: 'unread', title: '全部未读' })}
                >
                  <span className="ios-icon-tile tone-orange"><IconInbox size={16} /></span>
                  <span className="ios-row-main">
                    <span className="ios-row-title">全部未读</span>
                  </span>
                  {unreadTotal > 0 && <span className="ios-row-value">{unreadTotal}</span>}
                  <IconChevronRight size={16} className="ios-chevron" />
                </button>
                <button
                  type="button"
                  className="ios-row ios-row-btn"
                  onClick={() => onOpenScoped({ feedId: null, group: null, filter: 'starred', title: '星标收藏' })}
                >
                  <span className="ios-icon-tile tone-amber"><IconStar size={16} /></span>
                  <span className="ios-row-main">
                    <span className="ios-row-title">星标收藏</span>
                  </span>
                  <IconChevronRight size={16} className="ios-chevron" />
                </button>
                <button
                  type="button"
                  className="ios-row ios-row-btn"
                  onClick={() => {
                    if (readLaterFeed) {
                      onOpenScoped({ feedId: readLaterFeed.id, group: null, title: '稍后阅读' });
                    } else {
                      setSaveUrlOpen(true);
                    }
                  }}
                >
                  <span className="ios-icon-tile tone-indigo"><IconBookmark size={16} /></span>
                  <span className="ios-row-main">
                    <span className="ios-row-title">稍后阅读</span>
                  </span>
                  {readLaterFeed && readLaterFeed.unread_count > 0 && (
                    <span className="ios-row-value">{readLaterFeed.unread_count}</span>
                  )}
                  <IconChevronRight size={16} className="ios-chevron" />
                </button>
                <button
                  type="button"
                  className="ios-row ios-row-btn"
                  onClick={() => onOpenScoped({ feedId: null, group: null, filter: 'hidden', title: '规则隐藏' })}
                >
                  <span className="ios-icon-tile tone-slate"><IconEyeOff size={16} /></span>
                  <span className="ios-row-main">
                    <span className="ios-row-title">规则隐藏</span>
                  </span>
                  <IconChevronRight size={16} className="ios-chevron" />
                </button>
              </div>
            </section>

            {errorFeeds.length > 0 && (
              <section className="ios-section">
                <div className="ios-section-header">需要关注（{errorFeeds.length}）</div>
                <div className="ios-group-card">
                  {errorFeeds.map((f) => (
                    <div key={f.id} className="ios-row sub-feed-row">
                      <button
                        type="button"
                        className="sub-feed-main"
                        onClick={() => onOpenScoped({ feedId: f.id, group: null, title: f.title })}
                      >
                        <span className="ios-icon-tile tone-red"><IconAlert size={16} /></span>
                        <span className="ios-row-main">
                          <span className="ios-row-title">{f.title}</span>
                          <span className="ios-row-sub is-danger">错误：{f.last_error}</span>
                        </span>
                        <span className="status-pill is-error">异常</span>
                      </button>
                      <div className="sub-feed-actions">
                        <button
                          type="button"
                          className="row-icon-btn"
                          title="刷新"
                          disabled={busyId === f.id}
                          onClick={() => void handleRefreshOne(f)}
                        >
                          <IconRefresh size={15} />
                        </button>
                        <button
                          type="button"
                          className="row-icon-btn"
                          title="编辑"
                          onClick={() => {
                            setEditingFeed(f);
                            setEditorOpen(true);
                          }}
                        >
                          <IconEdit size={15} />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              </section>
            )}
          </>
        )}

        <section className="ios-section">
          <div className="ios-section-header">分组与订阅源（{regularFeeds.length}）</div>

          {regularFeeds.length === 0 ? (
            feedsError ? (
              <div className="state-box error">
                <p>加载订阅源失败：{feedsError}</p>
                {onRetryLoad && (
                  <div className="row-actions" style={{ justifyContent: 'center', marginTop: 12 }}>
                    <button type="button" className="btn btn-outline" onClick={onRetryLoad}>
                      重试
                    </button>
                  </div>
                )}
              </div>
            ) : (
              <div className="state-box">
                <p>还没有任何订阅源</p>
                <div className="row-actions" style={{ justifyContent: 'center', marginTop: 12 }}>
                  <button
                    type="button"
                    className="btn btn-accent"
                    onClick={() => {
                      setEditingFeed(null);
                      setEditorOpen(true);
                    }}
                  >
                    添加订阅源
                  </button>
                  <button type="button" className="btn btn-outline" onClick={() => void handleSeedDefaults()}>
                    导入示例源
                  </button>
                </div>
              </div>
            )
          ) : filteredGroups.length === 0 ? (
            <div className="state-box">未找到匹配的订阅源或分组</div>
          ) : (
            <div className="folder-list">
              {filteredGroups.map(([groupName, groupFeeds]) => {
                const isExpanded = Boolean(query) || expandedGroups.has(groupName);
                const groupUnread = groupFeeds.reduce((sum, f) => sum + f.unread_count, 0);
                return (
                  <div key={groupName} className="ios-group-card folder-card">
                    <button
                      type="button"
                      className="ios-row ios-row-btn folder-header"
                      aria-expanded={isExpanded}
                      onClick={() => {
                        if (!query) toggleGroup(groupName);
                      }}
                    >
                      <span className="ios-icon-tile tone-blue"><IconFolder size={16} /></span>
                      <span className="ios-row-main">
                        <span className="ios-row-title">{groupName}</span>
                        <span className="ios-row-sub">{groupFeeds.length} 个订阅源</span>
                      </span>
                      {groupUnread > 0 && <span className="unread-pill">{groupUnread}</span>}
                      <IconChevronRight
                        size={16}
                        className={`ios-chevron folder-chevron ${isExpanded ? 'is-open' : ''}`}
                      />
                    </button>

                    {isExpanded && (
                      <div className="folder-children">
                        {!query && (
                          <button
                            type="button"
                            className="ios-row ios-row-btn folder-all-row"
                            onClick={() => onOpenScoped({ feedId: null, group: groupName, title: groupName })}
                          >
                            <IconLayers size={16} className="folder-all-icon" />
                            <span className="ios-row-main">
                              <span className="ios-row-title">查看全部「{groupName}」文章</span>
                            </span>
                            {groupUnread > 0 && <span className="ios-row-value">{groupUnread} 未读</span>}
                            <IconChevronRight size={15} className="ios-chevron" />
                          </button>
                        )}
                        {groupFeeds.map((f) => {
                          const hasErr = Boolean(f.last_error?.trim());
                          const subText = hasErr
                            ? `错误：${f.last_error}`
                            : !f.enabled
                              ? '已暂停定时更新'
                              : f.last_fetched_at
                                ? `更新于 ${formatRelativeTime(f.last_fetched_at)}`
                                : f.url;
                          return (
                          <div key={f.id} className="ios-row sub-feed-row">
                            <button
                              type="button"
                              className="sub-feed-main"
                              onClick={() => onOpenScoped({ feedId: f.id, group: null, title: f.title })}
                            >
                              <span className="ios-row-main">
                                <span className="ios-row-title">{f.title}</span>
                                <span className={`ios-row-sub ${hasErr ? 'is-danger' : ''}`}>
                                  {subText}
                                </span>
                              </span>
                              {hasErr ? (
                                <span className="status-pill is-error">异常</span>
                              ) : (
                                f.unread_count > 0 && <span className="unread-pill">{f.unread_count}</span>
                              )}
                            </button>
                            <div className="sub-feed-actions">
                              <button
                                type="button"
                                className="row-icon-btn"
                                title="刷新"
                                disabled={busyId === f.id}
                                onClick={() => void handleRefreshOne(f)}
                              >
                                <IconRefresh size={15} />
                              </button>
                              <button
                                type="button"
                                className="row-icon-btn"
                                title="编辑"
                                onClick={() => {
                                  setEditingFeed(f);
                                  setEditorOpen(true);
                                }}
                              >
                                <IconEdit size={15} />
                              </button>
                            </div>
                          </div>
                          );
                        })}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </section>

        <div className="ios-section-footer">
          OPML 导入与导出已统一收纳至「设置 → 数据与存储」。
        </div>
      </main>

      <FeedEditorModal
        open={editorOpen}
        editingFeed={editingFeed}
        onClose={() => setEditorOpen(false)}
        onSaved={onFeedsChanged}
        onDeleted={onFeedDeleted}
        onToast={onToast}
      />

      {saveUrlOpen && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="保存网页到稍后阅读"
          onClick={(e) => {
            if (e.target === e.currentTarget && !savingUrl) setSaveUrlOpen(false);
          }}
        >
          <div className="modal-sheet">
            <div className="modal-header">
              <button
                type="button"
                className="modal-text-btn"
                onClick={() => setSaveUrlOpen(false)}
                disabled={savingUrl}
              >
                取消
              </button>
              <h3>稍后阅读</h3>
              <button
                type="submit"
                form="save-url-form"
                className="modal-text-btn is-primary"
                disabled={savingUrl}
              >
                {savingUrl ? '保存中…' : '保存'}
              </button>
            </div>
            <form id="save-url-form" className="modal-body" onSubmit={handleSaveUrl}>
              <section className="ios-section">
                <div className="ios-section-header">网页信息</div>
                <div className="ios-group-card">
                  <div className="ios-field-row">
                    <label className="ios-field-label" htmlFor="rl-url">链接</label>
                    <input
                      id="rl-url"
                      type="url"
                      className="ios-field-input"
                      placeholder="https://example.com/article"
                      value={saveUrlInput}
                      onChange={(e) => setSaveUrlInput(e.target.value)}
                      required
                    />
                  </div>
                  <div className="ios-field-row">
                    <label className="ios-field-label" htmlFor="rl-title">标题</label>
                    <input
                      id="rl-title"
                      type="text"
                      className="ios-field-input"
                      placeholder="留空自动提取网页标题"
                      value={saveTitleInput}
                      onChange={(e) => setSaveTitleInput(e.target.value)}
                    />
                  </div>
                </div>
              </section>
              <section className="ios-section">
                <div className="ios-section-header">抓取选项</div>
                <div className="ios-group-card">
                  <label className="ios-row ios-row-clickable">
                    <div className="ios-row-main">
                      <div className="ios-row-title">走海外代理抓取</div>
                      <div className="ios-row-sub">适用于国内直连超时的网页</div>
                    </div>
                    <input
                      type="checkbox"
                      className="ios-toggle"
                      checked={saveUseProxy}
                      onChange={(e) => setSaveUseProxy(e.target.checked)}
                    />
                  </label>
                  <label className="ios-row ios-row-clickable">
                    <div className="ios-row-main">
                      <div className="ios-row-title">同时加入星标</div>
                    </div>
                    <input
                      type="checkbox"
                      className="ios-toggle"
                      checked={saveStar}
                      onChange={(e) => setSaveStar(e.target.checked)}
                    />
                  </label>
                </div>
              </section>
            </form>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={confirmMarkAll}
        title="全部标为已读？"
        message="将所有订阅源的未读文章全部标为已读。"
        confirmLabel="确认"
        destructive
        onCancel={() => setConfirmMarkAll(false)}
        onConfirm={() => {
          setConfirmMarkAll(false);
          void handleMarkAllRead();
        }}
      />
    </div>
  );
}
