import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import type { Feed, RetentionStatus } from '@rss-reader/shared';
import { api, formatRelativeTime } from '../api';
import type { ReaderPrefs, ReaderTheme } from '../prefs';

interface FeedsSheetProps {
  open: boolean;
  feeds: Feed[];
  selectedFeedId: number | null;
  selectedGroup: string | null;
  prefs: ReaderPrefs;
  onChangePrefs: (patch: Partial<ReaderPrefs>) => void;
  onBack: () => void;
  onSelectFeed: (feedId: number | null) => void;
  onSelectGroup: (group: string | null) => void;
  onFeedsChanged: () => Promise<void>;
  onLogout: () => Promise<void>;
  onToast: (msg: string) => void;
}

export function FeedsSheet({
  open,
  feeds,
  selectedFeedId,
  selectedGroup,
  prefs,
  onChangePrefs,
  onBack,
  onSelectFeed,
  onSelectGroup,
  onFeedsChanged,
  onLogout,
  onToast
}: FeedsSheetProps) {
  const [url, setUrl] = useState('');
  const [title, setTitle] = useState('');
  const [group, setGroup] = useState('默认');
  const [adding, setAdding] = useState(false);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [refreshingAll, setRefreshingAll] = useState(false);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [editTitle, setEditTitle] = useState('');
  const [editGroup, setEditGroup] = useState('');
  const [retention, setRetention] = useState<RetentionStatus | null>(null);
  const [retentionInput, setRetentionInput] = useState('90');
  const [retentionBusy, setRetentionBusy] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const groupsSummary = useMemo(() => {
    const map = new Map<string, number>();
    for (const f of feeds) {
      const g = f.group_name || '默认';
      map.set(g, (map.get(g) ?? 0) + f.unread_count);
    }
    return Array.from(map.entries()).map(([name, unread]) => ({ name, unread }));
  }, [feeds]);

  useEffect(() => {
    if (!open) return;
    api.getRetentionStatus()
      .then((s) => {
        setRetention(s);
        setRetentionInput(String(s.retentionDays));
      })
      .catch(() => undefined);
  }, [open]);

  async function handleAddFeed(e: FormEvent) {
    e.preventDefault();
    const trimmed = url.trim();
    if (!trimmed) return;
    setAdding(true);
    try {
      const res = await api.createFeed({
        url: trimmed,
        title: title.trim() || undefined,
        group_name: group.trim() || '默认'
      });
      setUrl('');
      setTitle('');
      await onFeedsChanged();
      onToast(
        res.refresh.status === 'ok'
          ? `已添加并抓到 ${res.refresh.added} 条`
          : res.refresh.status === 'not_modified'
            ? '已添加'
            : `已添加，但首次抓取失败：${res.refresh.error}`
      );
    } catch (err) {
      onToast(err instanceof Error ? err.message : '添加失败');
    } finally {
      setAdding(false);
    }
  }

  async function handleSeedDefaults() {
    try {
      const res = await api.seedDefaults();
      await onFeedsChanged();
      onToast(`示例源已导入：新增 ${res.added} 个，跳过 ${res.skipped} 个`);
      void handleRefreshAll();
    } catch (err) {
      onToast(err instanceof Error ? err.message : '导入失败');
    }
  }

  async function handleRefreshAll() {
    setRefreshingAll(true);
    try {
      const res = await api.refreshAllFeeds();
      const added = res.results.reduce((acc, r) => acc + r.added, 0);
      const errs = res.results.filter((r) => r.status === 'error').length;
      await onFeedsChanged();
      onToast(`全部刷新完成：新增 ${added} 条${errs > 0 ? `，${errs} 个源失败` : ''}`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '刷新失败');
    } finally {
      setRefreshingAll(false);
    }
  }

  async function handleRefreshOne(id: number) {
    setBusyId(id);
    try {
      const res = await api.refreshFeed(id);
      await onFeedsChanged();
      if (res.status === 'ok') onToast(`新增 ${res.added} 条`);
      else if (res.status === 'not_modified') onToast('源无更新 (304)');
      else onToast(`抓取失败：${res.error}`);
    } finally {
      setBusyId(null);
    }
  }

  function startEdit(feed: Feed) {
    setEditingId(feed.id);
    setEditTitle(feed.title);
    setEditGroup(feed.group_name);
  }

  async function handleSaveEdit(feed: Feed) {
    const trimmed = editTitle.trim();
    if (!trimmed) {
      onToast('名称不能为空');
      return;
    }
    setBusyId(feed.id);
    try {
      await api.updateFeed(feed.id, { title: trimmed, group_name: editGroup.trim() || '默认' });
      await onFeedsChanged();
      setEditingId(null);
      onToast('已更新订阅信息');
    } catch (err) {
      onToast(err instanceof Error ? err.message : '更新失败');
    } finally {
      setBusyId(null);
    }
  }

  async function handleToggleFlag(feed: Feed, field: 'fetch_fulltext_on_ingest' | 'use_proxy') {
    setBusyId(feed.id);
    try {
      await api.updateFeed(feed.id, { [field]: !feed[field] });
      await onFeedsChanged();
    } catch (err) {
      onToast(err instanceof Error ? err.message : '更新失败');
    } finally {
      setBusyId(null);
    }
  }

  async function handleDelete(feed: Feed) {
    if (!window.confirm(`确定删除订阅源「${feed.title}」及其所有文章？`)) return;
    setBusyId(feed.id);
    try {
      await api.deleteFeed(feed.id);
      if (selectedFeedId === feed.id) onSelectFeed(null);
      await onFeedsChanged();
      onToast('已删除');
    } finally {
      setBusyId(null);
    }
  }

  async function handleOpmlFile(file: File | undefined) {
    if (!file) return;
    try {
      const xml = await file.text();
      const res = await api.importOpml(xml);
      await onFeedsChanged();
      onToast(`OPML 导入完成：新增 ${res.added}，跳过 ${res.skipped}，共 ${res.total}`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : 'OPML 导入失败');
    } finally {
      if (fileInputRef.current) fileInputRef.current.value = '';
    }
  }

  async function handleExportOpml() {
    try {
      const xml = await api.exportOpml();
      const blob = new Blob([xml], { type: 'application/xml;charset=utf-8' });
      const href = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = href;
      a.download = `rss-reader-feeds-${new Date().toISOString().slice(0, 10)}.opml`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(href);
      onToast('已导出 OPML 订阅文件');
    } catch (err) {
      onToast(err instanceof Error ? err.message : 'OPML 导出失败');
    }
  }

  async function handleSaveRetention() {
    const days = Number(retentionInput);
    if (!Number.isFinite(days) || days < 0 || days > 3650) {
      onToast('保留天数需在 0–3650 之间');
      return;
    }
    setRetentionBusy(true);
    try {
      const status = await api.updateRetentionDays(Math.floor(days));
      setRetention(status);
      setRetentionInput(String(status.retentionDays));
      onToast(status.retentionDays === 0 ? '已关闭自动清理' : `已设置保留最近 ${status.retentionDays} 天`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '保存失败');
    } finally {
      setRetentionBusy(false);
    }
  }

  async function handlePurgeNow() {
    const days = Number(retentionInput);
    if (!Number.isFinite(days) || days <= 0) {
      onToast('请先设置大于 0 的保留天数');
      return;
    }
    const hint = retention?.expirableEntries ?? 0;
    if (!window.confirm(`确定清理超过 ${Math.floor(days)} 天且未加星标的旧文章？（当前预计可清理 ${hint} 篇，星标文章永不删除）`)) {
      return;
    }
    setRetentionBusy(true);
    try {
      const res = await api.purgeOldEntries(Math.floor(days));
      const updated = await api.getRetentionStatus();
      setRetention(updated);
      await onFeedsChanged();
      onToast(`清理完成：已删除 ${res.deleted} 篇旧文章，剩余 ${res.remaining} 篇`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '清理失败');
    } finally {
      setRetentionBusy(false);
    }
  }

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="订阅源管理">
      <header className="sheet-header">
        <button type="button" className="icon-btn" onClick={onBack}>
          ← 返回
        </button>
        <div className="sheet-title">订阅源与健康状态</div>
        <button type="button" className="icon-btn" onClick={handleRefreshAll} disabled={refreshingAll}>
          {refreshingAll ? '刷新中…' : '全刷'}
        </button>
      </header>

      <div className="sheet-body diag-body">
        <section className="card">
          <h2>添加订阅源</h2>
          <form className="add-feed-form" onSubmit={handleAddFeed}>
            <input
              type="url"
              className="input"
              placeholder="https://example.com/feed.xml"
              value={url}
              onChange={(e) => setUrl(e.target.value)}
              required
            />
            <input
              type="text"
              className="input"
              placeholder="名称 / 备注（留空自动获取源标题）"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
            />
            <div className="row-actions">
              <input
                type="text"
                className="input input-sm"
                placeholder="分组名"
                value={group}
                onChange={(e) => setGroup(e.target.value)}
              />
              <button type="submit" className="btn btn-accent" disabled={adding}>
                {adding ? '添加中…' : '添加'}
              </button>
            </div>
          </form>

          <div className="row-actions" style={{ marginTop: 10 }}>
            <button type="button" className="btn btn-outline" onClick={() => fileInputRef.current?.click()}>
              导入 OPML
            </button>
            <button type="button" className="btn btn-outline" onClick={() => void handleExportOpml()}>
              导出 OPML
            </button>
            <input
              ref={fileInputRef}
              type="file"
              accept=".opml,.xml,text/xml,application/xml"
              style={{ display: 'none' }}
              onChange={(e) => void handleOpmlFile(e.target.files?.[0])}
            />
            <button type="button" className="btn btn-outline" onClick={handleSeedDefaults}>
              导入示例源
            </button>
          </div>
        </section>

        <section className="card">
          <div className="card-head">
            <h2>已订阅（{feeds.length}）</h2>
            <button
              type="button"
              className="btn btn-sm btn-outline"
              onClick={() => {
                onSelectFeed(null);
                onSelectGroup(null);
                onBack();
              }}
            >
              查看全部源
            </button>
          </div>

          {groupsSummary.length > 1 && (
            <div className="group-filter-chips">
              {groupsSummary.map((g) => (
                <button
                  key={g.name}
                  type="button"
                  className={`group-chip ${selectedGroup === g.name && !selectedFeedId ? 'active' : ''}`}
                  onClick={() => {
                    onSelectFeed(null);
                    onSelectGroup(g.name);
                    onBack();
                  }}
                >
                  {g.name} ({g.unread})
                </button>
              ))}
            </div>
          )}

          {feeds.length === 0 ? (
            <div className="state-box">暂无订阅源，点上方「一键导入 4 个示例源」或导入 OPML</div>
          ) : (
            <ul className="feeds-list">
              {feeds.map((f) => (
                <li key={f.id} className={`feed-card ${selectedFeedId === f.id ? 'selected' : ''}`}>
                  <div className="feed-card-top">
                    <button
                      type="button"
                      className="feed-card-title"
                      onClick={() => {
                        onSelectGroup(null);
                        onSelectFeed(f.id);
                        onBack();
                      }}
                    >
                      <span>{f.title}</span>
                      <span className="group-pill">{f.group_name}</span>
                    </button>
                    <span className="unread-pill">{f.unread_count}</span>
                  </div>

                  <div className="feed-card-meta">
                    <span>
                      {f.last_fetched_at ? `更新：${formatRelativeTime(f.last_fetched_at)}` : '尚未抓取'}
                    </span>
                    <span>共 {f.total_count} 篇</span>
                  </div>

                  {f.consecutive_failures > 0 && f.last_error && (
                    <div className="feed-error">
                      连续失败 {f.consecutive_failures} 次：{f.last_error}
                    </div>
                  )}

                  <div className="feed-card-actions">
                    <button
                      type="button"
                      className="btn btn-xs btn-outline"
                      disabled={busyId === f.id}
                      onClick={() => handleRefreshOne(f.id)}
                    >
                      刷新
                    </button>
                    <button
                      type="button"
                      className="btn btn-xs btn-outline"
                      disabled={busyId === f.id}
                      onClick={() => startEdit(f)}
                    >
                      编辑
                    </button>
                    <button
                      type="button"
                      className={`btn btn-xs ${f.fetch_fulltext_on_ingest ? 'btn-accent' : 'btn-outline'}`}
                      disabled={busyId === f.id}
                      onClick={() => handleToggleFlag(f, 'fetch_fulltext_on_ingest')}
                    >
                      入库全文
                    </button>
                    <button
                      type="button"
                      className={`btn btn-xs ${f.use_proxy ? 'btn-accent' : 'btn-outline'}`}
                      disabled={busyId === f.id}
                      onClick={() => handleToggleFlag(f, 'use_proxy')}
                    >
                      走代理
                    </button>
                    <button
                      type="button"
                      className="btn btn-xs btn-danger-ghost"
                      disabled={busyId === f.id}
                      onClick={() => handleDelete(f)}
                    >
                      删除
                    </button>
                  </div>

                  {editingId === f.id && (
                    <div className="feed-edit-box">
                      <input
                        type="text"
                        className="input input-sm"
                        placeholder="名称 / 备注"
                        value={editTitle}
                        onChange={(e) => setEditTitle(e.target.value)}
                      />
                      <div className="row-actions">
                        <input
                          type="text"
                          className="input input-sm"
                          placeholder="分组名"
                          value={editGroup}
                          onChange={(e) => setEditGroup(e.target.value)}
                        />
                        <button
                          type="button"
                          className="btn btn-xs btn-accent"
                          disabled={busyId === f.id}
                          onClick={() => void handleSaveEdit(f)}
                        >
                          保存
                        </button>
                        <button
                          type="button"
                          className="btn btn-xs btn-outline"
                          onClick={() => setEditingId(null)}
                        >
                          取消
                        </button>
                      </div>
                    </div>
                  )}
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="card">
          <h2>显示偏好与数据治理</h2>

          <div className="prefs-row" style={{ marginBottom: 10 }}>
            <span className="prefs-label">主题</span>
            <div className="prefs-chips">
              {([
                ['system', '跟随系统'],
                ['light', '浅色'],
                ['dark', '深色']
              ] as Array<[ReaderTheme, string]>).map(([val, label]) => (
                <button
                  key={val}
                  type="button"
                  className={`prefs-chip ${prefs.theme === val ? 'active' : ''}`}
                  onClick={() => onChangePrefs({ theme: val })}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          <label className="inline-check" style={{ marginBottom: 12 }}>
            <input
              type="checkbox"
              checked={prefs.showThumbnails}
              onChange={(e) => onChangePrefs({ showThumbnails: e.target.checked })}
            />
            <span>时间线卡片显示首图缩略图</span>
          </label>

          <div className="form-section" style={{ marginTop: 6 }}>
            <div className="form-label">自动清理旧文章（星标永不删除）</div>
            {retention && (
              <div className="meta-muted">
                共 {retention.totalEntries} 篇 · 星标 {retention.starredEntries} 篇 · 可清理 {retention.expirableEntries} 篇
                {retention.lastPurgeAt ? ` · 上次清理：${formatRelativeTime(retention.lastPurgeAt)}` : ''}
              </div>
            )}
            <div className="retention-row">
              <select
                className="input input-sm"
                value={retentionInput}
                onChange={(e) => setRetentionInput(e.target.value)}
              >
                <option value="30">保留最近 30 天</option>
                <option value="60">保留最近 60 天</option>
                <option value="90">保留最近 90 天（推荐）</option>
                <option value="180">保留最近 180 天</option>
                <option value="365">保留最近 365 天</option>
                <option value="0">不自动清理</option>
              </select>
              <button
                type="button"
                className="btn btn-sm btn-outline"
                disabled={retentionBusy}
                onClick={() => void handleSaveRetention()}
              >
                保存
              </button>
              <button
                type="button"
                className="btn btn-sm btn-danger-ghost"
                disabled={retentionBusy || Number(retentionInput) <= 0}
                onClick={() => void handlePurgeNow()}
              >
                立即清理
              </button>
            </div>
          </div>
        </section>

        <section className="card">
          <div className="card-head">
            <h2>会话</h2>
            <button type="button" className="btn btn-sm btn-outline" onClick={onLogout}>
              退出登录
            </button>
          </div>
        </section>
      </div>
    </aside>
  );
}
