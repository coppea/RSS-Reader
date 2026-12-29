import { useEffect, useMemo, useState } from 'react';
import type { EntryFilter, Feed } from '@rss-reader/shared';
import { api, formatRelativeTime } from '../api';
import { FeedEditorModal } from './FeedEditorModal';
import {
  IconAlert,
  IconChevronRight,
  IconEdit,
  IconEyeOff,
  IconFolder,
  IconInbox,
  IconLayers,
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
  onOpenScoped: (target: ScopedViewTarget) => void;
  onFeedsChanged: () => Promise<void>;
  onFeedDeleted?: (feedId: number) => void;
  onToast: (msg: string) => void;
}

export function SubscriptionsTab({
  feeds,
  unreadTotal,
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

  const grouped = useMemo(() => {
    const map = new Map<string, Feed[]>();
    for (const f of feeds) {
      const g = f.group_name?.trim() || '默认';
      const list = map.get(g) ?? [];
      list.push(f);
      map.set(g, list);
    }
    return Array.from(map.entries()).sort((a, b) => a[0].localeCompare(b[0], 'zh-CN'));
  }, [feeds]);

  const errorFeeds = useMemo(
    () => feeds.filter((f) => f.consecutive_failures > 0 && f.last_error),
    [feeds]
  );

  useEffect(() => {
    if (expandInitialized || grouped.length === 0) return;
    if (feeds.length <= 12 || grouped.length <= 2) {
      setExpandedGroups(new Set(grouped.map(([name]) => name)));
    } else {
      setExpandedGroups(new Set());
    }
    setExpandInitialized(true);
  }, [expandInitialized, feeds.length, grouped]);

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

  const allExpanded = grouped.length > 0 && grouped.every(([name]) => expandedGroups.has(name));

  function toggleGroup(name: string) {
    setExpandedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(name)) next.delete(name);
      else next.add(name);
      return next;
    });
  }

  function handleToggleExpandAll() {
    if (allExpanded) {
      setExpandedGroups(new Set());
    } else {
      setExpandedGroups(new Set(grouped.map(([name]) => name)));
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

  return (
    <div className="tab-page">
      <header className="app-header">
        <div className="header-inner">
          <div className="brand">
            <h1>订阅</h1>
          </div>
          <div className="header-actions">
            <button
              type="button"
              className="icon-btn icon-btn-primary header-add-btn"
              onClick={() => {
                setEditingFeed(null);
                setEditorOpen(true);
              }}
            >
              <IconPlus size={16} />
              <span>添加</span>
            </button>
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
                          <span className="ios-row-sub is-danger">{f.last_error}</span>
                        </span>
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
          <div className="ios-section-header-row">
            <span className="ios-section-header">分组与订阅源（{feeds.length}）</span>
            {grouped.length > 0 && !query && (
              <button type="button" className="ios-section-link" onClick={handleToggleExpandAll}>
                {allExpanded ? '全部收起' : '全部展开'}
              </button>
            )}
          </div>

          {feeds.length === 0 ? (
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
                        {groupFeeds.map((f) => (
                          <div key={f.id} className="ios-row sub-feed-row">
                            <button
                              type="button"
                              className="sub-feed-main"
                              onClick={() => onOpenScoped({ feedId: f.id, group: null, title: f.title })}
                            >
                              <span className="ios-row-main">
                                <span className="ios-row-title">{f.title}</span>
                                <span className={`ios-row-sub ${f.consecutive_failures > 0 && f.last_error ? 'is-danger' : ''}`}>
                                  {f.consecutive_failures > 0 && f.last_error
                                    ? f.last_error
                                    : f.last_fetched_at
                                      ? `更新于 ${formatRelativeTime(f.last_fetched_at)}`
                                      : '尚未抓取'}
                                </span>
                              </span>
                              {f.unread_count > 0 && <span className="unread-pill">{f.unread_count}</span>}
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
    </div>
  );
}
