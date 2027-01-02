import type {
  Rule,
  RuleActions,
  RuleCondition,
  RuleField,
  RuleHit,
  RuleMatch,
  RuleOperator,
  RulePreviewResult,
  RuleReplayResult,
  RuleScope
} from './types.js';
import type { RssDatabase } from './db.js';

const VALID_SCOPES = new Set<RuleScope>(['global', 'group', 'feed']);
const VALID_FIELDS = new Set<RuleField>(['title', 'plain_text', 'author', 'url', 'domain', 'feed_title']);
const VALID_OPS = new Set<RuleOperator>(['contains', 'not_contains', 'equals', 'regex']);
const MAX_REGEX_LEN = 200;
const MAX_TEXT_TEST_LEN = 20_000;

export interface EvaluableEntry {
  feedId: number;
  feedTitle: string;
  feedGroup: string;
  title: string;
  plainText: string;
  author: string | null;
  url: string;
}

export interface StoredRuleActions {
  mark_read?: boolean;
  star?: boolean;
  auto_extract?: boolean;
  skip_ai?: boolean;
  auto_summary?: boolean;
  auto_translate?: boolean;
}

export interface EvaluationResult {
  ruleState: 'normal' | 'collapsed' | 'hidden';
  labels: string[];
  hits: RuleHit[];
  actions: StoredRuleActions;
}

export function isUnsafeRegex(pattern: string): string | null {
  if (!pattern) return '正则表达式不能为空';
  if (pattern.length > MAX_REGEX_LEN) return `正则表达式长度不能超过 ${MAX_REGEX_LEN} 字符`;
  // Reject classic catastrophic backtracking patterns like (a+)+, (.+)*, (\w+)+, (a|aa)+
  if (/\((?:[^()\\]|\\.)*[+*](?:[^()\\]|\\.)*\)[+*?{]/.test(pattern)) {
    return '正则表达式包含嵌套量词，存在回溯超时风险';
  }
  if (/(\([^()]*\|[^()]*\))[+*{]/.test(pattern)) {
    return '正则表达式包含带量词的分支组，存在回溯超时风险';
  }
  try {
    new RegExp(pattern);
  } catch (err) {
    return `正则表达式语法错误：${err instanceof Error ? err.message : String(err)}`;
  }
  return null;
}

export function validateRuleDefinition(
  scope: RuleScope,
  match: RuleMatch
): { ok: true } | { ok: false; error: string } {
  if (!VALID_SCOPES.has(scope)) {
    return { ok: false, error: `无效的作用域：${scope}` };
  }
  if (!match || (match.mode !== 'all' && match.mode !== 'any') || !Array.isArray(match.conditions)) {
    return { ok: false, error: '无效的条件结构' };
  }
  for (const cond of match.conditions) {
    if (!cond || typeof cond !== 'object') {
      return { ok: false, error: '无效的条件结构' };
    }
    if (!VALID_FIELDS.has(cond.field)) {
      return { ok: false, error: `无效的匹配字段：${cond.field}` };
    }
    if (!VALID_OPS.has(cond.op)) {
      return { ok: false, error: `无效的匹配操作符：${cond.op}` };
    }
    if (typeof cond.value !== 'string' || !cond.value.trim()) {
      return { ok: false, error: '条件匹配值不能为空' };
    }
    if (cond.op === 'regex') {
      const err = isUnsafeRegex(cond.value);
      if (err) return { ok: false, error: err };
    }
  }
  return { ok: true };
}

function getFieldValue(entry: EvaluableEntry, field: RuleField): string {
  switch (field) {
    case 'title':
      return entry.title || '';
    case 'plain_text':
      return entry.plainText || '';
    case 'author':
      return entry.author || '';
    case 'url':
      return entry.url || '';
    case 'feed_title':
      return entry.feedTitle || '';
    case 'domain':
      try {
        return new URL(entry.url).hostname.toLowerCase();
      } catch {
        return '';
      }
  }
}

function ruleMatchesScope(entry: EvaluableEntry, rule: Rule): boolean {
  if (rule.scope === 'global') return true;
  if (rule.scope === 'feed') return rule.feed_id != null && rule.feed_id === entry.feedId;
  if (rule.scope === 'group') {
    return Boolean(rule.group_name) && rule.group_name === entry.feedGroup;
  }
  return false;
}

function summarizeRuleActions(actions: RuleActions): string[] {
  const parts: string[] = [];
  if (actions.hide) parts.push('隐藏');
  if (actions.collapse) parts.push('折叠');
  if (actions.mark_read) parts.push('标已读');
  if (actions.star) parts.push('加星');
  if (actions.label && actions.label.trim()) parts.push(`标签:${actions.label.trim()}`);
  if (actions.auto_extract) parts.push('自动全文');
  if (actions.skip_ai) parts.push('跳过AI');
  if (actions.auto_summary) parts.push('自动摘要');
  if (actions.auto_translate) parts.push('自动翻译');
  return parts;
}

export function evaluateEntry(entry: EvaluableEntry, rules: Rule[]): EvaluationResult {
  return evaluateEntryCompiled(entry, compileRules(rules));
}

export function mapRuleRow(row: Record<string, unknown>): Rule {
  let match: RuleMatch = { mode: 'all', conditions: [] };
  let actions: RuleActions = {};
  try {
    match = JSON.parse(String(row.match_json || '{"mode":"all","conditions":[]}')) as RuleMatch;
  } catch {
    match = { mode: 'all', conditions: [] };
  }
  try {
    actions = JSON.parse(String(row.actions_json || '{}')) as RuleActions;
  } catch {
    actions = {};
  }
  return {
    id: Number(row.id),
    name: String(row.name),
    scope: (String(row.scope || 'global') as RuleScope),
    feed_id: row.feed_id != null ? Number(row.feed_id) : null,
    group_name: row.group_name != null ? String(row.group_name) : null,
    priority: Number(row.priority ?? 100),
    enabled: Number(row.enabled) === 1,
    match,
    actions,
    updated_at: Number(row.updated_at ?? 0)
  };
}

export function listRules(db: RssDatabase): Rule[] {
  const rows = db.prepare('SELECT * FROM rules ORDER BY priority ASC, id ASC').all() as Record<string, unknown>[];
  return rows.map(mapRuleRow);
}

export function loadEnabledRules(db: RssDatabase): Rule[] {
  const rows = db.prepare('SELECT * FROM rules WHERE enabled = 1 ORDER BY priority ASC, id ASC').all() as Record<string, unknown>[];
  return rows.map(mapRuleRow);
}

export function applyRulesToEntry(
  db: RssDatabase,
  entryId: number,
  rules: Rule[],
  opts: { applySideEffects: boolean }
): EvaluationResult | null {
  const row = db.prepare(`
    SELECT e.id, e.feed_id, f.title AS feed_title, f.group_name AS feed_group,
           e.title, e.author, e.url, COALESCE(c.plain_text, '') AS plain_text
    FROM entries e
    INNER JOIN feeds f ON f.id = e.feed_id
    LEFT JOIN contents c ON c.entry_id = e.id
    WHERE e.id = ?
  `).get(entryId) as Record<string, unknown> | undefined;

  if (!row) return null;

  const evalRes = evaluateEntry(
    {
      feedId: Number(row.feed_id),
      feedTitle: String(row.feed_title || ''),
      feedGroup: String(row.feed_group || '默认'),
      title: String(row.title || ''),
      plainText: String(row.plain_text || ''),
      author: row.author ? String(row.author) : null,
      url: String(row.url || '')
    },
    rules
  );

  const now = Date.now();
  db.prepare(`
    UPDATE entries
    SET rule_state = ?,
        rule_hits_json = ?,
        rule_labels_json = ?,
        rule_actions_json = ?,
        read = CASE WHEN ? = 1 THEN 1 ELSE read END,
        starred = CASE WHEN ? = 1 THEN 1 ELSE starred END,
        updated_at = ?
    WHERE id = ?
  `).run(
    evalRes.ruleState,
    JSON.stringify(evalRes.hits),
    JSON.stringify(evalRes.labels),
    JSON.stringify(evalRes.actions),
    opts.applySideEffects && evalRes.actions.mark_read ? 1 : 0,
    opts.applySideEffects && evalRes.actions.star ? 1 : 0,
    now,
    entryId
  );

  return evalRes;
}

interface CompiledCondition {
  cond: RuleCondition;
  regex: RegExp | null;
  needleLower: string;
}

interface CompiledRule {
  rule: Rule;
  summary: string[];
  conditions: CompiledCondition[];
}

function compileRules(rules: Rule[]): CompiledRule[] {
  return [...rules]
    .filter((r) => r.enabled)
    .sort((a, b) => (a.priority - b.priority) || (a.id - b.id))
    .map((rule) => ({
      rule,
      summary: summarizeRuleActions(rule.actions || {}),
      conditions: (rule.match?.conditions ?? [])
        .filter((cond) => cond && typeof cond === 'object')
        .map((cond) => {
          let regex: RegExp | null = null;
          if (cond.op === 'regex' && typeof cond.value === 'string') {
            try {
              regex = new RegExp(cond.value, cond.caseSensitive ? '' : 'i');
            } catch {
              regex = null;
            }
          }
          return {
            cond,
            regex,
            needleLower: typeof cond.value === 'string'
              ? (cond.caseSensitive ? cond.value : cond.value.toLowerCase())
              : ''
          };
        })
    }));
}

function matchesCompiledCondition(entry: EvaluableEntry, cc: CompiledCondition): boolean {
  const { cond } = cc;
  const rawFieldVal = getFieldValue(entry, cond.field);
  const testVal = rawFieldVal.length > MAX_TEXT_TEST_LEN ? rawFieldVal.slice(0, MAX_TEXT_TEST_LEN) : rawFieldVal;
  if (cond.op === 'regex') {
    return cc.regex ? cc.regex.test(testVal) : false;
  }
  const hay = cond.caseSensitive ? testVal : testVal.toLowerCase();
  switch (cond.op) {
    case 'contains':
      return hay.includes(cc.needleLower);
    case 'not_contains':
      return !hay.includes(cc.needleLower);
    case 'equals':
      return hay.trim() === cc.needleLower.trim();
  }
}

function evaluateEntryCompiled(entry: EvaluableEntry, compiled: CompiledRule[]): EvaluationResult {
  let hide = false;
  let collapse = false;
  const labelSet = new Set<string>();
  const hits: RuleHit[] = [];
  const merged: StoredRuleActions = {};

  for (const cr of compiled) {
    const rule = cr.rule;
    if (!ruleMatchesScope(entry, rule)) continue;
    const conds = cr.conditions;
    const matched =
      conds.length === 0
        ? true
        : rule.match.mode === 'any'
          ? conds.some((c) => matchesCompiledCondition(entry, c))
          : conds.every((c) => matchesCompiledCondition(entry, c));

    if (!matched) continue;

    const a = rule.actions || {};
    if (a.hide) hide = true;
    if (a.collapse) collapse = true;
    if (a.mark_read) merged.mark_read = true;
    if (a.star) merged.star = true;
    if (a.auto_extract) merged.auto_extract = true;
    if (a.skip_ai) merged.skip_ai = true;
    if (a.auto_summary) merged.auto_summary = true;
    if (a.auto_translate) merged.auto_translate = true;
    if (a.label && a.label.trim()) {
      labelSet.add(a.label.trim());
    }

    hits.push({
      ruleId: rule.id,
      ruleName: rule.name,
      summary: cr.summary
    });
  }

  return {
    ruleState: hide ? 'hidden' : collapse ? 'collapsed' : 'normal',
    labels: [...labelSet],
    hits,
    actions: merged
  };
}

export interface ReplayScopeFilter {
  feedId?: number;
  groupName?: string;
}

function rulesNeedPlainText(compiled: CompiledRule[]): boolean {
  return compiled.some((cr) => cr.conditions.some((cc) => cc.cond.field === 'plain_text'));
}

interface PendingReplayState {
  scheduled: boolean;
  full: boolean;
  scope?: ReplayScopeFilter;
}

const pendingReplays = new WeakMap<RssDatabase, PendingReplayState>();

function scopesEqual(a?: ReplayScopeFilter, b?: ReplayScopeFilter): boolean {
  if (!a && !b) return true;
  if (!a || !b) return false;
  return a.feedId === b.feedId && a.groupName === b.groupName;
}

export function scheduleRuleReplay(db: RssDatabase, scope?: ReplayScopeFilter): void {
  let state = pendingReplays.get(db);
  if (!state) {
    state = { scheduled: false, full: false };
    pendingReplays.set(db, state);
  }

  if (!scope) {
    state.full = true;
    state.scope = undefined;
  } else if (!state.full) {
    if (!state.scheduled) {
      state.scope = scope;
    } else if (!scopesEqual(state.scope, scope)) {
      state.full = true;
      state.scope = undefined;
    }
  }

  if (state.scheduled) return;
  state.scheduled = true;

  setImmediate(() => {
    const runFull = state!.full;
    const runScope = runFull ? undefined : state!.scope;
    state!.scheduled = false;
    state!.full = false;
    state!.scope = undefined;
    try {
      replayAllEntries(db, runScope);
    } catch {
      // Ignore closed DB during shutdown or test teardown
    }
  });
}

export function replayAllEntries(db: RssDatabase, scope?: ReplayScopeFilter): RuleReplayResult {
  const started = Date.now();
  const compiled = compileRules(loadEnabledRules(db));
  const needsPlainText = rulesNeedPlainText(compiled);

  const scopeClauses: string[] = [];
  const scopeParams: Array<string | number> = [];
  if (scope?.feedId != null) {
    scopeClauses.push('AND e.feed_id = ?');
    scopeParams.push(scope.feedId);
  } else if (scope?.groupName) {
    scopeClauses.push('AND f.group_name = ?');
    scopeParams.push(scope.groupName);
  }

  const selectPageStmt = db.prepare(`
    SELECT e.id, e.feed_id, f.title AS feed_title, f.group_name AS feed_group,
           e.title, e.author, e.url,
           e.rule_state, e.rule_hits_json, e.rule_labels_json, e.rule_actions_json,
           e.read, e.starred
           ${needsPlainText ? ", COALESCE(c.plain_text, '') AS plain_text" : ''}
    FROM entries e
    INNER JOIN feeds f ON f.id = e.feed_id
    ${needsPlainText ? 'LEFT JOIN contents c ON c.entry_id = e.id' : ''}
    WHERE e.id > ? ${scopeClauses.join(' ')}
    ORDER BY e.id ASC
    LIMIT 500
  `);

  const updateStmt = db.prepare(`
    UPDATE entries
    SET rule_state = ?,
        rule_hits_json = ?,
        rule_labels_json = ?,
        rule_actions_json = ?,
        read = ?,
        starred = ?,
        updated_at = ?
    WHERE id = ?
  `);

  let processed = 0;
  let hidden = 0;
  let collapsed = 0;
  let labeled = 0;
  let lastId = 0;
  const now = Date.now();

  db.exec('BEGIN');
  try {
    while (true) {
      const rows = selectPageStmt.all(lastId, ...scopeParams) as Record<string, unknown>[];
      if (rows.length === 0) break;

      for (const row of rows) {
        const entryId = Number(row.id);
        lastId = entryId;
        processed += 1;

        const res = evaluateEntryCompiled(
          {
            feedId: Number(row.feed_id),
            feedTitle: String(row.feed_title || ''),
            feedGroup: String(row.feed_group || '默认'),
            title: String(row.title || ''),
            plainText: needsPlainText ? String(row.plain_text || '') : '',
            author: row.author ? String(row.author) : null,
            url: String(row.url || '')
          },
          compiled
        );

        if (res.ruleState === 'hidden') hidden += 1;
        else if (res.ruleState === 'collapsed') collapsed += 1;
        if (res.labels.length > 0) labeled += 1;

        const nextHitsJson = JSON.stringify(res.hits);
        const nextLabelsJson = JSON.stringify(res.labels);
        const nextActionsJson = JSON.stringify(res.actions);
        const prevRead = Number(row.read) === 1 ? 1 : 0;
        const prevStarred = Number(row.starred) === 1 ? 1 : 0;
        const nextRead = res.actions.mark_read ? 1 : prevRead;
        const nextStarred = res.actions.star ? 1 : prevStarred;

        const changed =
          String(row.rule_state || 'normal') !== res.ruleState ||
          String(row.rule_hits_json || '[]') !== nextHitsJson ||
          String(row.rule_labels_json || '[]') !== nextLabelsJson ||
          String(row.rule_actions_json || '{}') !== nextActionsJson ||
          prevRead !== nextRead ||
          prevStarred !== nextStarred;

        if (changed) {
          updateStmt.run(
            res.ruleState,
            nextHitsJson,
            nextLabelsJson,
            nextActionsJson,
            nextRead,
            nextStarred,
            now,
            entryId
          );
        }
      }
    }
    db.exec('COMMIT');
  } catch (err) {
    db.exec('ROLLBACK');
    throw err;
  }

  return {
    processed,
    hidden,
    collapsed,
    labeled,
    durationMs: Date.now() - started
  };
}

export function previewRule(
  db: RssDatabase,
  candidate: Omit<Rule, 'id' | 'updated_at'>,
  limit = 200
): RulePreviewResult {
  const tempRule: Rule = {
    ...candidate,
    id: 0,
    enabled: true,
    updated_at: Date.now()
  };
  const compiled = compileRules([tempRule]);
  const needsPlainText = rulesNeedPlainText(compiled);

  const whereClauses: string[] = [];
  const params: Array<string | number> = [];
  if (candidate.scope === 'feed' && candidate.feed_id != null) {
    whereClauses.push('e.feed_id = ?');
    params.push(candidate.feed_id);
  } else if (candidate.scope === 'group' && candidate.group_name) {
    whereClauses.push('f.group_name = ?');
    params.push(candidate.group_name);
  }
  const whereSql = whereClauses.length > 0 ? `WHERE ${whereClauses.join(' AND ')}` : '';

  const rows = db.prepare(`
    SELECT e.id, e.feed_id, f.title AS feed_title, f.group_name AS feed_group,
           e.title, e.author, e.url, e.published_at
           ${needsPlainText ? ", COALESCE(c.plain_text, '') AS plain_text" : ''}
    FROM entries e
    INNER JOIN feeds f ON f.id = e.feed_id
    ${needsPlainText ? 'LEFT JOIN contents c ON c.entry_id = e.id' : ''}
    ${whereSql}
    ORDER BY e.published_at DESC, e.id DESC
    LIMIT ?
  `).all(...params, Math.max(1, Math.min(500, limit))) as Record<string, unknown>[];

  const samples: RulePreviewResult['samples'] = [];
  let matched = 0;

  for (const row of rows) {
    const res = evaluateEntryCompiled(
      {
        feedId: Number(row.feed_id),
        feedTitle: String(row.feed_title || ''),
        feedGroup: String(row.feed_group || '默认'),
        title: String(row.title || ''),
        plainText: needsPlainText ? String(row.plain_text || '') : '',
        author: row.author ? String(row.author) : null,
        url: String(row.url || '')
      },
      compiled
    );
    if (res.hits.length > 0) {
      matched += 1;
      if (samples.length < 15) {
        samples.push({
          id: Number(row.id),
          feed_title: String(row.feed_title || ''),
          title: String(row.title || ''),
          published_at: Number(row.published_at)
        });
      }
    }
  }

  return {
    checked: rows.length,
    matched,
    samples
  };
}
