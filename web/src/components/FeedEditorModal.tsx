import { useEffect, useState, type FormEvent } from 'react';
import type { Feed } from '@rss-reader/shared';
import { api } from '../api';
import { ConfirmDialog } from './ConfirmDialog';

interface FeedEditorModalProps {
  open: boolean;
  editingFeed: Feed | null;
  onClose: () => void;
  onSaved: () => Promise<void>;
  onDeleted?: (feedId: number) => void;
  onToast: (msg: string) => void;
}

export function FeedEditorModal({
  open,
  editingFeed,
  onClose,
  onSaved,
  onDeleted,
  onToast
}: FeedEditorModalProps) {
  const isNew = editingFeed === null;
  const [url, setUrl] = useState('');
  const [title, setTitle] = useState('');
  const [group, setGroup] = useState('默认');
  const [fetchFulltext, setFetchFulltext] = useState(false);
  const [useProxy, setUseProxy] = useState(false);
  const [enabled, setEnabled] = useState(true);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!open) return;
    if (editingFeed) {
      setUrl(editingFeed.url);
      setTitle(editingFeed.title);
      setGroup(editingFeed.group_name || '默认');
      setFetchFulltext(Boolean(editingFeed.fetch_fulltext_on_ingest));
      setUseProxy(Boolean(editingFeed.use_proxy));
      setEnabled(Boolean(editingFeed.enabled));
    } else {
      setUrl('');
      setTitle('');
      setGroup('默认');
      setFetchFulltext(false);
      setUseProxy(false);
      setEnabled(true);
    }
    setConfirmDelete(false);
  }, [open, editingFeed]);

  if (!open) return null;

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (isNew) {
      const trimmed = url.trim();
      if (!trimmed) return;
      setSaving(true);
      try {
        const res = await api.createFeed({
          url: trimmed,
          title: title.trim() || undefined,
          group_name: group.trim() || '默认'
        });
        if (fetchFulltext || useProxy) {
          await api.updateFeed(res.feed.id, {
            fetch_fulltext_on_ingest: fetchFulltext,
            use_proxy: useProxy
          });
        }
        await onSaved();
        onClose();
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
        setSaving(false);
      }
    } else if (editingFeed) {
      const trimmedTitle = title.trim();
      if (!trimmedTitle) {
        onToast('名称不能为空');
        return;
      }
      setSaving(true);
      try {
        await api.updateFeed(editingFeed.id, {
          title: trimmedTitle,
          group_name: group.trim() || '默认',
          enabled,
          fetch_fulltext_on_ingest: fetchFulltext,
          use_proxy: useProxy
        });
        await onSaved();
        onClose();
        onToast('已保存订阅设置');
      } catch (err) {
        onToast(err instanceof Error ? err.message : '更新失败');
      } finally {
        setSaving(false);
      }
    }
  }

  async function handleConfirmDelete() {
    if (!editingFeed) return;
    setConfirmDelete(false);
    setSaving(true);
    try {
      await api.deleteFeed(editingFeed.id);
      onDeleted?.(editingFeed.id);
      await onSaved();
      onClose();
      onToast('已删除订阅源');
    } catch (err) {
      onToast(err instanceof Error ? err.message : '删除失败');
    } finally {
      setSaving(false);
    }
  }

  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label={isNew ? '添加订阅源' : '编辑订阅源'}
      onClick={(e) => {
        if (e.target === e.currentTarget && !saving) onClose();
      }}
    >
      <div className="modal-sheet">
        <div className="modal-header">
          <button type="button" className="modal-text-btn" onClick={onClose} disabled={saving}>
            取消
          </button>
          <h3>{isNew ? '添加订阅源' : '编辑订阅源'}</h3>
          <button
            type="submit"
            form="feed-editor-form"
            className="modal-text-btn is-primary"
            disabled={saving}
          >
            {saving ? '保存中…' : isNew ? '添加' : '保存'}
          </button>
        </div>

        <form id="feed-editor-form" className="modal-body" onSubmit={handleSubmit}>
          <section className="ios-section">
            <div className="ios-section-header">基本信息</div>
            <div className="ios-group-card">
              {isNew ? (
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="feed-url">地址</label>
                  <input
                    id="feed-url"
                    type="url"
                    className="ios-field-input"
                    placeholder="https://example.com/feed.xml"
                    value={url}
                    onChange={(e) => setUrl(e.target.value)}
                    required
                  />
                </div>
              ) : (
                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">订阅地址</div>
                    <div className="ios-row-sub is-break">{editingFeed.url}</div>
                  </div>
                </div>
              )}
              <div className="ios-field-row">
                <label className="ios-field-label" htmlFor="feed-title">名称</label>
                <input
                  id="feed-title"
                  type="text"
                  className="ios-field-input"
                  placeholder={isNew ? '留空自动获取源标题' : '订阅源备注名称'}
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                />
              </div>
              <div className="ios-field-row">
                <label className="ios-field-label" htmlFor="feed-group">分组</label>
                <input
                  id="feed-group"
                  type="text"
                  className="ios-field-input"
                  placeholder="默认"
                  value={group}
                  onChange={(e) => setGroup(e.target.value)}
                />
              </div>
            </div>
          </section>

          <section className="ios-section">
            <div className="ios-section-header">抓取选项</div>
            <div className="ios-group-card">
              <label className="ios-row ios-row-clickable">
                <div className="ios-row-main">
                  <div className="ios-row-title">走海外代理 / 中继</div>
                  <div className="ios-row-sub">适用于国内直连超时的源</div>
                </div>
                <input
                  type="checkbox"
                  className="ios-toggle"
                  checked={useProxy}
                  onChange={(e) => setUseProxy(e.target.checked)}
                />
              </label>
              <label className="ios-row ios-row-clickable">
                <div className="ios-row-main">
                  <div className="ios-row-title">入库自动抓全文</div>
                </div>
                <input
                  type="checkbox"
                  className="ios-toggle"
                  checked={fetchFulltext}
                  onChange={(e) => setFetchFulltext(e.target.checked)}
                />
              </label>
              {!isNew && (
                <label className="ios-row ios-row-clickable">
                  <div className="ios-row-main">
                    <div className="ios-row-title">启用定时更新</div>
                  </div>
                  <input
                    type="checkbox"
                    className="ios-toggle"
                    checked={enabled}
                    onChange={(e) => setEnabled(e.target.checked)}
                  />
                </label>
              )}
            </div>
          </section>

          {!isNew && (
            <div className="ios-group-card">
              <button
                type="button"
                className="ios-row ios-row-btn is-danger is-centered"
                disabled={saving}
                onClick={() => setConfirmDelete(true)}
              >
                删除此订阅源
              </button>
            </div>
          )}
        </form>
      </div>

      <ConfirmDialog
        open={confirmDelete}
        title={`删除「${editingFeed?.title || ''}」？`}
        message="该订阅源及其关联文章都会从服务端删除，无法恢复。"
        confirmLabel="删除"
        destructive
        onCancel={() => setConfirmDelete(false)}
        onConfirm={() => void handleConfirmDelete()}
      />
    </div>
  );
}
