import type { Hono } from 'hono';
import type { RssDatabase } from '../db.js';
import {
  listRules,
  mapRuleRow,
  previewRule,
  replayAllEntries,
  validateRuleDefinition
} from '../rules.js';
import type { CreateRuleInput, Rule, UpdateRuleInput } from '../types.js';

export function registerRuleRoutes(app: Hono, db: RssDatabase): void {
  app.get('/api/rules', (c) => {
    return c.json(listRules(db));
  });

  app.post('/api/rules', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body || !body.name?.trim()) {
      return c.json({ error: '请填写规则名称' }, 400);
    }
    const validation = validateRuleDefinition(body.scope, body.match, body.actions || {});
    if (!validation.ok) {
      return c.json({ error: validation.error }, 400);
    }
    if (body.scope === 'feed' && !body.feed_id) {
      return c.json({ error: '按单源生效时请选择订阅源' }, 400);
    }
    if (body.scope === 'group' && !body.group_name?.trim()) {
      return c.json({ error: '按分组生效时请选择分组' }, 400);
    }

    const now = Date.now();
    const res = db.prepare(`
      INSERT INTO rules (name, scope, feed_id, group_name, priority, enabled, match_json, actions_json, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      body.name.trim(),
      body.scope,
      body.scope === 'feed' ? Number(body.feed_id) : null,
      body.scope === 'group' ? body.group_name!.trim() : null,
      Number(body.priority ?? 100),
      body.enabled === false ? 0 : 1,
      JSON.stringify(body.match),
      JSON.stringify(body.actions || {}),
      now
    );

    const row = db.prepare('SELECT * FROM rules WHERE id = ?').get(Number(res.lastInsertRowid)) as Record<string, unknown>;
    const rule: Rule = mapRuleRow(row);
    const replay = body.replayAfter ? replayAllEntries(db) : null;
    return c.json({ rule, replay }, 201);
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
    const validation = validateRuleDefinition(nextScope, nextMatch, nextActions);
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const nextName = body.name !== undefined ? body.name.trim() : existing.name;
    if (!nextName) return c.json({ error: '规则名称不能为空' }, 400);
    const nextFeedId = nextScope === 'feed' ? (body.feed_id !== undefined ? body.feed_id : existing.feed_id) : null;
    const nextGroupName = nextScope === 'group' ? (body.group_name !== undefined ? body.group_name?.trim() || null : existing.group_name) : null;
    if (nextScope === 'feed' && !nextFeedId) return c.json({ error: '请选择订阅源' }, 400);
    if (nextScope === 'group' && !nextGroupName) return c.json({ error: '请选择分组' }, 400);

    const nextPriority = body.priority !== undefined ? Number(body.priority) : existing.priority;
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
    const replay = body.replayAfter ? replayAllEntries(db) : null;
    return c.json({ rule: updated, replay });
  });

  app.delete('/api/rules/:id', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const res = db.prepare('DELETE FROM rules WHERE id = ?').run(id);
    if (Number(res.changes) === 0) return c.json({ error: 'Rule not found' }, 404);
    const shouldReplay = c.req.query('replay') === '1';
    const replay = shouldReplay ? replayAllEntries(db) : null;
    return c.json({ ok: true, replay });
  });

  app.post('/api/rules/preview', async (c) => {
    const body = (await c.req.json().catch(() => null)) as CreateRuleInput | null;
    if (!body) return c.json({ error: 'Invalid JSON' }, 400);
    const validation = validateRuleDefinition(body.scope, body.match, body.actions || {});
    if (!validation.ok) return c.json({ error: validation.error }, 400);

    const result = previewRule(db, {
      name: body.name?.trim() || '预览规则',
      scope: body.scope,
      feed_id: body.scope === 'feed' ? (body.feed_id ?? null) : null,
      group_name: body.scope === 'group' ? (body.group_name?.trim() ?? null) : null,
      priority: Number(body.priority ?? 100),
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
