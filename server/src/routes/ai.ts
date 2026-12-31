import type { Hono } from 'hono';
import { streamSSE } from 'hono/streaming';
import {
  buildBatchTranslateMessages,
  buildSummaryMessages,
  buildTranslateMessages,
  completeChatWithEndpoints,
  computeAiHash,
  getExactCachedAiResult,
  getLatestEntryAiCache,
  groupTranslateBlocks,
  isAlreadyTargetLang,
  parseBatchTranslateOutput,
  resolveSummaryEndpoint,
  resolveTranslateEndpoints,
  saveCachedAiResult,
  streamChatCompletion,
  stripHtmlToText,
  SUMMARY_MAX_TOKENS,
  summaryPromptVersionFor,
  testAiChannel,
  TRANSLATE_PROMPT_VERSION
} from '../ai.js';
import {
  loadEffectiveAiSettings,
  saveAiSettings,
  toPublicAiSettings
} from '../ai-settings.js';
import type { AppConfig } from '../config.js';
import { cleanArticleHtml, normalizeContentCleanupMode, DEFAULT_CONTENT_CLEANUP_MODE } from '../content-clean.js';
import type { RssDatabase } from '../db.js';
import { applyRewrites, type StoredRuleActions } from '../rules.js';
import type {
  AiSummaryPayload,
  AiTranslationPayload,
  UpdateAiSettingsInput
} from '../types.js';

export function registerAiRoutes(app: Hono, db: RssDatabase, config: AppConfig): void {
  app.get('/api/ai/settings', (c) => {
    return c.json(toPublicAiSettings(loadEffectiveAiSettings(db, config)));
  });

  app.put('/api/ai/settings', async (c) => {
    const body = (await c.req.json().catch(() => null)) as UpdateAiSettingsInput | null;
    if (!body || typeof body !== 'object') {
      return c.json({ error: 'Invalid JSON' }, 400);
    }
    return c.json(saveAiSettings(db, config, body));
  });

  app.post('/api/ai/test', async (c) => {
    const body = (await c.req.json().catch(() => ({}))) as { channel?: 'summary' | 'translate' };
    const channel = body.channel === 'translate' ? 'translate' : 'summary';
    return c.json(await testAiChannel(db, config, channel));
  });

  app.get('/api/entries/:id/ai/cache', (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);
    const sourceMode = c.req.query('sourceMode') === 'extracted' ? 'extracted' : 'feed';
    const settings = loadEffectiveAiSettings(db, config);
    const lang = (c.req.query('lang') || settings.targetLang || 'zh-CN').trim();
    return c.json(
      getLatestEntryAiCache(db, id, sourceMode, lang, summaryPromptVersionFor(settings.summaryBackground))
    );
  });

  app.post('/api/entries/:id/ai/summary', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);

    const body = (await c.req.json().catch(() => ({}))) as {
      sourceMode?: 'feed' | 'extracted';
      lang?: string;
      force?: boolean;
    };
    const sourceMode: 'feed' | 'extracted' = body.sourceMode === 'extracted' ? 'extracted' : 'feed';
    const force = Boolean(body.force);

    const row = db.prepare(`
      SELECT e.id, e.title, e.rule_actions_json,
             COALESCE(c.feed_html, '') AS feed_html,
             c.extracted_html,
             COALESCE(c.plain_text, '') AS plain_text,
             f.content_cleanup_mode AS content_cleanup_mode
      FROM entries e
      LEFT JOIN contents c ON c.entry_id = e.id
      LEFT JOIN feeds f ON f.id = e.feed_id
      WHERE e.id = ?
    `).get(id) as Record<string, unknown> | undefined;

    if (!row) return c.json({ error: 'Entry not found' }, 404);

    const settings = loadEffectiveAiSettings(db, config);
    const lang = (body.lang || settings.targetLang || 'zh-CN').trim();
    let storedActions: StoredRuleActions = {};
    try {
      storedActions = JSON.parse(String(row.rule_actions_json || '{}')) as StoredRuleActions;
    } catch {
      storedActions = {};
    }
    const rewrites = storedActions.rewrites;
    const cleanupMode =
      normalizeContentCleanupMode(row.content_cleanup_mode) ?? DEFAULT_CONTENT_CLEANUP_MODE;
    const title = applyRewrites(String(row.title || ''), rewrites, 'title');
    const feedHtml = cleanArticleHtml(
      applyRewrites(String(row.feed_html || ''), rewrites, 'html'),
      cleanupMode
    );
    const extractedHtml = row.extracted_html
      ? cleanArticleHtml(applyRewrites(String(row.extracted_html), rewrites, 'html'), cleanupMode)
      : null;
    const sourceText =
      sourceMode === 'extracted' && extractedHtml
        ? stripHtmlToText(extractedHtml) || String(row.plain_text || '')
        : stripHtmlToText(feedHtml) || String(row.plain_text || '');

    if (!sourceText.trim()) {
      return c.json({ error: '该文章暂无可供总结的正文内容，请先尝试「全文」抽取' }, 400);
    }

    const contentHash = computeAiHash(sourceMode, [title, sourceText]);
    const promptVersion = summaryPromptVersionFor(settings.summaryBackground);

    c.header('Cache-Control', 'no-cache, no-transform');
    c.header('X-Accel-Buffering', 'no');

    return streamSSE(c, async (stream) => {
      const abortController = new AbortController();
      stream.onAbort(() => abortController.abort());

      try {
        if (!force) {
          const cached = getExactCachedAiResult<{ markdown: string }>(
            db,
            id,
            'summary',
            lang,
            contentHash,
            promptVersion
          );
          if (cached?.data?.markdown) {
            const payload: AiSummaryPayload = {
              markdown: cached.data.markdown,
              provider: cached.provider,
              model: cached.model,
              cached: true,
              createdAt: cached.createdAt
            };
            await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
            return;
          }
        }

        const endpoint = resolveSummaryEndpoint(settings);
        await stream.writeSSE({
          event: 'meta',
          data: JSON.stringify({ provider: endpoint.providerLabel, model: endpoint.models[0], lang })
        });

        const messages = buildSummaryMessages(
          title,
          sourceText,
          lang,
          settings.summaryPromptExtra,
          settings.summaryBackground
        );
        const result = await streamChatCompletion(endpoint, messages, {
          signal: abortController.signal,
          maxTokens: SUMMARY_MAX_TOKENS,
          temperature: 0.3,
          onDelta: async (delta) => {
            if (!abortController.signal.aborted) {
              await stream.writeSSE({ event: 'delta', data: JSON.stringify({ text: delta }) });
            }
          }
        });

        if (abortController.signal.aborted) return;

        const createdAt = saveCachedAiResult(db, {
          entryId: id,
          kind: 'summary',
          lang,
          contentHash,
          provider: result.provider,
          model: result.model,
          promptVersion,
          result: { markdown: result.text }
        });

        const payload: AiSummaryPayload = {
          markdown: result.text,
          provider: result.provider,
          model: result.model,
          cached: false,
          createdAt
        };
        await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
      } catch (err) {
        if (!abortController.signal.aborted) {
          const message = err instanceof Error ? err.message : String(err);
          await stream.writeSSE({ event: 'error', data: JSON.stringify({ error: message }) });
        }
      }
    });
  });

  app.post('/api/entries/:id/ai/translate', async (c) => {
    const id = Number(c.req.param('id'));
    if (!Number.isFinite(id)) return c.json({ error: 'Invalid id' }, 400);

    const body = (await c.req.json().catch(() => null)) as {
      sourceMode?: 'feed' | 'extracted';
      lang?: string;
      force?: boolean;
      title?: string;
      blocks?: Array<{ id: string; text: string }>;
    } | null;

    if (!body || !Array.isArray(body.blocks)) {
      return c.json({ error: '缺少待翻译段落列表' }, 400);
    }

    const exists = db.prepare('SELECT id FROM entries WHERE id = ?').get(id);
    if (!exists) return c.json({ error: 'Entry not found' }, 404);

    const sourceMode: 'feed' | 'extracted' = body.sourceMode === 'extracted' ? 'extracted' : 'feed';
    const force = Boolean(body.force);
    const settings = loadEffectiveAiSettings(db, config);
    const lang = (body.lang || settings.targetLang || 'zh-CN').trim();
    const rawTitle = typeof body.title === 'string' ? body.title.trim().slice(0, 500) : '';
    const blocks = body.blocks
      .filter((b) => b && typeof b.id === 'string' && typeof b.text === 'string' && b.text.trim().length > 0)
      .slice(0, 150)
      .map((b) => ({ id: b.id.slice(0, 32), text: b.text.trim().slice(0, 4000) }));

    const contentHash = computeAiHash(
      sourceMode,
      [rawTitle, ...blocks.map((b) => `${b.id}:${b.text}`)]
    );

    c.header('Cache-Control', 'no-cache, no-transform');
    c.header('X-Accel-Buffering', 'no');

    return streamSSE(c, async (stream) => {
      const abortController = new AbortController();
      stream.onAbort(() => abortController.abort());

      try {
        if (!force) {
          const cached = getExactCachedAiResult<{
            title: string | null;
            blocks: Record<string, string>;
          }>(db, id, 'translate', lang, contentHash, TRANSLATE_PROMPT_VERSION);
          if (cached?.data?.blocks) {
            const payload: AiTranslationPayload = {
              title: cached.data.title ?? null,
              blocks: cached.data.blocks,
              provider: cached.provider,
              model: cached.model,
              lang: cached.lang,
              cached: true,
              createdAt: cached.createdAt
            };
            await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
            return;
          }
        }

        const shouldTranslateTitle = Boolean(rawTitle) && (force || !isAlreadyTargetLang(rawTitle, lang));
        const pendingBlocks = force ? blocks : blocks.filter((b) => !isAlreadyTargetLang(b.text, lang));
        const skipped = blocks.length - pendingBlocks.length;
        const total = pendingBlocks.length + (shouldTranslateTitle ? 1 : 0);

        if (total === 0) {
          const payload: AiTranslationPayload = {
            title: null,
            blocks: {},
            provider: '',
            model: '',
            lang,
            cached: false,
            skippedSameLang: true,
            createdAt: Date.now()
          };
          await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
          return;
        }

        const endpoints = resolveTranslateEndpoints(settings);
        await stream.writeSSE({
          event: 'start',
          data: JSON.stringify({ total, skipped, lang, provider: endpoints[0].providerLabel, model: endpoints[0].models[0] })
        });

        type Task =
          | { kind: 'title'; text: string }
          | { kind: 'batch'; items: Array<{ id: string; text: string }> };
        const tasks: Task[] = [];
        if (shouldTranslateTitle) tasks.push({ kind: 'title', text: rawTitle });
        for (const batch of groupTranslateBlocks(pendingBlocks)) {
          tasks.push({ kind: 'batch', items: batch });
        }

        const translatedBlocks: Record<string, string> = {};
        let translatedTitle: string | null = null;
        let usedProvider = endpoints[0].providerLabel;
        let usedModel = endpoints[0].models[0];
        let doneCount = 0;
        let successCount = 0;
        let lastError = '';
        let cursor = 0;

        const translateSingleBlock = async (item: { id: string; text: string }) => {
          try {
            const res = await completeChatWithEndpoints(
              endpoints,
              buildTranslateMessages(item.text, lang, false),
              { signal: abortController.signal, timeoutMs: 25_000, maxTokens: 2048, temperature: 0 }
            );
            if (abortController.signal.aborted) return;
            usedProvider = res.provider;
            usedModel = res.model;
            successCount += 1;
            doneCount += 1;
            translatedBlocks[item.id] = res.text;
            await stream.writeSSE({
              event: 'block',
              data: JSON.stringify({ id: item.id, text: res.text, done: doneCount, total })
            });
          } catch (err) {
            if (abortController.signal.aborted) return;
            doneCount += 1;
            lastError = err instanceof Error ? err.message : String(err);
            await stream.writeSSE({
              event: 'block_error',
              data: JSON.stringify({
                id: item.id,
                error: lastError,
                done: doneCount,
                total
              })
            });
          }
        };

        const concurrency = Math.min(3, tasks.length);
        const workers = Array.from({ length: concurrency }, async () => {
          while (!abortController.signal.aborted) {
            const idx = cursor++;
            if (idx >= tasks.length) break;
            const task = tasks[idx];
            if (task.kind === 'title') {
              try {
                const res = await completeChatWithEndpoints(
                  endpoints,
                  buildTranslateMessages(task.text, lang, true),
                  { signal: abortController.signal, timeoutMs: 25_000, maxTokens: 2048, temperature: 0 }
                );
                if (abortController.signal.aborted) return;
                usedProvider = res.provider;
                usedModel = res.model;
                successCount += 1;
                doneCount += 1;
                translatedTitle = res.text;
                await stream.writeSSE({
                  event: 'title',
                  data: JSON.stringify({ text: res.text, done: doneCount, total })
                });
              } catch (err) {
                if (abortController.signal.aborted) return;
                doneCount += 1;
                lastError = err instanceof Error ? err.message : String(err);
                await stream.writeSSE({
                  event: 'block_error',
                  data: JSON.stringify({
                    id: '__title__',
                    error: lastError,
                    done: doneCount,
                    total
                  })
                });
              }
            } else if (task.items.length === 1) {
              await translateSingleBlock(task.items[0]);
            } else {
              let parsedBatch: string[] | null = null;
              try {
                const res = await completeChatWithEndpoints(
                  endpoints,
                  buildBatchTranslateMessages(task.items, lang),
                  { signal: abortController.signal, timeoutMs: 35_000, maxTokens: 3072, temperature: 0 }
                );
                if (abortController.signal.aborted) return;
                parsedBatch = parseBatchTranslateOutput(res.text, task.items.length);
                if (parsedBatch) {
                  usedProvider = res.provider;
                  usedModel = res.model;
                }
              } catch {
                parsedBatch = null;
              }

              if (parsedBatch) {
                for (let i = 0; i < task.items.length; i++) {
                  const item = task.items[i];
                  const text = parsedBatch[i];
                  successCount += 1;
                  doneCount += 1;
                  translatedBlocks[item.id] = text;
                  await stream.writeSSE({
                    event: 'block',
                    data: JSON.stringify({ id: item.id, text, done: doneCount, total })
                  });
                }
              } else {
                for (const item of task.items) {
                  if (abortController.signal.aborted) return;
                  await translateSingleBlock(item);
                }
              }
            }
          }
        });

        await Promise.all(workers);
        if (abortController.signal.aborted) return;

        if (successCount === 0) {
          await stream.writeSSE({
            event: 'error',
            data: JSON.stringify({ error: lastError || '翻译失败，请检查翻译接口配置' })
          });
          return;
        }

        const createdAt = saveCachedAiResult(db, {
          entryId: id,
          kind: 'translate',
          lang,
          contentHash,
          provider: usedProvider,
          model: usedModel,
          promptVersion: TRANSLATE_PROMPT_VERSION,
          result: { title: translatedTitle, blocks: translatedBlocks }
        });

        const payload: AiTranslationPayload = {
          title: translatedTitle,
          blocks: translatedBlocks,
          provider: usedProvider,
          model: usedModel,
          lang,
          cached: false,
          createdAt
        };
        await stream.writeSSE({ event: 'done', data: JSON.stringify(payload) });
      } catch (err) {
        if (!abortController.signal.aborted) {
          const message = err instanceof Error ? err.message : String(err);
          await stream.writeSSE({ event: 'error', data: JSON.stringify({ error: message }) });
        }
      }
    });
  });
}
