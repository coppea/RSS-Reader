import { describe, expect, it } from 'vitest';
import type { Rule } from '@rss-reader/shared';
import { DatabaseSync } from 'node:sqlite';
import { loadConfig } from '../src/config.js';
import { initSchema, openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import {
  applyRewrites,
  evaluateEntry,
  replayAllEntries,
  validateRuleDefinition,
  type EvaluableEntry
} from '../src/rules.js';

function makeRule(partial: Partial<Rule> & { id: number; name: string }): Rule {
  return {
    scope: 'global',
    feed_id: null,
    group_name: null,
    priority: 100,
    enabled: true,
    match: { mode: 'any', conditions: [] },
    actions: {},
    updated_at: 0,
    ...partial
  };
}

describe('pure rule engine', () => {
  const sampleEntry: EvaluableEntry = {
    feedId: 2,
    feedTitle: '如有乐享',
    feedGroup: '优惠技巧',
    title: '【广告】双十一京东满减攻略',
    plainText: '限时优惠活动，点击领取红包。',
    author: 'ruyo',
    url: 'https://51.ruyo.net/12345.html'
  };

  it('matches scopes (global, group, feed), operators, and empty conditions', () => {
    const rGlobal = makeRule({
      id: 1,
      name: '全局标签',
      scope: 'global',
      match: { mode: 'all', conditions: [{ field: 'title', op: 'contains', value: '攻略' }] },
      actions: { label: '干货' }
    });
    const rGroup = makeRule({
      id: 2,
      name: '优惠折叠',
      scope: 'group',
      group_name: '优惠技巧',
      match: { mode: 'any', conditions: [{ field: 'domain', op: 'equals', value: '51.ruyo.net' }] },
      actions: { collapse: true }
    });
    const rWrongFeed = makeRule({
      id: 3,
      name: '其他源隐藏',
      scope: 'feed',
      feed_id: 99,
      match: { mode: 'any', conditions: [] },
      actions: { hide: true }
    });
    const rNotContains = makeRule({
      id: 4,
      name: '不含苹果',
      scope: 'global',
      match: { mode: 'all', conditions: [{ field: 'title', op: 'not_contains', value: '苹果' }] },
      actions: { skip_ai: true }
    });

    const res = evaluateEntry(sampleEntry, [rGlobal, rGroup, rWrongFeed, rNotContains]);
    expect(res.ruleState).toBe('collapsed');
    expect(res.labels).toContain('干货');
    expect(res.actions.skip_ai).toBe(true);
    expect(res.hits.map((h) => h.ruleId)).toEqual([1, 2, 4]);
  });

  it('enforces hide > collapse precedence and merges rewrites', () => {
    const rules = [
      makeRule({
        id: 1,
        name: '折叠',
        priority: 10,
        actions: { collapse: true, rewrites: [{ target: 'title', pattern: '【广告】', replacement: '' }] }
      }),
      makeRule({
        id: 2,
        name: '隐藏',
        priority: 20,
        actions: { hide: true, prefer_iframe: true }
      })
    ];
    const res = evaluateEntry(sampleEntry, rules);
    expect(res.ruleState).toBe('hidden');
    expect(res.actions.prefer_iframe).toBe(true);
    expect(applyRewrites(sampleEntry.title, res.actions.rewrites, 'title')).toBe('双十一京东满减攻略');
    expect(applyRewrites('<p>广告文本</p>', [{ target: 'html', pattern: '广告', replacement: '', isRegex: true }], 'html')).toBe('<p>文本</p>');
  });

  it('rejects ReDoS / invalid regex patterns during validation', () => {
    expect(
      validateRuleDefinition(
        'global',
        { mode: 'all', conditions: [{ field: 'title', op: 'regex', value: '(a+)+$' }] },
        {}
      ).ok
    ).toBe(false);

    expect(
      validateRuleDefinition(
        'global',
        { mode: 'all', conditions: [{ field: 'title', op: 'regex', value: '[unclosed' }] },
        {}
      ).ok
    ).toBe(false);

    expect(
      validateRuleDefinition(
        'global',
        { mode: 'all', conditions: [{ field: 'title', op: 'regex', value: '第\\s*\\d+\\s*期' }] },
        {}
      ).ok
    ).toBe(true);
  });
});

describe('rules DB migration & API integration', () => {
  it('migrates legacy schema cleanly and idempotently', () => {
    const db = new DatabaseSync(':memory:');
    db.exec(`
      CREATE TABLE rules (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL,
        scope TEXT NOT NULL DEFAULT 'global',
        feed_id INTEGER,
        priority INTEGER NOT NULL DEFAULT 100,
        enabled INTEGER NOT NULL DEFAULT 1,
        match_json TEXT NOT NULL,
        actions_json TEXT NOT NULL,
        updated_at INTEGER NOT NULL
      );
      CREATE TABLE entries (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        feed_id INTEGER NOT NULL,
        guid TEXT NOT NULL,
        url TEXT NOT NULL,
        title TEXT NOT NULL,
        author TEXT,
        snippet TEXT NOT NULL DEFAULT '',
        published_at INTEGER NOT NULL,
        fetched_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        content_hash TEXT NOT NULL,
        rule_state TEXT NOT NULL DEFAULT 'normal',
        rule_hits_json TEXT NOT NULL DEFAULT '[]',
        read INTEGER NOT NULL DEFAULT 0,
        starred INTEGER NOT NULL DEFAULT 0
      );
    `);
    initSchema(db);
    initSchema(db); // idempotent second run
    const ruleCols = (db.prepare('PRAGMA table_info(rules)').all() as Array<{ name: string }>).map((c) => c.name);
    const entryCols = (db.prepare('PRAGMA table_info(entries)').all() as Array<{ name: string }>).map((c) => c.name);
    expect(ruleCols).toContain('group_name');
    expect(entryCols).toContain('rule_labels_json');
    expect(entryCols).toContain('rule_actions_json');
    db.close();
  });

  it('supports rule CRUD, preview, replay, hidden filter, prefer_iframe, rewrites, and reversibility', async () => {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: 'sec' });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const headers = { Authorization: 'Bearer tok', 'Content-Type': 'application/json' };
    const now = Date.now();

    const f1 = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://hlj.fun/feed', 'https://hlj.fun/', 'HLJ', '图文', 0, ?)").run(now).lastInsertRowid
    );
    const e1 = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://d1k1nd82ice0a7.cloudfront.net/archives/1/', '【推广】测试文章', '正文', ?, ?, ?, 'h1')").run(f1, now, now, now).lastInsertRowid
    );
    db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, '<p>原文尾巴</p>', '正文', ?)").run(e1, now);

    // Preview before saving
    const prevRes = await (await app.request('/api/rules/preview', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: 'HLJ原页',
        scope: 'feed',
        feed_id: f1,
        match: { mode: 'any', conditions: [] },
        actions: { prefer_iframe: true }
      })
    })).json() as { checked: number; matched: number };
    expect(prevRes.matched).toBe(1);

    // Create rule with hide + prefer_iframe + label + non-destructive rewrite + replayAfter
    const createRes = await (await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '隐藏推广并改写',
        scope: 'feed',
        feed_id: f1,
        match: { mode: 'any', conditions: [{ field: 'title', op: 'contains', value: '推广' }] },
        actions: {
          hide: true,
          prefer_iframe: true,
          label: '已标记',
          rewrites: [
            { target: 'title', pattern: '【推广】', replacement: '' },
            { target: 'html', pattern: '尾巴', replacement: '' }
          ]
        },
        replayAfter: true
      })
    })).json() as { rule: Rule; replay: { hidden: number; preferIframe: number } };
    expect(createRes.replay.hidden).toBe(1);
    expect(createRes.replay.preferIframe).toBe(1);

    // Hidden from normal timeline, visible in hidden filter with rewritten title
    const normalTl = await (await app.request('/api/timeline?filter=all', { headers })).json() as { items: unknown[] };
    expect(normalTl.items).toHaveLength(0);

    const hiddenTl = await (await app.request('/api/timeline?filter=hidden', { headers })).json() as {
      items: Array<{ title: string; prefer_iframe: boolean; labels: string[] }>;
    };
    expect(hiddenTl.items).toHaveLength(1);
    expect(hiddenTl.items[0].title).toBe('测试文章');
    expect(hiddenTl.items[0].prefer_iframe).toBe(true);
    expect(hiddenTl.items[0].labels).toEqual(['已标记']);

    const detail = await (await app.request(`/api/entries/${e1}`, { headers })).json() as {
      title: string;
      feed_html: string;
      prefer_iframe: boolean;
    };
    expect(detail.title).toBe('测试文章');
    expect(detail.feed_html).toBe('<p>原文</p>');
    expect(detail.prefer_iframe).toBe(true);

    // Delete rule with replay=1 -> fully reversible! Original title and html come right back!
    await app.request(`/api/rules/${createRes.rule.id}?replay=1`, { method: 'DELETE', headers });
    const restoredTl = await (await app.request('/api/timeline?filter=all', { headers })).json() as {
      items: Array<{ title: string; prefer_iframe: boolean; labels: string[] }>;
    };
    expect(restoredTl.items).toHaveLength(1);
    expect(restoredTl.items[0].title).toBe('【推广】测试文章');
    expect(restoredTl.items[0].prefer_iframe).toBe(false);
    expect(restoredTl.items[0].labels).toEqual([]);

    const beforeUpdated = (db.prepare('SELECT updated_at FROM entries WHERE id = ?').get(e1) as { updated_at: number }).updated_at;
    await new Promise((r) => setTimeout(r, 15));
    const replay2 = replayAllEntries(db);
    expect(replay2.processed).toBe(1);
    const afterUpdated = (db.prepare('SELECT updated_at FROM entries WHERE id = ?').get(e1) as { updated_at: number }).updated_at;
    expect(afterUpdated).toBe(beforeUpdated);
  });
});
