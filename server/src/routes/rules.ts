import type { Hono } from 'hono';
import type { RssDatabase } from '../db.js';
import {
  listRules,
  mapRuleRow,
  previewRule,
  replayAllEntries,
  scheduleRuleReplay,
  validateRuleDefinition,
  type ReplayScopeFilter
} from '../rules.js';
import type { CreateRuleInput, Rule, UpdateRuleInput } from '../types.js';

function computeReplayScope(prev: Rule | null, next: Rule | null): ReplayScopeFilter | undefined {
  if (!prev && next) {
    if (next.scope === 'feed' && next.feed_id != null) return { feedId: next.feed_id };
    if (next.scope === 'group' && next.group_name) return { groupName: next.group_name };
    return undefined;
  }
  if (prev && !next) {
    if (prev.scope === 'feed' && prev.feed_id != null) return { feedId: prev.feed_id };
    if (prev.scope === 'group' && prev.group_name) return { groupName: prev.group_name };
    return undefined;
  }
  if (prev && next) {
    if (prev.scope === 'feed' && next.scope === 'feed' && prev.feed_id === next.feed_id && next.feed_id != null) {
      return { feedId: next.feed_id };
    }
    if (prev.scope === 'group' && next.scope === 'group' && prev.group_name === next.group_name && next.group_name) {
      return { groupName: next.group_name };
    }
  }
  return undefined;
}

export function registerRuleRoutes(app: Hono, db: RssDatabase): void {
  app.get('/api/rules', (c) => {
    return c.json(listRules(db));
  });

  app.post('/api/rules', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body || typeof body.name !== 'string' || !body.name.trim()) {
      return c.json({ error: '请填写规则名称' }, 400);
    }
    const validation = validateRuleDefinition(body.scope, body.match);
    if (!validation.ok) {
      return c.json({ error: validation.error }, 400);
    }
    const feedId = body.feed_id !== undefined && body.feed_id !== null ? Number(body.feed_id) : NaN;
    if (body.scope === 'feed' && (!Number.isFinite(feedId) || feedId <= 0)) {
      return c.json({ error: '按单源生效时请选择订阅源' }, 400);
    }
    if (body.scope === 'group' && (typeof body.group_name !== 'string' || !body.group_name.trim())) {
      return c.json({ error: '按分组生效时请选择分组' }, 400);
    }
    const rawPriority = Number(body.priority ?? 100);
    const priority = Number.isFinite(rawPriority) ? rawPriority : 100;

    const now = Date.now();
    const res = db.prepare(`
      INSERT INTO rules (name, scope, feed_id, group_name, priority, enabled, match_json, actions_json, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      body.name.trim(),
      body.scope,
      body.scope === 'feed' ? feedId : null,
      body.scope === 'group' && typeof body.group_name === 'string' ? body.group_name.trim() : null,
      priority,
      body.enabled === false ? 0 : 1,
      JSON.stringify(body.match),
      JSON.stringify(body.actions || {}),
      now
    );

    const row = db.prepare('SELECT * FROM rules WHERE id = ?').get(Number(res.lastInsertRowid)) as Record<string, unknown>;
    const rule: Rule = mapRuleRow(row);
    if (body.replayAfter) {
      const scope = computeReplayScope(null, rule);
      if (body.asyncReplay === true) {
        scheduleRuleReplay(db, scope);
        return c.json({ rule, replay: null, replayQueued: true }, 201);
      }
      const replay = replayAllEntries(db, scope);
      return c.json({ rule, replay }, 201);
    }
    return c.json({ rule, replay: null }, 201);
  });

  app.patch('/api/rules/:id', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const existingRow = db.prepare('SELECT * FROM rules WHERE id = ?').get(id) as Record<string, unknown> | undefined;
    if (!existingRow) return c.json({ error: 'Rule not found' }, 404);
    const existing = mapRuleRow(existingRow);

    const body = (await c.req.json().catch(() => null)) as UpdateRuleInput | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);

    const nextScope = body.scope ?? existing.scope;
    const nextMatch = body.match ?? existing.match;
    const nextActions = body.actions ?? existing.actions;
    const validation = validateRuleDefinition(nextScope, nextMatch);
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const nextName = body.name !== undefined
      ? (typeof body.name === 'string' ? body.name.trim() : '')
      : existing.name;
    if (!nextName) return c.json({ error: '规则名称不能为空' }, 400);

    let nextFeedId: number | null = null;
    if (nextScope === 'feed') {
      const rawFeedId = body.feed_id !== undefined ? body.feed_id : existing.feed_id;
      const feedIdNum = rawFeedId !== undefined && rawFeedId !== null ? Number(rawFeedId) : NaN;
      if (!Number.isFinite(feedIdNum) || feedIdNum <= 0) {
        return c.json({ error: '请选择订阅源' }, 400);
      }
      nextFeedId = feedIdNum;
    }
    let nextGroupName: string | null = null;
    if (nextScope === 'group') {
      if (body.group_name !== undefined) {
        nextGroupName = typeof body.group_name === 'string' ? body.group_name.trim() || null : null;
      } else {
        nextGroupName = existing.group_name;
      }
      if (!nextGroupName) return c.json({ error: '请选择分组' }, 400);
    }

    const rawPriority = body.priority !== undefined ? Number(body.priority) : existing.priority;
    const nextPriority = Number.isFinite(rawPriority) ? rawPriority : existing.priority;
    const nextEnabled = body.enabled !== undefined ? (body.enabled ? 1 : 0) : (existing.enabled ? 1 : 0);

    db.prepare(`
      UPDATE rules
      SET name = ?, scope = ?, feed_id = ?, group_name = ?, priority = ?, enabled = ?,
          match_json = ?, actions_json = ?, updated_at = ?
      WHERE id = ?
    `).run(
      nextName,
      nextScope,
      nextFeedId,
      nextGroupName,
      nextPriority,
      nextEnabled,
      JSON.stringify(nextMatch),
      JSON.stringify(nextActions),
      Date.now(),
      id
    );

    const updated = mapRuleRow(db.prepare('SELECT * FROM rules WHERE id = ?').get(id) as Record<string, unknown>);
    if (body.replayAfter) {
      const scope = computeReplayScope(existing, updated);
      if (body.asyncReplay === true) {
        scheduleRuleReplay(db, scope);
        return c.json({ rule: updated, replay: null, replayQueued: true });
      }
      const replay = replayAllEntries(db, scope);
      return c.json({ rule: updated, replay });
    }
    return c.json({ rule: updated, replay: null });
  });

  app.delete('/api/rules/:id', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const existingRow = db.prepare('SELECT * FROM rules WHERE id = ?').get(id) as Record<string, unknown> | undefined;
    if (!existingRow) return c.json({ error: 'Rule not found' }, 404);
    const existing = mapRuleRow(existingRow);
    db.prepare('DELETE FROM rules WHERE id = ?').run(id);
    const shouldReplay = c.req.query('replay') === '1';
    if (shouldReplay) {
      const scope = computeReplayScope(existing, null);
      if (c.req.query('async') === '1') {
        scheduleRuleReplay(db, scope);
        return c.json({ ok: true, replay: null, replayQueued: true });
      }
      const replay = replayAllEntries(db, scope);
      return c.json({ ok: true, replay });
    }
    return c.json({ ok: true, replay: null });
  });

  app.post('/api/rules/preview', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body || typeof body !== 'object') return c.json({ error: 'Invalid JSON' }, 400);
    const validation = validateRuleDefinition(body.scope, body.match);
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const rawFeedId = body.feed_id !== undefined && body.feed_id !== null ? Number(body.feed_id) : NaN;
    const rawPriority = Number(body.priority ?? 100);
    const result = previewRule(db, {
      name: typeof body.name === 'string' && body.name.trim() ? body.name.trim() : '预览规则',
      scope: body.scope,
      feed_id: body.scope === 'feed' && Number.isFinite(rawFeedId) ? rawFeedId : null,
      group_name: body.scope === 'group' && typeof body.group_name === 'string' ? body.group_name.trim() || null : null,
      priority: Number.isFinite(rawPriority) ? rawPriority : 100,
      enabled: true,
      match: body.match,
      actions: body.actions || {}
    });
    return c.json(result);
  });

  app.post('/api/rules/replay', (c) => {
    return c.json(replayAllEntries(db));
  });
}
