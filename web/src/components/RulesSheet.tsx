import { useMemo, useState } from 'react';
import type {
  CreateRuleInput,
  Feed,
  Rule,
  RuleActions,
  RuleCondition,
  RuleField,
  RuleOperator,
  RulePreviewResult,
  RuleRewrite,
  RuleScope
} from '@rss-reader/shared';
import { api } from '../api';
import { ConfirmDialog } from './ConfirmDialog';
import { IconBack, IconEdit, IconPlay, IconPlus, IconTrash, IconX } from './Icons';

interface RulesSheetProps {
  open: boolean;
  rules: Rule[];
  feeds: Feed[];
  rulesError?: string | null;
  onRetryLoad?: () => void;
  onBack: () => void;
  onRulesChanged: () => Promise<void>;
  onToast: (msg: string) => void;
}

const FIELD_LABELS: Record<RuleField, string> = {
  title: '标题',
  plain_text: '正文',
  author: '作者',
  url: 'URL',
  domain: '域名',
  feed_title: '源名称'
};

const OP_LABELS: Record<RuleOperator, string> = {
  contains: '包含',
  not_contains: '不包含',
  equals: '等于',
  regex: '正则'
};

function summarizeActions(a: RuleActions): string[] {
  const list: string[] = [];
  if (a.hide) list.push('隐藏');
  if (a.collapse) list.push('折叠');
  if (a.mark_read) list.push('标读');
  if (a.star) list.push('星标');
  if (a.label?.trim()) list.push(a.label.trim());
  if (a.prefer_iframe) list.push('原页');
  if (a.auto_extract) list.push('抓全文');
  if (a.rewrites && a.rewrites.length > 0) list.push(`改写×${a.rewrites.length}`);
  if (a.skip_ai) list.push('跳过AI');
  if (a.auto_summary) list.push('自动总结');
  if (a.auto_translate) list.push('自动翻译');
  return list;
}

function emptyDraft(): {
  id: number | null;
  name: string;
  scope: RuleScope;
  feed_id: number | null;
  group_name: string;
  priority: number;
  enabled: boolean;
  mode: 'all' | 'any';
  conditions: RuleCondition[];
  actions: RuleActions;
  rewrites: RuleRewrite[];
  replayAfter: boolean;
} {
  return {
    id: null,
    name: '',
    scope: 'global',
    feed_id: null,
    group_name: '',
    priority: 100,
    enabled: true,
    mode: 'any',
    conditions: [],
    actions: {},
    rewrites: [],
    replayAfter: true
  };
}

export function RulesSheet({
  open,
  rules,
  feeds,
  rulesError,
  onRetryLoad,
  onBack,
  onRulesChanged,
  onToast
}: RulesSheetProps) {
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(() => emptyDraft());
  const [saving, setSaving] = useState(false);
  const [replaying, setReplaying] = useState(false);
  const [previewing, setPreviewing] = useState(false);
  const [preview, setPreview] = useState<RulePreviewResult | null>(null);
  const [pendingDelete, setPendingDelete] = useState<Rule | null>(null);

  const groups = useMemo(() => {
    const s = new Set<string>();
    for (const f of feeds) {
      if (f.group_name) s.add(f.group_name);
    }
    return [...s].sort();
  }, [feeds]);

  function startCreate() {
    setDraft(emptyDraft());
    setPreview(null);
    setEditing(true);
  }

  function startEdit(rule: Rule) {
    setDraft({
      id: rule.id,
      name: rule.name,
      scope: rule.scope,
      feed_id: rule.feed_id,
      group_name: rule.group_name || '',
      priority: rule.priority,
      enabled: rule.enabled,
      mode: rule.match?.mode || 'any',
      conditions: rule.match?.conditions ? rule.match.conditions.map((c) => ({ ...c })) : [],
      actions: { ...rule.actions },
      rewrites: rule.actions?.rewrites ? rule.actions.rewrites.map((r) => ({ ...r })) : [],
      replayAfter: true
    });
    setPreview(null);
    setEditing(true);
  }

  function buildPayload(): CreateRuleInput {
    const cleanConds = draft.conditions.filter((c) => c.value.trim().length > 0);
    const cleanRewrites = draft.rewrites.filter((r) => r.pattern.length > 0);
    const actions: RuleActions = {
      ...draft.actions,
      label: draft.actions.label?.trim() || undefined,
      rewrites: cleanRewrites.length > 0 ? cleanRewrites : undefined
    };
    return {
      name: draft.name.trim(),
      scope: draft.scope,
      feed_id: draft.scope === 'feed' ? draft.feed_id : null,
      group_name: draft.scope === 'group' ? draft.group_name || null : null,
      priority: Number(draft.priority) || 100,
      enabled: draft.enabled,
      match: {
        mode: draft.mode,
        conditions: cleanConds
      },
      actions,
      replayAfter: draft.replayAfter
    };
  }

  async function handlePreview() {
    setPreviewing(true);
    setPreview(null);
    try {
      const res = await api.previewRule(buildPayload());
      setPreview(res);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '预览失败');
    } finally {
      setPreviewing(false);
    }
  }

  async function handleSave() {
    if (!draft.name.trim()) {
      onToast('请填写规则名称');
      return;
    }
    setSaving(true);
    try {
      const payload = buildPayload();
      if (draft.id != null) {
        const res = await api.updateRule(draft.id, payload);
        onToast(
          res.replay
            ? `已更新并重放 ${res.replay.processed} 篇`
            : '规则已更新'
        );
      } else {
        const res = await api.createRule(payload);
        onToast(
          res.replay
            ? `已创建并重放 ${res.replay.processed} 篇`
            : '规则已创建'
        );
      }
      await onRulesChanged();
      setEditing(false);
      setPreview(null);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '保存失败');
    } finally {
      setSaving(false);
    }
  }

  async function handleToggleEnabled(rule: Rule) {
    try {
      await api.updateRule(rule.id, { enabled: !rule.enabled, replayAfter: true });
      await onRulesChanged();
      onToast(!rule.enabled ? '已启用并回放' : '已停用并回放');
    } catch (err) {
      onToast(err instanceof Error ? err.message : '更新失败');
    }
  }

  async function handleConfirmDelete() {
    const rule = pendingDelete;
    if (!rule) return;
    setPendingDelete(null);
    try {
      await api.deleteRule(rule.id, true);
      await onRulesChanged();
      onToast('已删除并回放规则');
    } catch (err) {
      onToast(err instanceof Error ? err.message : '删除失败');
    }
  }

  async function handleReplayAll() {
    if (replaying) return;
    setReplaying(true);
    try {
      const res = await api.replayRules();
      await onRulesChanged();
      onToast(`规则回放完成：处理 ${res.processed} 条，耗时 ${res.durationMs}ms`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '回放失败');
    } finally {
      setReplaying(false);
    }
  }

  function renderScopeLabel(rule: Rule): string {
    if (rule.scope === 'global') return '全局';
    if (rule.scope === 'group') return rule.group_name?.trim() || '分组';
    const feed = feeds.find((f) => f.id === rule.feed_id);
    return feed ? feed.title : '单源';
  }

  function toggleAction(key: keyof RuleActions) {
    setDraft((prev) => ({
      ...prev,
      actions: {
        ...prev.actions,
        [key]: !prev.actions[key]
      }
    }));
  }

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="内容规则">
      <header className="sheet-header">
        <button type="button" className="icon-btn header-back-btn" onClick={editing ? () => setEditing(false) : onBack}>
          <IconBack size={16} />
          <span>{editing ? '规则' : '设置'}</span>
        </button>
        <div className="sheet-title">{editing ? (draft.id ? '编辑规则' : '新建规则') : '内容规则'}</div>
        {editing ? (
          <button
            type="button"
            className="icon-btn icon-btn-primary header-add-btn"
            disabled={saving}
            onClick={() => void handleSave()}
          >
            {saving ? '保存中' : '保存'}
          </button>
        ) : (
          <div className="sheet-header-actions">
            <button
              type="button"
              className="icon-btn icon-btn-round"
              aria-label="重新回放规则"
              title="重新回放规则"
              disabled={replaying}
              onClick={() => void handleReplayAll()}
            >
              <IconPlay size={16} />
            </button>
            <button
              type="button"
              className="icon-btn icon-btn-round"
              aria-label="新建规则"
              title="新建规则"
              onClick={startCreate}
            >
              <IconPlus size={18} />
            </button>
          </div>
        )}
      </header>

      <div className="sheet-body diag-body">
        {editing ? (
          <div className="hub-container" style={{ padding: 0 }}>
            <section className="ios-section">
              <div className="ios-section-header">基本信息</div>
              <div className="ios-group-card">
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="rule-name">名称</label>
                  <input
                    id="rule-name"
                    type="text"
                    className="ios-field-input"
                    placeholder="例如：默认内嵌原页 / 屏蔽推广"
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  />
                </div>
                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">作用域</div>
                  </div>
                  <select
                    className="ios-select"
                    value={draft.scope}
                    onChange={(e) => setDraft({ ...draft, scope: e.target.value as RuleScope })}
                  >
                    <option value="global">全局</option>
                    <option value="group">按分组</option>
                    <option value="feed">按单源</option>
                  </select>
                </div>
                {draft.scope === 'group' && (
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">选择分组</div>
                    </div>
                    <select
                      className="ios-select"
                      value={draft.group_name}
                      onChange={(e) => setDraft({ ...draft, group_name: e.target.value })}
                    >
                      <option value="">请选择…</option>
                      {groups.map((g) => (
                        <option key={g} value={g}>{g}</option>
                      ))}
                    </select>
                  </div>
                )}
                {draft.scope === 'feed' && (
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">选择订阅源</div>
                    </div>
                    <select
                      className="ios-select"
                      style={{ maxWidth: 180 }}
                      value={draft.feed_id ?? ''}
                      onChange={(e) => setDraft({ ...draft, feed_id: e.target.value ? Number(e.target.value) : null })}
                    >
                      <option value="">请选择…</option>
                      {feeds.map((f) => (
                        <option key={f.id} value={f.id}>{f.title}</option>
                      ))}
                    </select>
                  </div>
                )}
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="rule-prio">优先级</label>
                  <input
                    id="rule-prio"
                    type="number"
                    className="ios-field-input"
                    value={draft.priority}
                    onChange={(e) => setDraft({ ...draft, priority: Number(e.target.value) })}
                  />
                </div>
              </div>
            </section>

            <section className="ios-section">
              <div className="ios-section-header">匹配条件</div>
              <div className="ios-group-card">
                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">组合逻辑</div>
                    <div className="ios-row-sub">留空条件时命中作用域内全部文章</div>
                  </div>
                  <select
                    className="ios-select"
                    value={draft.mode}
                    onChange={(e) => setDraft({ ...draft, mode: e.target.value as 'all' | 'any' })}
                  >
                    <option value="any">任一 (OR)</option>
                    <option value="all">全部 (AND)</option>
                  </select>
                </div>

                {draft.conditions.length > 0 && (
                  <div className="ios-editor-cond-card" style={{ borderTop: '1px solid var(--border)' }}>
                    {draft.conditions.map((cond, idx) => (
                      <div key={idx} className="ios-cond-grid">
                        <select
                          className="input input-compact"
                          value={cond.field}
                          onChange={(e) => {
                            const next = [...draft.conditions];
                            next[idx] = { ...cond, field: e.target.value as RuleField };
                            setDraft({ ...draft, conditions: next });
                          }}
                        >
                          {(Object.keys(FIELD_LABELS) as RuleField[]).map((k) => (
                            <option key={k} value={k}>{FIELD_LABELS[k]}</option>
                          ))}
                        </select>
                        <select
                          className="input input-compact"
                          value={cond.op}
                          onChange={(e) => {
                            const next = [...draft.conditions];
                            next[idx] = { ...cond, op: e.target.value as RuleOperator };
                            setDraft({ ...draft, conditions: next });
                          }}
                        >
                          {(Object.keys(OP_LABELS) as RuleOperator[]).map((k) => (
                            <option key={k} value={k}>{OP_LABELS[k]}</option>
                          ))}
                        </select>
                        <input
                          type="text"
                          className="input input-compact"
                          placeholder="匹配内容"
                          value={cond.value}
                          onChange={(e) => {
                            const next = [...draft.conditions];
                            next[idx] = { ...cond, value: e.target.value };
                            setDraft({ ...draft, conditions: next });
                          }}
                        />
                        <button
                          type="button"
                          className="row-icon-btn"
                          aria-label="删除条件"
                          onClick={() => setDraft({ ...draft, conditions: draft.conditions.filter((_, i) => i !== idx) })}
                        >
                          <IconX size={15} />
                        </button>
                      </div>
                    ))}
                  </div>
                )}

                <button
                  type="button"
                  className="ios-row ios-row-btn is-accent is-centered"
                  onClick={() =>
                    setDraft({
                      ...draft,
                      conditions: [...draft.conditions, { field: 'title', op: 'contains', value: '' }]
                    })
                  }
                >
                  + 添加条件
                </button>
              </div>
            </section>

            <section className="ios-section">
              <div className="ios-section-header">执行动作</div>
              <div className="ios-group-card">
                <div className="ios-action-chips">
                  {[
                    ['hide', '隐藏'],
                    ['collapse', '折叠'],
                    ['mark_read', '标读'],
                    ['star', '星标'],
                    ['prefer_iframe', '原页'],
                    ['auto_extract', '抓全文'],
                    ['skip_ai', '跳过AI'],
                    ['auto_summary', '自动总结'],
                    ['auto_translate', '自动翻译']
                  ].map(([key, label]) => (
                    <label key={key} className="action-chip">
                      <input
                        type="checkbox"
                        checked={Boolean(draft.actions[key as keyof RuleActions])}
                        onChange={() => toggleAction(key as keyof RuleActions)}
                      />
                      <span>{label}</span>
                    </label>
                  ))}
                </div>
                <div className="ios-field-row" style={{ borderTop: '1px solid var(--border)' }}>
                  <label className="ios-field-label" htmlFor="rule-label">标签</label>
                  <input
                    id="rule-label"
                    type="text"
                    className="ios-field-input"
                    placeholder="可选，如：推广 / 必读"
                    value={draft.actions.label || ''}
                    onChange={(e) => setDraft({ ...draft, actions: { ...draft.actions, label: e.target.value } })}
                  />
                </div>
              </div>
            </section>

            <section className="ios-section">
              <div className="ios-section-header">内容改写（可选）</div>
              <div className="ios-group-card">
                {draft.rewrites.length > 0 && (
                  <div className="ios-editor-cond-card">
                    {draft.rewrites.map((rw, idx) => (
                      <div key={idx} className="ios-rewrite-grid">
                        <select
                          className="input input-compact"
                          value={rw.target}
                          onChange={(e) => {
                            const next = [...draft.rewrites];
                            next[idx] = { ...rw, target: e.target.value as 'title' | 'html' };
                            setDraft({ ...draft, rewrites: next });
                          }}
                        >
                          <option value="title">标题</option>
                          <option value="html">正文HTML</option>
                        </select>
                        <input
                          type="text"
                          className="input input-compact"
                          placeholder="查找"
                          value={rw.pattern}
                          onChange={(e) => {
                            const next = [...draft.rewrites];
                            next[idx] = { ...rw, pattern: e.target.value };
                            setDraft({ ...draft, rewrites: next });
                          }}
                        />
                        <input
                          type="text"
                          className="input input-compact"
                          placeholder="替换为"
                          value={rw.replacement}
                          onChange={(e) => {
                            const next = [...draft.rewrites];
                            next[idx] = { ...rw, replacement: e.target.value };
                            setDraft({ ...draft, rewrites: next });
                          }}
                        />
                        <label className="inline-check">
                          <input
                            type="checkbox"
                            checked={Boolean(rw.isRegex)}
                            onChange={(e) => {
                              const next = [...draft.rewrites];
                              next[idx] = { ...rw, isRegex: e.target.checked };
                              setDraft({ ...draft, rewrites: next });
                            }}
                          />
                          正则
                        </label>
                        <button
                          type="button"
                          className="row-icon-btn"
                          aria-label="删除改写"
                          onClick={() => setDraft({ ...draft, rewrites: draft.rewrites.filter((_, i) => i !== idx) })}
                        >
                          <IconX size={15} />
                        </button>
                      </div>
                    ))}
                  </div>
                )}
                <button
                  type="button"
                  className="ios-row ios-row-btn is-accent is-centered"
                  onClick={() =>
                    setDraft({
                      ...draft,
                      rewrites: [...draft.rewrites, { target: 'title', pattern: '', replacement: '', isRegex: false }]
                    })
                  }
                >
                  + 添加改写
                </button>
              </div>
              <div className="ios-section-footer">改写仅影响展示，不破坏原文库。</div>
            </section>

            <section className="ios-section">
              <div className="ios-section-header">应用与预览</div>
              <div className="ios-group-card">
                <label className="ios-row ios-row-clickable">
                  <div className="ios-row-main">
                    <div className="ios-row-title">保存后立即回放存量文章</div>
                    <div className="ios-row-sub">可随时停用或删除规则撤销</div>
                  </div>
                  <input
                    type="checkbox"
                    className="ios-toggle"
                    checked={draft.replayAfter}
                    onChange={(e) => setDraft({ ...draft, replayAfter: e.target.checked })}
                  />
                </label>
                <button
                  type="button"
                  className="ios-row ios-row-btn is-accent is-centered"
                  disabled={previewing}
                  onClick={() => void handlePreview()}
                >
                  {previewing ? '预览中…' : '预览命中效果'}
                </button>
              </div>

              {preview && (
                <div className="ios-group-card sheet-section-pad">
                  <div className="preview-summary" style={{ margin: 0, fontSize: 13 }}>
                    最近 {preview.checked} 篇中命中 <strong>{preview.matched}</strong> 篇
                  </div>
                  {preview.samples.length > 0 && (
                    <ul className="preview-list">
                      {preview.samples.map((s) => (
                        <li key={s.id}>
                          <span className="source-tag" style={{ marginRight: 6 }}>{s.feed_title}</span>
                          {s.title}
                        </li>
                      ))}
                    </ul>
                  )}
                </div>
              )}
            </section>
          </div>
        ) : rules.length === 0 ? (
          rulesError ? (
            <div className="state-box error">
              <p>加载规则失败：{rulesError}</p>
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
              <p>暂无规则</p>
              <p className="meta-muted" style={{ whiteSpace: 'normal', marginBottom: 14 }}>
                点击右上角加号新建规则，可按关键词、域名或单源自动隐藏、折叠、打标或内嵌原页。
              </p>
              <button type="button" className="btn btn-accent" onClick={startCreate}>
                新建规则
              </button>
            </div>
          )
        ) : (
          <>
            {rulesError && (
              <section className="ios-section">
                <div className="ios-group-card">
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">规则列表刷新失败</div>
                      <div className="ios-row-sub is-danger">{rulesError}</div>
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
            <section className="ios-section">
            <div className="ios-section-header">已配置规则（{rules.length}）</div>
            <div className="ios-group-card">
              {rules.map((r) => {
                const actionTags = summarizeActions(r.actions);
                return (
                  <div key={r.id} className="ios-row ios-rule-row">
                    <div
                      className={`ios-rule-main ${r.enabled ? '' : 'is-disabled'}`}
                      onClick={() => startEdit(r)}
                      style={{ cursor: 'pointer' }}
                    >
                      <div className="ios-rule-header">
                        <span className="ios-rule-name">{r.name}</span>
                        <span className="label-pill">{renderScopeLabel(r)}</span>
                        {actionTags.slice(0, 3).map((t) => (
                          <span key={t} className="label-pill is-purple">{t}</span>
                        ))}
                      </div>
                      <div className="ios-rule-conds">
                        {r.match.conditions.length === 0
                          ? `命中作用域内全部文章（优先级 ${r.priority}）`
                          : r.match.conditions
                              .map((c) => `${FIELD_LABELS[c.field]}${OP_LABELS[c.op]}“${c.value}”`)
                              .join(r.match.mode === 'all' ? ' 且 ' : ' 或 ')}
                      </div>
                    </div>
                    <div className="ios-rule-side">
                      <input
                        type="checkbox"
                        className="ios-toggle"
                        aria-label={`启用规则 ${r.name}`}
                        checked={r.enabled}
                        onChange={() => void handleToggleEnabled(r)}
                      />
                      <div className="ios-rule-icons">
                        <button
                          type="button"
                          className="row-icon-btn"
                          title="编辑"
                          aria-label={`编辑规则 ${r.name}`}
                          onClick={() => startEdit(r)}
                        >
                          <IconEdit size={15} />
                        </button>
                        <button
                          type="button"
                          className="row-icon-btn"
                          title="删除"
                          aria-label={`删除规则 ${r.name}`}
                          onClick={() => setPendingDelete(r)}
                        >
                          <IconTrash size={15} />
                        </button>
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
            <div className="ios-section-footer">切换开关会自动回放规则；点击规则可编辑。</div>
          </section>
          </>
        )}
      </div>

      <ConfirmDialog
        open={pendingDelete !== null}
        title={`删除规则「${pendingDelete?.name || ''}」？`}
        message="删除后将自动重新回放剩余规则，恢复历史文章状态。"
        confirmLabel="删除"
        destructive
        onCancel={() => setPendingDelete(null)}
        onConfirm={() => void handleConfirmDelete()}
      />
    </aside>
  );
}
