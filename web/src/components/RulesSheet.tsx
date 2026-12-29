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

interface RulesSheetProps {
  open: boolean;
  rules: Rule[];
  feeds: Feed[];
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
  if (a.mark_read) list.push('标已读');
  if (a.star) list.push('加星');
  if (a.label?.trim()) list.push(`标签:${a.label.trim()}`);
  if (a.prefer_iframe) list.push('内嵌原页');
  if (a.auto_extract) list.push('自动全文');
  if (a.rewrites && a.rewrites.length > 0) list.push(`改写×${a.rewrites.length}`);
  if (a.skip_ai) list.push('跳过AI');
  if (a.auto_summary) list.push('自动摘要');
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

export function RulesSheet({ open, rules, feeds, onBack, onRulesChanged, onToast }: RulesSheetProps) {
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(() => emptyDraft());
  const [saving, setSaving] = useState(false);
  const [replaying, setReplaying] = useState(false);
  const [previewing, setPreviewing] = useState(false);
  const [preview, setPreview] = useState<RulePreviewResult | null>(null);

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
            ? `已更新并重放 ${res.replay.processed} 篇（隐藏 ${res.replay.hidden} / 折叠 ${res.replay.collapsed} / 原页 ${res.replay.preferIframe}）`
            : '规则已更新'
        );
      } else {
        const res = await api.createRule(payload);
        onToast(
          res.replay
            ? `已创建并重放 ${res.replay.processed} 篇（隐藏 ${res.replay.hidden} / 折叠 ${res.replay.collapsed} / 原页 ${res.replay.preferIframe}）`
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
      const res = await api.updateRule(rule.id, { enabled: !rule.enabled, replayAfter: true });
      await onRulesChanged();
      onToast(
        `${!rule.enabled ? '已启用' : '已停用'}「${rule.name}」${res.replay ? `，已重放 ${res.replay.processed} 篇` : ''}`
      );
    } catch (err) {
      onToast(err instanceof Error ? err.message : '操作失败');
    }
  }

  async function handleDelete(rule: Rule) {
    if (!window.confirm(`删除规则「${rule.name}」并重新重放存量文章？`)) return;
    try {
      const res = await api.deleteRule(rule.id, true);
      await onRulesChanged();
      onToast(`已删除${res.replay ? `并撤销重放 ${res.replay.processed} 篇` : ''}`);
    } catch (err) {
      onToast(err instanceof Error ? err.message : '删除失败');
    }
  }

  async function handleReplayAll() {
    setReplaying(true);
    try {
      const res = await api.replayRules();
      await onRulesChanged();
      onToast(
        `重放完成：${res.processed} 篇（隐藏 ${res.hidden} / 折叠 ${res.collapsed} / 标签 ${res.labeled} / 原页 ${res.preferIframe}，${res.durationMs}ms）`
      );
    } catch (err) {
      onToast(err instanceof Error ? err.message : '重放失败');
    } finally {
      setReplaying(false);
    }
  }

  function renderScopeLabel(rule: Rule): string {
    if (rule.scope === 'global') return '全局';
    if (rule.scope === 'group') return `分组: ${rule.group_name || ''}`;
    const feed = feeds.find((f) => f.id === rule.feed_id);
    return `源: ${feed ? feed.title : `#${rule.feed_id}`}`;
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
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="规则管理">
      <header className="sheet-header">
        <button type="button" className="icon-btn" onClick={editing ? () => setEditing(false) : onBack}>
          ← 返回
        </button>
        <div className="sheet-title">{editing ? (draft.id ? '编辑规则' : '新建规则') : '自动化规则'}</div>
        <button type="button" className="icon-btn" disabled={replaying} onClick={handleReplayAll}>
          {replaying ? '重放中…' : '重放'}
        </button>
      </header>

      <div className="sheet-body diag-body">
        {editing ? (
          <div className="card">
            <div className="form-group">
              <label className="form-label">规则名称</label>
              <input
                type="text"
                className="input"
                placeholder="例如：hlj.fun 默认内嵌原页 / 屏蔽线报"
                value={draft.name}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })}
              />
            </div>

            <div className="row-actions" style={{ marginTop: 10 }}>
              <div className="form-group" style={{ flex: 1, minWidth: 120 }}>
                <label className="form-label">作用域</label>
                <select
                  className="input"
                  value={draft.scope}
                  onChange={(e) => setDraft({ ...draft, scope: e.target.value as RuleScope })}
                >
                  <option value="global">全局</option>
                  <option value="group">按分组</option>
                  <option value="feed">按单源</option>
                </select>
              </div>
              <div className="form-group" style={{ width: 96 }}>
                <label className="form-label">优先级</label>
                <input
                  type="number"
                  className="input"
                  value={draft.priority}
                  onChange={(e) => setDraft({ ...draft, priority: Number(e.target.value) })}
                />
              </div>
            </div>

            {draft.scope === 'group' && (
              <div className="form-group" style={{ marginTop: 10 }}>
                <label className="form-label">选择分组</label>
                <select
                  className="input"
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
              <div className="form-group" style={{ marginTop: 10 }}>
                <label className="form-label">选择订阅源</label>
                <select
                  className="input"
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

            <div className="form-section">
              <div className="card-head">
                <label className="form-label" style={{ margin: 0 }}>匹配条件（留空 = 命中该作用域全部文章）</label>
                <select
                  className="input input-compact"
                  value={draft.mode}
                  onChange={(e) => setDraft({ ...draft, mode: e.target.value as 'all' | 'any' })}
                >
                  <option value="any">满足任一 (OR)</option>
                  <option value="all">全部满足 (AND)</option>
                </select>
              </div>

              {draft.conditions.map((cond, idx) => (
                <div key={idx} className="cond-row">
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
                    className="btn btn-xs btn-danger-ghost"
                    onClick={() => setDraft({ ...draft, conditions: draft.conditions.filter((_, i) => i !== idx) })}
                  >
                    ×
                  </button>
                </div>
              ))}

              <button
                type="button"
                className="btn btn-xs btn-outline"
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

            <div className="form-section">
              <label className="form-label">执行动作（可多选组合）</label>
              <div className="action-grid">
                {[
                  ['hide', '隐藏'],
                  ['collapse', '折叠'],
                  ['mark_read', '标已读'],
                  ['star', '自动加星'],
                  ['prefer_iframe', '内嵌原页'],
                  ['auto_extract', '自动全文'],
                  ['skip_ai', '跳过 AI'],
                  ['auto_summary', '自动摘要(M3)'],
                  ['auto_translate', '自动翻译(M3)']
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
              <input
                type="text"
                className="input"
                style={{ marginTop: 8 }}
                placeholder="可选：打标签名（如 推广 / 必读）"
                value={draft.actions.label || ''}
                onChange={(e) => setDraft({ ...draft, actions: { ...draft.actions, label: e.target.value } })}
              />
            </div>

            <div className="form-section">
              <div className="card-head">
                <label className="form-label" style={{ margin: 0 }}>内容改写（可选，不破坏原文库）</label>
                <button
                  type="button"
                  className="btn btn-xs btn-outline"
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
              {draft.rewrites.map((rw, idx) => (
                <div key={idx} className="rewrite-row">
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
                    className="btn btn-xs btn-danger-ghost"
                    onClick={() => setDraft({ ...draft, rewrites: draft.rewrites.filter((_, i) => i !== idx) })}
                  >
                    ×
                  </button>
                </div>
              ))}
            </div>

            <label className="inline-check" style={{ marginTop: 12 }}>
              <input
                type="checkbox"
                checked={draft.replayAfter}
                onChange={(e) => setDraft({ ...draft, replayAfter: e.target.checked })}
              />
              保存后立即重放存量文章（可随时停用或删除规则撤销）
            </label>

            <div className="row-actions" style={{ marginTop: 12 }}>
              <button type="button" className="btn btn-outline" disabled={previewing} onClick={handlePreview}>
                {previewing ? '预览中…' : '预览命中'}
              </button>
              <button type="button" className="btn btn-accent" disabled={saving} onClick={handleSave}>
                {saving ? '保存中…' : '保存规则'}
              </button>
            </div>

            {preview && (
              <div className="preview-box">
                <div className="preview-summary">
                  最近 {preview.checked} 篇中命中 <strong>{preview.matched}</strong> 篇
                </div>
                {preview.samples.length > 0 && (
                  <ul className="preview-list">
                    {preview.samples.map((s) => (
                      <li key={s.id}>
                        <span className="group-pill">{s.feed_title}</span> {s.title}
                      </li>
                    ))}
                  </ul>
                )}
              </div>
            )}
          </div>
        ) : (
          <section className="card">
            <div className="card-head">
              <h2>规则列表（{rules.length}）</h2>
              <button type="button" className="btn btn-sm btn-accent" onClick={startCreate}>
                + 新建规则
              </button>
            </div>

            {rules.length === 0 ? (
              <div className="state-box">
                <p>还没有规则</p>
                <p className="meta-muted" style={{ whiteSpace: 'normal' }}>
                  提示：可以给 <strong>hlj.fun</strong> 新建一条「按单源 + 留空条件 + 内嵌原页」规则，以后点开直接展示原页！
                </p>
              </div>
            ) : (
              <ul className="feeds-list">
                {rules.map((r) => {
                  const actionTags = summarizeActions(r.actions);
                  return (
                    <li key={r.id} className={`feed-card ${r.enabled ? '' : 'rule-disabled'}`}>
                      <div className="feed-card-top">
                        <div className="rule-title-row">
                          <strong>{r.name}</strong>
                          <span className="group-pill">{renderScopeLabel(r)}</span>
                          <span className="group-pill">P{r.priority}</span>
                        </div>
                        <button
                          type="button"
                          className={`btn btn-xs ${r.enabled ? 'btn-accent' : 'btn-outline'}`}
                          onClick={() => handleToggleEnabled(r)}
                        >
                          {r.enabled ? '已启' : '已停'}
                        </button>
                      </div>

                      <div className="feed-card-meta" style={{ flexWrap: 'wrap', gap: 6, marginTop: 6 }}>
                        {r.match.conditions.length === 0 ? (
                          <span>全部匹配</span>
                        ) : (
                          r.match.conditions.map((c, i) => (
                            <span key={i} className="cond-pill">
                              {FIELD_LABELS[c.field]} {OP_LABELS[c.op]} “{c.value}”
                            </span>
                          ))
                        )}
                      </div>

                      {actionTags.length > 0 && (
                        <div className="rule-actions-tags">
                          {actionTags.map((t) => (
                            <span key={t} className="label-pill">{t}</span>
                          ))}
                        </div>
                      )}

                      <div className="feed-card-actions">
                        <button type="button" className="btn btn-xs btn-outline" onClick={() => startEdit(r)}>
                          编辑
                        </button>
                        <button type="button" className="btn btn-xs btn-danger-ghost" onClick={() => handleDelete(r)}>
                          删除
                        </button>
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </section>
        )}
      </div>
    </aside>
  );
}
