import { useEffect, useRef, useState } from 'react';
import type { RetentionStatus } from '@rss-reader/shared';
import { api, formatRelativeTime } from '../api';
import { ConfirmDialog } from './ConfirmDialog';
import { IconBack } from './Icons';

interface DataSettingsSheetProps {
  open: boolean;
  onBack: () => void;
  onDataChanged: () => Promise<void>;
  onRetentionUpdated: (status: RetentionStatus) => void;
  onToast: (msg: string) => void;
}

export function DataSettingsSheet({
  open,
  onBack,
  onDataChanged,
  onRetentionUpdated,
  onToast
}: DataSettingsSheetProps) {
  const [retention, setRetention] = useState<RetentionStatus | null>(null);
  const [busy, setBusy] = useState(false);
  const [loadingStatus, setLoadingStatus] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [confirmPurge, setConfirmPurge] = useState(false);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const onRetentionUpdatedRef = useRef(onRetentionUpdated);
  onRetentionUpdatedRef.current = onRetentionUpdated;

  async function loadRetentionStatus(cancelledRef?: { cancelled: boolean }) {
    setLoadingStatus(true);
    setLoadError(null);
    try {
      const s = await api.getRetentionStatus();
      if (cancelledRef?.cancelled) return;
      setRetention(s);
      onRetentionUpdatedRef.current(s);
    } catch (err) {
      if (cancelledRef?.cancelled) return;
      setLoadError(err instanceof Error ? err.message : '读取留存统计失败');
    } finally {
      if (!cancelledRef?.cancelled) {
        setLoadingStatus(false);
      }
    }
  }

  useEffect(() => {
    if (!open) return;
    const ref = { cancelled: false };
    void loadRetentionStatus(ref);
    return () => {
      ref.cancelled = true;
    };
  }, [open]);

  async function handleRetentionChange(days: number) {
    setBusy(true);
    try {
      const status = await api.updateRetentionDays(days);
      setRetention(status);
      onRetentionUpdated(status);
      onToast(status.retentionDays === 0 ? '已设为永久保留' : `已设为保留最近 ${status.retentionDays} 天`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '保存失败');
    } finally {
      setBusy(false);
    }
  }

  function handleRequestPurge() {
    const days = retention?.retentionDays ?? 0;
    if (days <= 0) {
      onToast('请先选择大于 0 的保留天数');
      return;
    }
    setConfirmPurge(true);
  }

  async function handleConfirmPurge() {
    setConfirmPurge(false);
    const days = retention?.retentionDays ?? 0;
    if (days <= 0) return;
    setBusy(true);
    try {
      const res = await api.purgeOldEntries(days);
      const updated = await api.getRetentionStatus();
      setRetention(updated);
      onRetentionUpdated(updated);
      await onDataChanged();
      onToast(`已清理 ${res.deleted} 篇旧文章，剩余 ${res.remaining} 篇`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '清理失败');
    } finally {
      setBusy(false);
    }
  }

  async function handleOpmlFile(file: File | undefined) {
    if (!file) return;
    try {
      const xml = await file.text();
      const res = await api.importOpml(xml);
      await onDataChanged();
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

  async function handleSeedDefaults() {
    setBusy(true);
    try {
      const res = await api.seedDefaults();
      await onDataChanged();
      onToast(`示例源已导入：新增 ${res.added} 个，跳过 ${res.skipped} 个`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '导入失败');
    } finally {
      setBusy(false);
    }
  }

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="数据与存储">
      <header className="sheet-header">
        <button type="button" className="icon-btn header-back-btn" onClick={onBack}>
          <IconBack size={16} />
          <span>设置</span>
        </button>
        <div className="sheet-title">数据与存储</div>
        <span style={{ width: 62 }} aria-hidden="true" />
      </header>

      <div className="sheet-body diag-body">
        {loadError && (
          <section className="ios-section">
            <div className="ios-group-card">
              <div className="ios-row is-static">
                <div className="ios-row-main">
                  <div className="ios-row-title">读取统计失败</div>
                  <div className="ios-row-sub is-danger">{loadError}</div>
                </div>
                <button
                  type="button"
                  className="btn btn-outline"
                  disabled={loadingStatus}
                  onClick={() => void loadRetentionStatus()}
                >
                  重试
                </button>
              </div>
            </div>
          </section>
        )}

        <section className="ios-section">
          <div className="ios-section-header">文章统计</div>
          <div className="ios-group-card">
            <div className="ios-row is-static">
              <div className="ios-row-main">
                <div className="ios-row-title">文章总数</div>
              </div>
              <span className="ios-row-value">
                {retention ? `${retention.totalEntries} 篇` : loadError ? '读取失败' : '读取中…'}
              </span>
            </div>
            <div className="ios-row is-static">
              <div className="ios-row-main">
                <div className="ios-row-title">星标收藏</div>
                <div className="ios-row-sub">星标文章永久保留，不受自动清理影响</div>
              </div>
              <span className="ios-row-value">{retention ? `${retention.starredEntries} 篇` : ''}</span>
            </div>
            <div className="ios-row is-static">
              <div className="ios-row-main">
                <div className="ios-row-title">可清理旧文章</div>
                {retention?.lastPurgeAt && (
                  <div className="ios-row-sub">上次清理：{formatRelativeTime(retention.lastPurgeAt)}</div>
                )}
              </div>
              <span className="ios-row-value">{retention ? `${retention.expirableEntries} 篇` : ''}</span>
            </div>
          </div>
        </section>

        <section className="ios-section">
          <div className="ios-section-header">自动留存与清理</div>
          <div className="ios-group-card">
            <div className="ios-row is-static">
              <div className="ios-row-main">
                <div className="ios-row-title">文章保留天数</div>
              </div>
              <select
                className="ios-select"
                value={retention?.retentionDays ?? 90}
                disabled={busy || !retention}
                onChange={(e) => void handleRetentionChange(Number(e.target.value))}
              >
                <option value={30}>保留 30 天</option>
                <option value={60}>保留 60 天</option>
                <option value={90}>保留 90 天</option>
                <option value={180}>保留 180 天</option>
                <option value={365}>保留 365 天</option>
                <option value={0}>永久保留</option>
              </select>
            </div>
            <button
              type="button"
              className="ios-row ios-row-btn is-danger"
              disabled={busy || !retention || retention.retentionDays <= 0}
              onClick={handleRequestPurge}
            >
              立即清理过期未星标文章
            </button>
          </div>
          <div className="ios-section-footer">自动清理仅删除超期且未加星标的旧文章。</div>
        </section>

        <section className="ios-section">
          <div className="ios-section-header">OPML 订阅迁移</div>
          <div className="ios-group-card">
            <button
              type="button"
              className="ios-row ios-row-btn is-accent"
              onClick={() => fileInputRef.current?.click()}
            >
              导入 OPML 文件
            </button>
            <button
              type="button"
              className="ios-row ios-row-btn is-accent"
              onClick={() => void handleExportOpml()}
            >
              导出 OPML 文件
            </button>
            <button
              type="button"
              className="ios-row ios-row-btn"
              disabled={busy}
              onClick={() => void handleSeedDefaults()}
            >
              导入示例订阅源
            </button>
            <input
              ref={fileInputRef}
              type="file"
              accept=".opml,.xml,text/xml,application/xml"
              style={{ display: 'none' }}
              onChange={(e) => void handleOpmlFile(e.target.files?.[0])}
            />
          </div>
        </section>
      </div>

      <ConfirmDialog
        open={confirmPurge}
        title="清理过期文章？"
        message={`将立即删除超过 ${retention?.retentionDays ?? 0} 天且未加星标的旧文章（预计 ${retention?.expirableEntries ?? 0} 篇），星标文章不受影响。`}
        confirmLabel="清理"
        destructive
        onCancel={() => setConfirmPurge(false)}
        onConfirm={() => void handleConfirmPurge()}
      />
    </aside>
  );
}
