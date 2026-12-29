import { beforeEach, describe, expect, it, vi } from 'vitest';
import { READ_LATER_FEED_URL } from '@rss-reader/shared';
import { parseHTML } from 'linkedom';
import { api, clearEntryCache, getCachedEntry, patchCachedEntry, setCachedEntry } from '../src/api.js';
import { copyText, openExternalUrl, shareOrCopy } from '../src/clipboard.js';
import { parseVideoUrl, transformArticleVideos } from '../src/video.js';
import {
  annotateTranslatableHtml,
  applySingleTranslationToContainer,
  applyTranslationsToContainer,
  prepareArticleHtml
} from '../src/translate.js';
import {
  applyReaderPrefs,
  loadDefaultFilter,
  loadEntryViewMode,
  loadFeedViewMode,
  loadReaderPrefs,
  resolveInitialViewMode,
  saveDefaultFilter,
  saveEntryViewMode,
  saveFeedViewMode,
  saveReaderPrefs
} from '../src/prefs.js';

function installDomShim() {
  const { window, document } = parseHTML('<!doctype html><html><head></head><body></body></html>');
  class WrappedDOMParser {
    parseFromString(markup: string, _type?: string) {
      const wrapped = /<body[\s>]/i.test(markup) ? markup : `<!doctype html><html><body>${markup}</body></html>`;
      return parseHTML(wrapped).document;
    }
  }
  const storage = new Map<string, string>();
  Object.defineProperty(globalThis, 'DOMParser', { value: WrappedDOMParser, configurable: true });
  Object.defineProperty(globalThis, 'document', { value: document, configurable: true });
  Object.defineProperty(globalThis, 'window', { value: window, configurable: true });
  Object.defineProperty(globalThis, 'localStorage', {
    value: {
      getItem: (k: string) => storage.get(k) ?? null,
      setItem: (k: string, v: string) => storage.set(k, String(v)),
      removeItem: (k: string) => storage.delete(k),
      clear: () => storage.clear()
    },
    configurable: true
  });
  return { document, storage };
}

describe('web video detection', () => {
  beforeEach(() => {
    installDomShim();
  });

  it('parses Bilibili, YouTube, Vimeo, and direct video URLs accurately', () => {
    const bv = parseVideoUrl('https://www.bilibili.com/video/BV1Jk1ZzfE2B/?p=2', '测试B站');
    expect(bv?.platform).toBe('bilibili');
    expect(bv?.embedType).toBe('iframe');
    expect(bv?.embedUrl).toBe('https://player.bilibili.com/player.html?bvid=BV1Jk1ZzfE2B&p=2&autoplay=0&isOutside=true');

    const av = parseVideoUrl('https://m.bilibili.com/video/av123456/');
    expect(av?.platform).toBe('bilibili');
    expect(av?.embedUrl).toContain('aid=123456');

    const yt = parseVideoUrl('https://www.youtube.com/watch?v=dQw4w9WgXcQ');
    expect(yt?.platform).toBe('youtube');
    expect(yt?.embedUrl).toBe('https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?rel=0');

    const ytShort = parseVideoUrl('https://youtu.be/dQw4w9WgXcQ');
    expect(ytShort?.embedUrl).toBe('https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?rel=0');

    const vimeo = parseVideoUrl('https://vimeo.com/76979871');
    expect(vimeo?.platform).toBe('vimeo');
    expect(vimeo?.embedUrl).toBe('https://player.vimeo.com/video/76979871');

    const direct = parseVideoUrl('https://cdn.example.com/clip.mp4');
    expect(direct?.embedType).toBe('video');
    expect(direct?.platform).toBe('direct');

    expect(parseVideoUrl('https://example.com/article')).toBeNull();
    expect(parseVideoUrl('javascript:alert(1)')).toBeNull();
  });

  it('transforms iframes, video tags, and standalone or labeled links into deduped facade cards', () => {
    const html = `
      <p><a href="https://www.bilibili.com/video/BV1Jk1ZzfE2B/">https://www.bilibili.com/video/BV1Jk1ZzfE2B/</a></p>
      <p><a href="https://www.bilibili.com/video/BV1Jk1ZzfE2B/">重复链接应去重</a></p>
      <p>推荐观看：<a href="https://www.youtube.com/watch?v=dQw4w9WgXcQ">官方视频</a></p>
      <iframe src="https://player.vimeo.com/video/76979871" title="Vimeo Demo"></iframe>
      <video src="https://cdn.example.com/demo.mp4"></video>
    `;
    const res = transformArticleVideos(html);
    expect(res.videos).toHaveLength(4);
    expect(res.html).toContain('video-inline-player');
    expect(res.html).toContain('player.bilibili.com/player.html');
    expect(res.html).toContain('youtube-nocookie.com/embed/');
    expect(res.html).toContain('<video');
    expect(res.html).toContain('preload="metadata"');
    expect(res.html).not.toContain('video-facade');
    expect(res.html).not.toContain('页内播放');
    expect(res.html).not.toContain('弹窗播');
    expect(res.videos.map((v) => v.platform)).toEqual(['vimeo', 'direct', 'bilibili', 'youtube']);
  });
});

describe('web translation annotation & application', () => {
  beforeEach(() => {
    installDomShim();
  });

  it('annotates translatable blocks, skips symbols/URLs/code/facades, and secures links/images', () => {
    const html = `
      <p>Hello world, this is a real English sentence.</p>
      <p>https://example.com/only-url</p>
      <p>12345 !!!</p>
      <pre><p>code block should be ignored</p></pre>
      <div class="video-inline-player"><p>video player label ignored</p></div>
      <p><a href="https://example.com">External Link</a></p>
      <img src="https://cdn.example.com/1.jpg">
      <img src="https://cdn.example.com/2.jpg">
    `;
    const res = annotateTranslatableHtml(html);
    expect(res.blocks).toHaveLength(2);
    expect(res.blocks[0].id).toBe('b0');
    expect(res.blocks[0].text).toContain('Hello world');
    expect(res.html).toContain('target="_blank"');
    expect(res.html).toContain('rel="noopener noreferrer"');
    expect(res.html).toContain('decoding="async"');
    expect(res.html).toContain('loading="lazy"');
  });

  it('applies original / bilingual / translated modes cleanly', () => {
    const { document } = installDomShim();
    const container = document.createElement('div');
    container.innerHTML = '<p data-tr-id="b0">Hello world</p>';

    applyTranslationsToContainer(container, { b0: '你好世界' }, 'bilingual');
    expect(container.dataset.trMode).toBe('bilingual');
    expect(container.innerHTML).toContain('tr-orig');
    expect(container.innerHTML).toContain('你好世界');

    applyTranslationsToContainer(container, { b0: '你好世界' }, 'translated');
    expect(container.dataset.trMode).toBe('translated');

    applyTranslationsToContainer(container, {}, 'original');
    expect(container.dataset.trMode).toBe('original');
    expect(container.innerHTML).not.toContain('tr-text');
  });
});

describe('web reader prefs', () => {
  it('loads defaults, validates invalid values, persists, and applies CSS variables', () => {
    const { document, storage } = installDomShim();

    expect(loadReaderPrefs()).toEqual({
      theme: 'system',
      fontSize: 16,
      lineHeight: 'normal',
      showThumbnails: true
    });

    storage.set('rss_reader_prefs_v1', JSON.stringify({ theme: 'dark', fontSize: 99, lineHeight: 'relaxed', showThumbnails: false }));
    expect(loadReaderPrefs()).toEqual({
      theme: 'dark',
      fontSize: 16,
      lineHeight: 'relaxed',
      showThumbnails: false
    });

    const prefs = { theme: 'light' as const, fontSize: 18 as const, lineHeight: 'compact' as const, showThumbnails: true };
    saveReaderPrefs(prefs);
    expect(loadReaderPrefs()).toEqual(prefs);

    applyReaderPrefs(prefs);
    expect(document.documentElement.getAttribute('data-theme')).toBe('light');
    expect(document.documentElement.style.getPropertyValue('--reader-font-size')).toBe('18px');
    expect(document.documentElement.style.getPropertyValue('--reader-line-height')).toBe('1.55');
  });

  it('persists per-entry view mode and resolves initial mode with user priority', () => {
    installDomShim();

    expect(loadEntryViewMode(787)).toBeNull();
    saveEntryViewMode(787, 'feed');
    expect(loadEntryViewMode(787)).toBe('feed');

    // Explicit saved mode overrides preferIframe and feedFetchFulltext
    expect(
      resolveInitialViewMode({
        preferIframe: true,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: true,
        savedMode: 'feed'
      })
    ).toBe('feed');

    // Extracted entry defaults to feed unless feed enables fetch_fulltext_on_ingest
    expect(
      resolveInitialViewMode({
        preferIframe: false,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: false,
        savedMode: null
      })
    ).toBe('feed');

    expect(
      resolveInitialViewMode({
        preferIframe: false,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: true,
        savedMode: null
      })
    ).toBe('extracted');

    // preferIframe wins when no user override exists
    expect(
      resolveInitialViewMode({
        preferIframe: true,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: true,
        savedMode: null
      })
    ).toBe('iframe');

    // Saved iframe falls back to feed if entry has no URL
    expect(
      resolveInitialViewMode({
        preferIframe: false,
        hasUrl: false,
        hasExtractedHtml: false,
        feedFetchFulltext: false,
        savedMode: 'iframe'
      })
    ).toBe('feed');
  });

  it('persists per-feed default view mode and respects precedence over feedFetchFulltext/preferIframe', () => {
    installDomShim();

    expect(loadFeedViewMode(12)).toBeNull();
    saveFeedViewMode(12, 'extracted');
    expect(loadFeedViewMode(12)).toBe('extracted');

    // Feed default overrides preferIframe and feedFetchFulltext when no per-entry override exists
    expect(
      resolveInitialViewMode({
        preferIframe: true,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: false,
        savedMode: null,
        feedDefaultMode: loadFeedViewMode(12)
      })
    ).toBe('extracted');

    // Per-entry mode overrides feed default
    expect(
      resolveInitialViewMode({
        preferIframe: false,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: false,
        savedMode: 'feed',
        feedDefaultMode: 'extracted'
      })
    ).toBe('feed');

    // Clearing feed default restores normal fallback
    saveFeedViewMode(12, null);
    expect(loadFeedViewMode(12)).toBeNull();
    expect(
      resolveInitialViewMode({
        preferIframe: true,
        hasUrl: true,
        hasExtractedHtml: true,
        feedFetchFulltext: false,
        savedMode: null,
        feedDefaultMode: loadFeedViewMode(12)
      })
    ).toBe('iframe');
  });

  it('defaults timeline filter to unread and persists user selection', () => {
    const { storage } = installDomShim();

    expect(loadDefaultFilter()).toBe('unread');
    saveDefaultFilter('all');
    expect(loadDefaultFilter()).toBe('all');
    storage.set('rss_reader_default_filter_v1', 'invalid');
    expect(loadDefaultFilter()).toBe('unread');
  });
});

describe('web read-it-later & batch-state api client', () => {
  it('calls save-url and batch-state endpoints with expected payloads', async () => {
    const calls: Array<{ url: string; method: string; body: string }> = [];
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      const method = init?.method ?? 'GET';
      const body = String(init?.body ?? '');
      calls.push({ url, method, body });
      if (url === '/api/entries/save-url') {
        return new Response(
          JSON.stringify({
            created: true,
            feedId: 7,
            entry: { id: 42, feed_id: 7, title: 'Saved', url: 'https://example.com/p', feed_html: '<p>ok</p>' }
          }),
          { status: 201, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(JSON.stringify({ updated: 2, ids: [1, 2] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' }
      });
    });

    try {
      const saved = await api.saveUrl({ url: 'https://example.com/p', title: 'Saved', use_proxy: true, star: true });
      expect(saved.created).toBe(true);
      expect(saved.entry.id).toBe(42);
      expect(calls[0]).toEqual({
        url: '/api/entries/save-url',
        method: 'POST',
        body: JSON.stringify({ url: 'https://example.com/p', title: 'Saved', use_proxy: true, star: true })
      });

      const batch = await api.batchEntryState({ ids: [1, 2], read: true });
      expect(batch.updated).toBe(2);
      expect(calls[1]).toEqual({
        url: '/api/entries/batch-state',
        method: 'POST',
        body: JSON.stringify({ ids: [1, 2], read: true })
      });

      expect(READ_LATER_FEED_URL).toBe('internal://read-later');
    } finally {
      fetchSpy.mockRestore();
    }
  });
});

describe('clipboard, share, and external url helpers', () => {
  const originalNavigatorDesc = Object.getOwnPropertyDescriptor(globalThis, 'navigator');

  function setNavigator(value: Record<string, unknown> | undefined) {
    Object.defineProperty(globalThis, 'navigator', {
      value,
      configurable: true,
      writable: true
    });
  }

  beforeEach(() => {
    installDomShim();
    setNavigator({});
    Object.defineProperty(globalThis, 'navigator', {
      value: {},
      configurable: true,
      writable: true
    });
  });

  function restoreNavigator() {
    if (originalNavigatorDesc) {
      Object.defineProperty(globalThis, 'navigator', originalNavigatorDesc);
    } else {
      Reflect.deleteProperty(globalThis, 'navigator');
    }
  }

  it('copyText uses navigator.clipboard.writeText when available', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    setNavigator({ clipboard: { writeText } });
    try {
      expect(await copyText('https://example.com')).toBe(true);
      expect(writeText).toHaveBeenCalledWith('https://example.com');
      expect(await copyText('')).toBe(false);
    } finally {
      restoreNavigator();
    }
  });

  it('copyText falls back to execCommand when navigator.clipboard is missing and cleans up textarea', async () => {
    const { document } = installDomShim();
    const execCommand = vi.fn().mockReturnValue(true);
    Object.defineProperty(document, 'execCommand', { value: execCommand, configurable: true });
    setNavigator({});
    try {
      expect(await copyText('http://192.168.1.10/post')).toBe(true);
      expect(execCommand).toHaveBeenCalledWith('copy');
      expect(document.body.querySelectorAll('textarea')).toHaveLength(0);
    } finally {
      restoreNavigator();
    }
  });

  it('copyText returns false when clipboard rejects and execCommand also fails', async () => {
    const { document } = installDomShim();
    const writeText = vi.fn().mockRejectedValue(new Error('Permission denied'));
    const execCommand = vi.fn().mockReturnValue(false);
    Object.defineProperty(document, 'execCommand', { value: execCommand, configurable: true });
    setNavigator({ clipboard: { writeText } });
    try {
      expect(await copyText('https://example.com')).toBe(false);
      expect(writeText).toHaveBeenCalledTimes(1);
      expect(execCommand).toHaveBeenCalledWith('copy');
      expect(document.body.querySelectorAll('textarea')).toHaveLength(0);
    } finally {
      restoreNavigator();
    }
  });

  it('shareOrCopy handles shared, cancelled, fallback copy, and total failure', async () => {
    const { document } = installDomShim();
    const execCommand = vi.fn().mockReturnValue(true);
    Object.defineProperty(document, 'execCommand', { value: execCommand, configurable: true });
    const writeText = vi.fn().mockResolvedValue(undefined);
    try {
      // 1) shared
      const shareOk = vi.fn().mockResolvedValue(undefined);
      setNavigator({ share: shareOk, clipboard: { writeText } });
      expect(await shareOrCopy({ title: 'T', url: 'https://a.example' })).toBe('shared');
      expect(writeText).not.toHaveBeenCalled();

      // 2) cancelled (AbortError) -> must NOT fall back to copy
      const abortErr = Object.assign(new Error('cancelled'), { name: 'AbortError' });
      const shareAbort = vi.fn().mockRejectedValue(abortErr);
      setNavigator({ share: shareAbort, clipboard: { writeText } });
      expect(await shareOrCopy({ title: 'T', url: 'https://a.example' })).toBe('cancelled');
      expect(writeText).not.toHaveBeenCalled();

      // 3) non-AbortError -> falls back to copy
      const shareFail = vi.fn().mockRejectedValue(new TypeError('Not supported'));
      setNavigator({ share: shareFail, clipboard: { writeText } });
      expect(await shareOrCopy({ title: 'T', url: 'https://a.example' })).toBe('copied');
      expect(writeText).toHaveBeenCalledWith('https://a.example');

      // 4) no navigator.share -> copy fallback via execCommand
      setNavigator({});
      expect(await shareOrCopy({ title: 'T', url: 'https://a.example' })).toBe('copied');
      expect(execCommand).toHaveBeenCalledWith('copy');

      // 5) total failure
      execCommand.mockReturnValue(false);
      setNavigator({});
      expect(await shareOrCopy({ title: 'T', url: 'https://a.example' })).toBe('failed');
    } finally {
      restoreNavigator();
    }
  });

  it('openExternalUrl clears opener on success and returns false when blocked or empty', () => {
    const fakeWin = { opener: {} as unknown };
    const openSpy = vi.fn().mockReturnValue(fakeWin);
    Object.defineProperty(globalThis.window, 'open', { value: openSpy, configurable: true });

    expect(openExternalUrl('')).toBe(false);
    expect(openSpy).not.toHaveBeenCalled();

    expect(openExternalUrl('https://example.com/article')).toBe(true);
    expect(openSpy).toHaveBeenCalledWith('https://example.com/article', '_blank');
    expect(fakeWin.opener).toBeNull();

    openSpy.mockReturnValue(null);
    expect(openExternalUrl('https://example.com/blocked')).toBe(false);
  });
});

describe('web api abort signal handling', () => {
  it('propagates caller AbortSignal and rejects when already aborted', async () => {
    let seenSignal: AbortSignal | null | undefined;
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      seenSignal = init?.signal;
      return await new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new DOMException('Aborted', 'AbortError'));
        });
      });
    });

    try {
      const ctrl = new AbortController();
      const pending = api.getEntry(99, ctrl.signal);
      ctrl.abort();
      await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
      expect(seenSignal?.aborted).toBe(true);

      const preAborted = new AbortController();
      preAborted.abort(new DOMException('Pre-aborted', 'AbortError'));
      await expect(api.getEntry(100, preAborted.signal)).rejects.toMatchObject({ name: 'AbortError' });
    } finally {
      fetchSpy.mockRestore();
    }
  });
});

describe('single-pass article html prep, incremental translation, and entry LRU cache', () => {
  it('prepares videos, external links, lazy images, and translatable blocks in one pass', () => {
    const { document } = installDomShim();
    const raw =
      '<p>Hello world article paragraph.</p>' +
      '<p><a href="https://www.bilibili.com/video/BV1xx411c7mD">BV1xx411c7mD</a></p>' +
      '<img src="https://img.example/1.jpg"><img src="https://img.example/2.jpg">';

    const res = prepareArticleHtml(raw);
    expect(res.html).toContain('player.bilibili.com');
    expect(res.html).toContain('decoding="async"');
    expect(res.html).toContain('loading="lazy"');
    expect(res.blocks).toHaveLength(1);
    expect(res.blocks[0].id).toBe('b0');

    const container = document.createElement('div');
    container.innerHTML = res.html;
    applySingleTranslationToContainer(container, 'b0', '你好世界文章段落。', 'bilingual');
    expect(container.dataset.trMode).toBe('bilingual');
    expect(container.querySelector('[data-tr-id="b0"] .tr-text')?.textContent).toBe('你好世界文章段落。');
  });

  it('evicts oldest entry from LRU cache beyond 20 items and patches fields cleanly', () => {
    clearEntryCache();
    for (let i = 1; i <= 21; i++) {
      setCachedEntry({
        id: i,
        feed_id: 1,
        feed_title: 'Test',
        feed_site_url: 'https://t.example/',
        url: `https://t.example/${i}`,
        title: `T${i}`,
        author: null,
        snippet: '',
        published_at: i,
        fetched_at: i,
        updated_at: i,
        read: false,
        starred: false,
        rule_state: 'normal',
        labels: [],
        rule_hits: [],
        prefer_iframe: false,
        skip_ai: false,
        auto_summary: false,
        auto_translate: false,
        has_video: false,
        thumbnail_url: null,
        thumbnail_proxy_url: null,
        thumbnail_host: null,
        extraction_status: 'none',
        feed_html: '<p>hi</p>',
        extracted_html: null,
        plain_text: 'hi',
        extraction_error: null
      });
    }
    expect(getCachedEntry(1)).toBeNull();
    expect(getCachedEntry(2)?.title).toBe('T2');
    patchCachedEntry(2, { read: true, starred: true });
    expect(getCachedEntry(2)?.read).toBe(true);
    expect(getCachedEntry(2)?.starred).toBe(true);
    clearEntryCache();
  });
});
