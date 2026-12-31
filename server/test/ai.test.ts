import { afterEach, describe, expect, it, vi } from 'vitest';
import { loadConfig } from '../src/config.js';
import { openDatabase } from '../src/db.js';
import { FeedScheduler } from '../src/scheduler.js';
import { createApp } from '../src/app.js';
import {
  buildSummaryMessages,
  groupTranslateBlocks,
  isAlreadyTargetLang,
  parseBatchTranslateOutput,
  parseModelChain,
  REASONING_MAX_TOKENS_FLOOR,
  resetChatDialectCache,
  stripThinkTags,
  SUMMARY_MAX_TOKENS,
  summaryPromptVersionFor,
  ThinkStreamFilter
} from '../src/ai.js';

function createTestHarness() {
  const config = loadConfig({
    dbPath: ':memory:',
    appToken: 'secret-token',
    hmacSecret: 'hmac-test-secret'
  });
  const db = openDatabase(':memory:');
  const scheduler = new FeedScheduler(db, config);
  const app = createApp(db, config, scheduler);
  return { app, db, config };
}

function seedEntry(
  db: ReturnType<typeof openDatabase>,
  opts: { title: string; html: string; text: string }
): number {
  const now = Date.now();
  const f = db
    .prepare(
      "INSERT INTO feeds (url, site_url, title, group_name, next_fetch_at, created_at) VALUES ('https://en.example/rss', 'https://en.example/', 'English Blog', 'Tech', 0, ?)"
    )
    .run(now);
  const feedId = Number(f.lastInsertRowid);
  const e = db
    .prepare(
      "INSERT INTO entries (feed_id, guid, url, title, snippet, published_at, fetched_at, updated_at, content_hash) VALUES (?, 'g1', 'https://en.example/p/1', ?, ?, ?, ?, ?, 'h1')"
    )
    .run(feedId, opts.title, opts.text.slice(0, 100), now, now, now);
  const entryId = Number(e.lastInsertRowid);
  db.prepare(
    'INSERT INTO contents (entry_id, feed_html, plain_text, updated_at) VALUES (?, ?, ?, ?)'
  ).run(entryId, opts.html, opts.text, now);
  return entryId;
}

function parseSseEvents(raw: string): Array<{ event: string; data: unknown }> {
  const out: Array<{ event: string; data: unknown }> = [];
  for (const frame of raw.replace(/\r\n/g, '\n').split('\n\n')) {
    if (!frame.trim()) continue;
    let event = 'message';
    const dataLines: string[] = [];
    for (const line of frame.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim();
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart());
    }
    if (dataLines.length === 0) continue;
    const joined = dataLines.join('\n');
    try {
      out.push({ event, data: JSON.parse(joined) });
    } catch {
      out.push({ event, data: joined });
    }
  }
  return out;
}

function makeSseResponse(chunks: string[]): Response {
  const encoder = new TextEncoder();
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const c of chunks) {
        controller.enqueue(encoder.encode(c));
      }
      controller.close();
    }
  });
  return new Response(stream, {
    status: 200,
    headers: { 'Content-Type': 'text/event-stream; charset=utf-8' }
  });
}

afterEach(() => {
  vi.restoreAllMocks();
  resetChatDialectCache();
});

describe('M3 AI helpers', () => {
  it('strips <think> tags both statically and across split stream chunks', () => {
    expect(stripThinkTags('<think>internal reasoning</think>\n\n最终译文')).toBe('最终译文');
    expect(stripThinkTags('前文<think>unclosed tail')).toBe('前文');

    const filter = new ThinkStreamFilter();
    const parts = [
      filter.push('开始<thi'),
      filter.push('nk>秘密推理'),
      filter.push('</thi'),
      filter.push('nk>结束'),
      filter.flush()
    ];
    expect(parts.join('')).toBe('开始结束');
  });

  it('parses model fallback chain cleanly', () => {
    expect(parseModelChain(' deepseek-chat , gpt-4o-mini\ndeepseek-chat ,  ')).toEqual([
      'deepseek-chat',
      'gpt-4o-mini'
    ]);
  });

  it('detects target language accurately including CJK scripts', () => {
    expect(isAlreadyTargetLang('这是一篇关于阅读器架构设计的中文文章。', 'zh-CN')).toBe(true);
    expect(isAlreadyTargetLang('This lightweight RSS reader supports streaming summaries.', 'zh-CN')).toBe(false);
    expect(isAlreadyTargetLang('使用 React 和 SQLite 构建极简个人应用', 'zh-CN')).toBe(true);
    expect(isAlreadyTargetLang('これは日本語の記事のテストです。', 'zh-CN')).toBe(false);
    expect(isAlreadyTargetLang('이것은 한국어 테스트 문장입니다.', 'zh-CN')).toBe(false);
    expect(isAlreadyTargetLang('Hello world this is already written in English.', 'en')).toBe(true);
    expect(isAlreadyTargetLang('你好世界这是中文内容', 'en')).toBe(false);
  });

  it('scales summary length with source size and always asks for an author stance line', () => {
    const shortPrompt = buildSummaryMessages('标题', '短讯正文。', 'zh-CN', '', false);
    expect(shortPrompt).toHaveLength(2);
    expect(shortPrompt[0].role).toBe('system');
    expect(shortPrompt[0].content).toContain('不编造原文没有的事实');
    expect(shortPrompt[0].content).not.toContain('背景补充');
    const shortUser = shortPrompt[1].content;
    expect(shortUser).toContain('简体中文');
    expect(shortUser).toContain('全文 1 句，总字数不超过 40 字');
    expect(shortUser).toContain('作者立场：');
    expect(shortUser).not.toContain('背景补充');
    expect(shortUser).not.toContain('核心要点');
    expect(shortUser).not.toContain('一句话结论');
    expect(shortUser).not.toContain('补充要求');

    const mediumUser = buildSummaryMessages('T', '中'.repeat(1500), 'zh-CN')[1].content;
    expect(mediumUser).toContain('全文 2–3 句，总字数约 90–150 字');

    const longUser = buildSummaryMessages('T', '长'.repeat(9000), 'en')[1].content;
    expect(longUser).toContain('English');
    expect(longUser).toContain('全文 4–5 句，总词数约 120–170 词');

    const withExtra = buildSummaryMessages('T', 'Body', 'en', '  focus on pricing  ');
    expect(withExtra[1].content).toContain('补充要求（与上述规则冲突时以此为准）：focus on pricing');

    const withBg = buildSummaryMessages('T', 'Body', 'zh-CN', '', true);
    expect(withBg[0].content).toContain('背景补充');
    expect(withBg[1].content).toContain('背景补充（模型知识）：');
    expect(withBg[1].content).toContain('6. 原文没有的信息不要写');

    expect(summaryPromptVersionFor(true)).toBe('v3+bg');
    expect(summaryPromptVersionFor(false)).toBe('v3');
    expect(SUMMARY_MAX_TOKENS).toBe(800);
  });

  it('groups translation blocks and parses numbered batch output with strict fallback', () => {
    const blocks = [
      { id: 'b0', text: 'First paragraph.' },
      { id: 'b1', text: 'Second paragraph.' },
      { id: 'b2', text: 'x'.repeat(1000) },
      { id: 'b3', text: 'Final paragraph.' }
    ];
    const groups = groupTranslateBlocks(blocks, 6, 1600);
    expect(groups.map((g) => g.map((b) => b.id))).toEqual([['b0', 'b1'], ['b2'], ['b3']]);

    expect(parseBatchTranslateOutput('[1] 第一段。\n\n[2] 第二段。', 2)).toEqual(['第一段。', '第二段。']);
    expect(parseBatchTranslateOutput('[1] 第一段只有一段。', 2)).toBeNull();
    expect(parseBatchTranslateOutput('[2] 错序。\n[1] 错序。', 2)).toBeNull();
    expect(parseBatchTranslateOutput('[1] \n[2] 第二段。', 2)).toBeNull();
  });
});

describe('M3 AI settings & SSE routes', () => {
  const headers = { Authorization: 'Bearer secret-token', 'Content-Type': 'application/json' };

  it('persists AI settings, masks API keys, preserves key on partial update, and clears when requested', async () => {
    const { app } = createTestHarness();

    const init = (await (await app.request('/api/ai/settings', { headers })).json()) as {
      translateProvider: string;
      translateModel: string;
      summaryHasApiKey: boolean;
    };
    expect(init.translateProvider).toBe('bilibili');
    expect(init.translateModel).toBe('Index-Translate-9B');
    expect(init.summaryHasApiKey).toBe(false);

    const saved = (await (
      await app.request('/api/ai/settings', {
        method: 'PUT',
        headers,
        body: JSON.stringify({
          summaryBaseUrl: 'https://api.deepseek.com/v1/',
          summaryApiKey: 'sk-1234567890abcdef',
          summaryModels: 'model-a,model-b'
        })
      })
    ).json()) as {
      summaryBaseUrl: string;
      summaryHasApiKey: boolean;
      summaryApiKeyPreview: string;
      summaryModels: string;
    };
    expect(saved.summaryBaseUrl).toBe('https://api.deepseek.com/v1');
    expect(saved.summaryHasApiKey).toBe(true);
    expect(saved.summaryApiKeyPreview).toBe('sk-1***cdef');
    expect(JSON.stringify(saved)).not.toContain('sk-1234567890abcdef');

    // Partial update without summaryApiKey preserves existing key
    const partial = (await (
      await app.request('/api/ai/settings', {
        method: 'PUT',
        headers,
        body: JSON.stringify({ targetLang: 'zh-TW' })
      })
    ).json()) as { summaryHasApiKey: boolean; targetLang: string };
    expect(partial.summaryHasApiKey).toBe(true);
    expect(partial.targetLang).toBe('zh-TW');

    // Explicit clear removes key
    const cleared = (await (
      await app.request('/api/ai/settings', {
        method: 'PUT',
        headers,
        body: JSON.stringify({ clearSummaryApiKey: true })
      })
    ).json()) as { summaryHasApiKey: boolean; summaryApiKeyPreview: string };
    expect(cleared.summaryHasApiKey).toBe(false);
    expect(cleared.summaryApiKeyPreview).toBe('');
  });

  it('streams AI summary with model fallback, caches in ai_results, and supports force regeneration', async () => {
    const { app, db } = createTestHarness();
    const entryId = seedEntry(db, {
      title: 'Building a Local RSS Reader',
      html: '<p>We built a single-container RSS reader with SQLite FTS5 and PWA support.</p>',
      text: 'We built a single-container RSS reader with SQLite FTS5 and PWA support.'
    });

    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({
        summaryBaseUrl: 'https://llm.example/v1',
        summaryApiKey: 'sk-test-key',
        summaryModels: 'failing-model,working-model'
      })
    });

    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      const body = JSON.parse(String(init?.body || '{}')) as { model?: string; max_tokens?: number };
      if (body.model === 'failing-model') {
        return new Response(JSON.stringify({ error: { message: 'model unavailable' } }), { status: 503 });
      }
      return makeSseResponse([
        'data: {"choices":[{"delta":{"content":"<think>思考</think>**一句话结论**："}}]}\n\n',
        'data: {"choices":[{"delta":{"content":"单容器轻量 RSS 阅读器。"}}]}\n\n',
        'data: [DONE]\n\n'
      ]);
    });

    const r1 = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed' })
    });
    expect(r1.status).toBe(200);
    const events1 = parseSseEvents(await r1.text());
    const deltas = events1
      .filter((e) => e.event === 'delta')
      .map((e) => (e.data as { text: string }).text)
      .join('');
    expect(deltas).toBe('**一句话结论**：单容器轻量 RSS 阅读器。');
    expect(deltas).not.toContain('思考');
    const workingBody = JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body || '{}')) as { max_tokens?: number };
    expect(workingBody.max_tokens).toBe(SUMMARY_MAX_TOKENS);

    const done1 = events1.find((e) => e.event === 'done')?.data as {
      markdown: string;
      model: string;
      cached: boolean;
    };
    expect(done1.model).toBe('working-model');
    expect(done1.cached).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(2); // failed model + fallback model

    // Second request hits SQLite cache with zero extra fetch calls
    const r2 = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed' })
    });
    const events2 = parseSseEvents(await r2.text());
    const done2 = events2.find((e) => e.event === 'done')?.data as { cached: boolean; markdown: string };
    expect(done2.cached).toBe(true);
    expect(done2.markdown).toBe(done1.markdown);
    expect(fetchMock).toHaveBeenCalledTimes(2);

    // Force regeneration calls upstream again
    const r3 = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed', force: true })
    });
    const events3 = parseSseEvents(await r3.text());
    const done3 = events3.find((e) => e.event === 'done')?.data as { cached: boolean };
    expect(done3.cached).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('summarizes the rewritten content and title from read-time rule rewrites', async () => {
    const { app, db } = createTestHarness();
    const entryId = seedEntry(db, {
      title: '【推广】UniFi 安全更新',
      html: '<p>正文第一段。</p><p>本文内容来自网络，版权归原作者所有。转载请注明出处。</p>',
      text: '正文第一段。本文内容来自网络，版权归原作者所有。转载请注明出处。'
    });
    db.prepare('UPDATE entries SET rule_actions_json = ? WHERE id = ?').run(
      JSON.stringify({
        rewrites: [
          { target: 'title', pattern: '【推广】', replacement: '', isRegex: false },
          {
            target: 'html',
            pattern: '\\s*<p>[^<]*版权归原作者所有[^<]*</p>\\s*$',
            replacement: '',
            isRegex: true
          }
        ]
      }),
      entryId
    );

    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({
        summaryBaseUrl: 'https://llm.example/v1',
        summaryApiKey: 'sk-test-key',
        summaryModels: 'working-model'
      })
    });

    let sentBody = '';
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      sentBody = String(init?.body || '');
      return makeSseResponse([
        'data: {"choices":[{"delta":{"content":"摘要"}}]}\n\n',
        'data: [DONE]\n\n'
      ]);
    });

    const res = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed' })
    });
    expect(res.status).toBe(200);
    await res.text();
    expect(sentBody).toContain('正文第一段');
    expect(sentBody).toContain('UniFi 安全更新');
    expect(sentBody).not.toContain('【推广】');
    expect(sentBody).not.toContain('版权归原作者所有');
  });

  it('persists the summary background toggle (default off) and isolates cached summaries by background mode', async () => {
    const { app, db } = createTestHarness();
    const init = (await (await app.request('/api/ai/settings', { headers })).json()) as {
      summaryBackground: boolean;
    };
    expect(init.summaryBackground).toBe(false);

    const entryId = seedEntry(db, {
      title: 'Background Test',
      html: '<p>Some article body text for the background toggle.</p>',
      text: 'Some article body text for the background toggle.'
    });
    const enabled = (await (
      await app.request('/api/ai/settings', {
        method: 'PUT',
        headers,
        body: JSON.stringify({
          summaryBaseUrl: 'https://bg.example/v1',
          summaryApiKey: 'sk-test-key',
          summaryModels: 'model-bg',
          summaryBackground: true
        })
      })
    ).json()) as { summaryBackground: boolean };
    expect(enabled.summaryBackground).toBe(true);

    const prompts: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      const body = JSON.parse(String(init?.body || '{}')) as { messages?: Array<{ content: string }> };
      prompts.push(body.messages?.map((m) => m.content).join('\n') || '');
      return makeSseResponse([
        'data: {"choices":[{"delta":{"content":"摘要。\\n作者立场：作者认为很重要。\\n背景补充（模型知识）：这是一些背景。"}}]}\n\n',
        'data: [DONE]\n\n'
      ]);
    });

    const r = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed' })
    });
    expect(r.status).toBe(200);
    await r.text();
    expect(prompts[0]).toContain('背景补充（模型知识）：');
    expect(prompts[0]).toContain('作者立场：');

    const cacheOn = (await (
      await app.request(`/api/entries/${entryId}/ai/cache?sourceMode=feed`, { headers })
    ).json()) as { summary: { markdown: string } | null };
    expect(cacheOn.summary?.markdown).toContain('背景补充');

    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({ summaryBackground: false })
    });
    const cacheOff = (await (
      await app.request(`/api/entries/${entryId}/ai/cache?sourceMode=feed`, { headers })
    ).json()) as { summary: unknown };
    expect(cacheOff.summary).toBeNull();
  });

  it('adapts chat payload dialect for reasoning models: max_completion_tokens retry, temperature drop, and cache', async () => {
    const { app, db } = createTestHarness();
    const entryId = seedEntry(db, {
      title: 'Reasoning Model Test',
      html: '<p>Body text for a concise summary.</p>',
      text: 'Body text for a concise summary.'
    });
    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({
        summaryBaseUrl: 'https://gpt.example/v1',
        summaryApiKey: 'sk-test-key',
        summaryModels: 'gpt-5.6-terra'
      })
    });

    const payloads: Array<Record<string, unknown>> = [];
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      const body = JSON.parse(String(init?.body || '{}')) as Record<string, unknown>;
      payloads.push(body);
      if ('max_tokens' in body) {
        return new Response(
          JSON.stringify({
            error: {
              message:
                "Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."
            }
          }),
          { status: 400, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if ('temperature' in body) {
        return new Response(
          JSON.stringify({
            error: {
              message:
                "Unsupported value: 'temperature' does not support 0.3 with this model. Only the default (1) value is supported."
            }
          }),
          { status: 400, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return makeSseResponse([
        'data: {"choices":[{"delta":{"content":"短摘要。"}}]}\n\n',
        'data: [DONE]\n\n'
      ]);
    });

    const r1 = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed' })
    });
    expect(r1.status).toBe(200);
    const events = parseSseEvents(await r1.text());
    const done = events.find((e) => e.event === 'done')?.data as { markdown: string; cached: boolean };
    expect(done.markdown).toBe('短摘要。');
    expect(done.cached).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(payloads[0]).toMatchObject({ max_tokens: SUMMARY_MAX_TOKENS, temperature: 0.3 });
    expect('max_completion_tokens' in payloads[0]).toBe(false);
    expect(payloads[1]).toMatchObject({ max_completion_tokens: REASONING_MAX_TOKENS_FLOOR, temperature: 0.3 });
    expect('max_tokens' in payloads[1]).toBe(false);
    expect(payloads[2]).toMatchObject({ max_completion_tokens: REASONING_MAX_TOKENS_FLOOR });
    expect('temperature' in payloads[2]).toBe(false);
    expect('max_tokens' in payloads[2]).toBe(false);

    // The learned dialect is reused directly, with no extra 400 round-trips.
    const r2 = await app.request(`/api/entries/${entryId}/ai/summary`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ sourceMode: 'feed', force: true })
    });
    const events2 = parseSseEvents(await r2.text());
    expect(events2.find((e) => e.event === 'done')).toBeTruthy();
    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(payloads[3]).toMatchObject({ max_completion_tokens: REASONING_MAX_TOKENS_FLOOR });
    expect('temperature' in payloads[3]).toBe(false);
    expect('max_tokens' in payloads[3]).toBe(false);
  });

  it('adapts non-stream chat payloads (test channel) with reasoning token floor and dialect cache', async () => {
    const { app } = createTestHarness();
    await app.request('/api/ai/settings', {
      method: 'PUT',
      headers,
      body: JSON.stringify({
        summaryBaseUrl: 'https://gpt2.example/v1',
        summaryApiKey: 'sk-test-key',
        summaryModels: 'gpt-5.6-terra'
      })
    });

    const payloads: Array<Record<string, unknown>> = [];
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      const body = JSON.parse(String(init?.body || '{}')) as Record<string, unknown>;
      payloads.push(body);
      if ('max_tokens' in body) {
        return new Response(
          JSON.stringify({
            error: {
              message:
                "Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."
            }
          }),
          { status: 400, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(
        JSON.stringify({ choices: [{ message: { content: '连通性正常' } }] }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const t1 = (await (
      await app.request('/api/ai/test', {
        method: 'POST',
        headers,
        body: JSON.stringify({ channel: 'summary' })
      })
    ).json()) as { ok: boolean; model?: string };
    expect(t1.ok).toBe(true);
    expect(t1.model).toBe('gpt-5.6-terra');
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(payloads[0]).toMatchObject({ max_tokens: 32, temperature: 0, stream: false });
    expect(payloads[1]).toMatchObject({
      max_completion_tokens: REASONING_MAX_TOKENS_FLOOR,
      temperature: 0,
      stream: false
    });
    expect('max_tokens' in payloads[1]).toBe(false);

    const t2 = (await (
      await app.request('/api/ai/test', {
        method: 'POST',
        headers,
        body: JSON.stringify({ channel: 'summary' })
      })
    ).json()) as { ok: boolean };
    expect(t2.ok).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(payloads[2]).toMatchObject({
      max_completion_tokens: REASONING_MAX_TOKENS_FLOOR,
      temperature: 0
    });
    expect('max_tokens' in payloads[2]).toBe(false);
  });

  it('translates English blocks concurrently, skips Chinese blocks, sends enable_thinking=false for Bilibili, and caches results', async () => {
    const { app, db } = createTestHarness();
    const entryId = seedEntry(db, {
      title: 'Hello Reader',
      html: '<p>First English paragraph.</p><p>这是一段已经是中文的说明。</p>',
      text: 'First English paragraph. 这是一段已经是中文的说明。'
    });

    const payloads: Array<{ model?: string; chat_template_kwargs?: { enable_thinking?: boolean }; messages?: Array<{ content: string }> }> = [];
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
      const body = JSON.parse(String(init?.body || '{}')) as typeof payloads[number];
      payloads.push(body);
      const userContent = body.messages?.[0]?.content || '';
      const out = userContent.includes('Hello Reader') ? '你好阅读器' : '第一段英文内容。';
      return new Response(
        JSON.stringify({ choices: [{ message: { content: out } }] }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    });

    const r1 = await app.request(`/api/entries/${entryId}/ai/translate`, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        sourceMode: 'feed',
        title: 'Hello Reader',
        blocks: [
          { id: 'b0', text: 'First English paragraph.' },
          { id: 'b1', text: '这是一段已经是中文的说明。' }
        ]
      })
    });
    expect(r1.status).toBe(200);
    const events1 = parseSseEvents(await r1.text());
    const done1 = events1.find((e) => e.event === 'done')?.data as {
      title: string;
      blocks: Record<string, string>;
      cached: boolean;
      provider: string;
    };
    expect(done1.title).toBe('你好阅读器');
    expect(done1.blocks).toEqual({ b0: '第一段英文内容。' }); // b1 skipped
    expect(done1.cached).toBe(false);
    expect(done1.provider).toBe('Index-Translate');
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(payloads[0].chat_template_kwargs?.enable_thinking).toBe(false);

    // Second call returns cached translation with zero upstream calls
    const r2 = await app.request(`/api/entries/${entryId}/ai/translate`, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        sourceMode: 'feed',
        title: 'Hello Reader',
        blocks: [
          { id: 'b0', text: 'First English paragraph.' },
          { id: 'b1', text: '这是一段已经是中文的说明。' }
        ]
      })
    });
    const done2 = parseSseEvents(await r2.text()).find((e) => e.event === 'done')?.data as {
      cached: boolean;
      title: string;
    };
    expect(done2.cached).toBe(true);
    expect(done2.title).toBe('你好阅读器');
    expect(fetchMock).toHaveBeenCalledTimes(2);

    // Pure Chinese article skips upstream entirely
    const rZh = await app.request(`/api/entries/${entryId}/ai/translate`, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        sourceMode: 'feed',
        title: '中文标题不需要翻译',
        blocks: [{ id: 'b0', text: '这是一篇完全使用简体中文撰写的文章段落。' }]
      })
    });
    const doneZh = parseSseEvents(await rZh.text()).find((e) => e.event === 'done')?.data as {
      skippedSameLang?: boolean;
    };
    expect(doneZh.skippedSameLang).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});
