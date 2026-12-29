import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Worker } from 'node:worker_threads';
import type { AppConfig } from './config.js';
import { syncEntryFts, syncEntryMediaMeta, type RssDatabase } from './db.js';
import { decodeBufferWithCharset } from './feed-parser.js';
import { fetchWithTransport, formatFetchError } from './net.js';
import { applyRulesToEntry, loadEnabledRules } from './rules.js';
import { runExtraction, type ExtractResult, type ExtractTask } from './extract-worker.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const compiledWorkerPath = path.join(__dirname, 'extract-worker.js');
const WORKER_TIMEOUT_MS = 8_000;
const FETCH_TIMEOUT_MS = 10_000;
const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

function runInWorkerOrInline(task: ExtractTask): Promise<ExtractResult> {
  // Use worker_threads in compiled production builds so extraction never blocks the API event loop
  if (fs.existsSync(compiledWorkerPath)) {
    return new Promise((resolve, reject) => {
      const worker = new Worker(compiledWorkerPath);
      const timer = setTimeout(() => {
        void worker.terminate();
        reject(new Error('Extraction worker timed out'));
      }, WORKER_TIMEOUT_MS);

      worker.once('message', (msg: { ok: boolean; result?: ExtractResult; error?: string }) => {
        clearTimeout(timer);
        void worker.terminate();
        if (msg.ok && msg.result) resolve(msg.result);
        else reject(new Error(msg.error || 'Worker extraction failed'));
      });

      worker.once('error', (err) => {
        clearTimeout(timer);
        void worker.terminate();
        reject(err);
      });

      worker.postMessage(task);
    });
  }

  // Fallback for tsx dev / vitest running straight from .ts source
  return runExtraction(task);
}

export async function sanitizeFeedHtml(rawHtml: string, baseUrl: string): Promise<{ html: string; plainText: string }> {
  const res = await runInWorkerOrInline({ html: rawHtml, url: baseUrl, mode: 'sanitize' });
  return { html: res.html, plainText: res.plainText };
}

export type ExtractPageResult =
  | {
      ok: true;
      html: string;
      plainText: string;
      title?: string;
      author?: string | null;
      method: string;
    }
  | {
      ok: false;
      error: string;
    };

export async function extractPageFromUrl(
  url: string,
  config: AppConfig,
  useProxy: boolean
): Promise<ExtractPageResult> {
  try {
    const res = await fetchWithTransport(url, {
      headers: {
        'User-Agent': BROWSER_UA,
        Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
      },
      timeoutMs: FETCH_TIMEOUT_MS,
      useProxy,
      config
    });

    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }

    const contentType = res.headers.get('content-type');
    const buf = Buffer.from(await res.arrayBuffer());
    const html = decodeBufferWithCharset(buf, contentType);
    const extracted = await runInWorkerOrInline({ html, url, mode: 'extract' });

    if (!extracted.html || (extracted.plainText.length < 20 && !/<(?:iframe|video|img)\b/i.test(extracted.html))) {
      throw new Error('未能提取到有效正文');
    }

    return {
      ok: true,
      html: extracted.html,
      plainText: extracted.plainText,
      title: extracted.title,
      author: extracted.author ?? null,
      method: extracted.method
    };
  } catch (err) {
    return { ok: false, error: formatFetchError(err) };
  }
}

export async function extractFullArticle(
  db: RssDatabase,
  config: AppConfig,
  entryId: number
): Promise<{ status: 'ok' | 'failed'; method: string; error?: string }> {
  const row = db.prepare(`
    SELECT e.id, e.url, e.title, f.use_proxy
    FROM entries e
    INNER JOIN feeds f ON f.id = e.feed_id
    WHERE e.id = ?
  `).get(entryId) as { id: number; url: string; title: string; use_proxy: number } | undefined;

  if (!row) {
    return { status: 'failed', method: 'none', error: 'Entry not found' };
  }

  const now = Date.now();
  try {
    const res = await fetchWithTransport(row.url, {
      headers: {
        'User-Agent': BROWSER_UA,
        Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8'
      },
      timeoutMs: FETCH_TIMEOUT_MS,
      useProxy: row.use_proxy === 1,
      config
    });

    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }

    const contentType = res.headers.get('content-type');
    const buf = Buffer.from(await res.arrayBuffer());
    const html = decodeBufferWithCharset(buf, contentType);
    const extracted = await runInWorkerOrInline({ html, url: row.url, mode: 'extract' });

    if (!extracted.html || (extracted.plainText.length < 20 && !/<(?:iframe|video|img)\b/i.test(extracted.html))) {
      throw new Error('未能提取到有效正文');
    }

    db.prepare(`
      INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, extraction_error, updated_at)
      VALUES (?, '', ?, ?, 'ok', NULL, ?)
      ON CONFLICT(entry_id) DO UPDATE SET
        extracted_html = excluded.extracted_html,
        plain_text = CASE WHEN length(excluded.plain_text) > length(contents.plain_text) THEN excluded.plain_text ELSE contents.plain_text END,
        extraction_status = 'ok',
        extraction_error = NULL,
        updated_at = excluded.updated_at
    `).run(row.id, extracted.html, extracted.plainText, now);

    syncEntryFts(db, row.id, row.title, extracted.plainText);
    syncEntryMediaMeta(db, row.id);
    // Re-evaluate rules now that full plain_text is available
    applyRulesToEntry(db, row.id, loadEnabledRules(db), { applySideEffects: true });
    return { status: 'ok', method: extracted.method };
  } catch (err) {
    const message = formatFetchError(err);
    db.prepare(`
      INSERT INTO contents (entry_id, feed_html, extracted_html, plain_text, extraction_status, extraction_error, updated_at)
      VALUES (?, '', NULL, '', 'failed', ?, ?)
      ON CONFLICT(entry_id) DO UPDATE SET
        extraction_status = 'failed',
        extraction_error = excluded.extraction_error,
        updated_at = excluded.updated_at
    `).run(row.id, message.slice(0, 300), now);
    db.prepare("UPDATE entries SET extraction_status = 'failed' WHERE id = ?").run(row.id);
    return { status: 'failed', method: 'none', error: message };
  }
}
