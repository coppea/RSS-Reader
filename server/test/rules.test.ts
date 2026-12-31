import { describe, expect, it } from 'vitest';
import type { Rule } from '../src/types.js';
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

  it('enforces hide > collapse precedence and merges action flags', () => {
    const rules = [
      makeRule({
        id: 1,
        name: '折叠',
        priority: 10,
        actions: {
          collapse: true,
          auto_extract: true,
          rewrites: [{ target: 'title', pattern: '【广告】', replacement: '' }]
        }
      }),
      makeRule({
        id: 2,
        name: '隐藏',
        priority: 20,
        actions: {
          hide: true,
          auto_summary: true,
          rewrites: [{ target: 'html', pattern: '广告', replacement: '', isRegex: true }]
        }
      })
    ];
    const res = evaluateEntry(sampleEntry, rules);
    expect(res.ruleState).toBe('hidden');
    expect(res.actions.auto_extract).toBe(true);
    expect(res.actions.auto_summary).toBe(true);
    expect(res.hits[0].summary).toContain('改写×1');
    expect(res.actions.rewrites).toHaveLength(2);
    expect(applyRewrites('【广告】双十一京东满减攻略', res.actions.rewrites, 'title')).toBe(
      '双十一京东满减攻略'
    );
    expect(applyRewrites('<p>广告文本</p>', res.actions.rewrites, 'html')).toBe('<p>文本</p>');
  });

  it('applies rewrite targets independently and cleans trailing boilerplate', () => {
    const rewrites = [
      { target: 'html' as const, pattern: '\\s*<p[^>]*>[^<]*版权归原作者所有[^<]*</p>\\s*$', replacement: '', isRegex: true },
      { target: 'title' as const, pattern: '[广告]', replacement: '', isRegex: false }
    ];
    const html = '<p>真正的正文</p>\n<p class="post-notice">本文内容来自网络，版权归原作者所有。转载请注明出处</p>';
    expect(applyRewrites(html, rewrites, 'html')).toBe('<p>真正的正文</p>');
    // A title rule must not leak into html and vice versa
    expect(applyRewrites('[广告]标题', rewrites, 'title')).toBe('标题');
    expect(applyRewrites('<p>原文尾巴</p><p>本文内容来自网络，版权归原作者所有。</p>', [
      { target: 'html', pattern: '版权归原作者所有', replacement: 'X' }
    ], 'html')).toBe('<p>原文尾巴</p><p>本文内容来自网络，X。</p>');
  });

  it('validates rewrite definitions and allows longer regex patterns for rewrites', () => {
    const okMatch = { mode: 'all' as const, conditions: [] };
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'html', pattern: 'x', replacement: '', isRegex: false }]
      }).ok
    ).toBe(true);
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'body' as never, pattern: 'x', replacement: '' }]
      }).ok
    ).toBe(false);
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'html', pattern: '', replacement: '' }]
      }).ok
    ).toBe(false);
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'html', pattern: '(a+)+$', replacement: '', isRegex: true }]
      }).ok
    ).toBe(false);
    // 300-char regex exceeds the 200 condition limit but is allowed for rewrites (500)
    const longPattern = '版权归原作者所有' + '.'.repeat(290);
    expect(longPattern.length).toBeGreaterThan(200);
    expect(longPattern.length).toBeLessThanOrEqual(500);
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'html', pattern: longPattern, replacement: '', isRegex: true }]
      }).ok
    ).toBe(true);
    // Over 500 still rejected
    expect(
      validateRuleDefinition('global', okMatch, {
        rewrites: [{ target: 'html', pattern: 'x'.repeat(501), replacement: '', isRegex: true }]
      }).ok
    ).toBe(false);
    // Condition regex limit stays at 200
    expect(
      validateRuleDefinition(
        'global',
        { mode: 'all', conditions: [{ field: 'title', op: 'regex', value: 'x'.repeat(201) }] },
        {}
      ).ok
    ).toBe(false);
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

  it('supports rule CRUD, preview, replay, hidden filter, and reversibility', async () => {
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
        actions: { auto_extract: true }
      })
    })).json() as { checked: number; matched: number };
    expect(prevRes.matched).toBe(1);

    // Create rule with hide + label + auto_extract + replayAfter
    const createRes = await (await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '隐藏推广并标记',
        scope: 'feed',
        feed_id: f1,
        match: { mode: 'any', conditions: [{ field: 'title', op: 'contains', value: '推广' }] },
        actions: {
          hide: true,
          auto_extract: true,
          label: '已标记'
        },
        replayAfter: true
      })
    })).json() as { rule: Rule; replay: { hidden: number; labeled: number } };
    expect(createRes.replay.hidden).toBe(1);
    expect(createRes.replay.labeled).toBe(1);

    // Hidden from normal timeline, visible in hidden filter
    const normalTl = await (await app.request('/api/timeline?filter=all', { headers })).json() as { items: unknown[] };
    expect(normalTl.items).toHaveLength(0);

    const hiddenTl = await (await app.request('/api/timeline?filter=hidden', { headers })).json() as {
      items: Array<{ title: string; labels: string[] }>;
    };
    expect(hiddenTl.items).toHaveLength(1);
    expect(hiddenTl.items[0].title).toBe('【推广】测试文章');
    expect(hiddenTl.items[0].labels).toEqual(['已标记']);

    const detail = await (await app.request(`/api/entries/${e1}`, { headers })).json() as {
      title: string;
      feed_html: string;
    };
    expect(detail.title).toBe('【推广】测试文章');
    expect(detail.feed_html).toBe('<p>原文尾巴</p>');

    // Delete rule with replay=1 -> fully reversible!
    await app.request(`/api/rules/${createRes.rule.id}?replay=1`, { method: 'DELETE', headers });
    const restoredTl = await (await app.request('/api/timeline?filter=all', { headers })).json() as {
      items: Array<{ title: string; labels: string[] }>;
    };
    expect(restoredTl.items).toHaveLength(1);
    expect(restoredTl.items[0].title).toBe('【推广】测试文章');
    expect(restoredTl.items[0].labels).toEqual([]);

    const beforeUpdated = (db.prepare('SELECT updated_at FROM entries WHERE id = ?').get(e1) as { updated_at: number }).updated_at;
    await new Promise((r) => setTimeout(r, 15));
    const replay2 = replayAllEntries(db);
    expect(replay2.processed).toBe(1);
    const afterUpdated = (db.prepare('SELECT updated_at FROM entries WHERE id = ?').get(e1) as { updated_at: number }).updated_at;
    expect(afterUpdated).toBe(beforeUpdated);
  });

  it('applies read-time rewrites to title and html without mutating stored content', async () => {
    const config = loadConfig({ dbPath: ':memory:', appToken: 'tok', hmacSecret: 'sec' });
    const db = openDatabase(':memory:');
    const app = createApp(db, config, new FeedScheduler(db, config));
    const headers = { Authorization: 'Bearer tok', 'Content-Type': 'application/json' };
    const now = Date.now();

    const f1 = Number(
      db.prepare("INSERT INTO feeds (url, site_url, title, group_name, content_cleanup_mode, next_fetch_at, created_at) VALUES ('https://www.bohaishibei.com/feed', 'https://www.bohaishibei.com/', '博海拾贝', '默认', 'off', 0, ?)").run(now).lastInsertRowid
    );
    const rawHtml = '<p>真正的正文。</p><p>本文内容来自网络，版权归原作者所有。转载请注明出处：<a href="https://www.bohaishibei.com/post/1/">https://www.bohaishibei.com/post/1/</a></p>';
    const e1 = Number(
      db.prepare("INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://www.bohaishibei.com/post/1/', '【推广】测试文章', '正文', ?, ?, ?, 'h1')").run(f1, now, now, now).lastInsertRowid
    );
    db.prepare("INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, '真正的正文。本文内容来自网络，版权归原作者所有。', ?)").run(e1, rawHtml, now);

    const createRes = await (await app.request('/api/rules', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: '清理版权尾注',
        scope: 'global',
        match: { mode: 'any', conditions: [] },
        actions: {
          rewrites: [
            { target: 'title', pattern: '【推广】', replacement: '', isRegex: false },
            {
              target: 'html',
              pattern: '\\s*<p>[^<]*版权归原作者所有[\\s\\S]*?</p>\\s*$',
              replacement: '',
              isRegex: true
            }
          ]
        },
        replayAfter: true
      })
    })).json() as { rule: Rule };
    expect(createRes.rule.actions.rewrites).toHaveLength(2);

    const detail = await (await app.request(`/api/entries/${e1}`, { headers })).json() as {
      title: string;
      feed_html: string;
    };
    expect(detail.title).toBe('测试文章');
    expect(detail.feed_html).toBe('<p>真正的正文。</p>');

    const tl = await (await app.request('/api/timeline?filter=all', { headers })).json() as {
      items: Array<{ title: string }>;
    };
    expect(tl.items[0].title).toBe('测试文章');

    // Stored content stays raw: rewrites are applied at read time only
    const stored = db.prepare('SELECT feed_html FROM contents WHERE entry_id = ?').get(e1) as { feed_html: string };
    expect(stored.feed_html).toBe(rawHtml);
    const storedEntry = db.prepare('SELECT title FROM entries WHERE id = ?').get(e1) as { title: string };
    expect(storedEntry.title).toBe('【推广】测试文章');

    // Re-running replay keeps the merged rewrites available
    const replay = replayAllEntries(db);
    expect(replay.processed).toBe(1);

    // Deleting the rule restores the original display (fully reversible)
    await app.request(`/api/rules/${createRes.rule.id}?replay=1`, { method: 'DELETE', headers });
    const restored = await (await app.request(`/api/entries/${e1}`, { headers })).json() as {
      title: string;
      feed_html: string;
    };
    expect(restored.title).toBe('【推广】测试文章');
    expect(restored.feed_html).toBe(rawHtml);
  });
});
