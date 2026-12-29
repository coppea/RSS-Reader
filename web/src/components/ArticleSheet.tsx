import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import type {
  AiSummaryPayload,
  AiTranslateDisplay,
  AiTranslateMode,
  AiTranslationPayload,
  EntryDetail,
  Feed
} from '@rss-reader/shared';
import { api, formatRelativeTime, streamPostSse } from '../api';
import {
  loadEntryViewMode,
  resolveInitialViewMode,
  saveEntryViewMode,
  type ReaderFontSize,
  type ReaderLineHeight,
  type ReaderPrefs,
  type ReaderTheme
} from '../prefs';
import { annotateTranslatableHtml, applyTranslationsToContainer } from '../translate';
import { transformArticleVideos } from '../video';
import {
  IconBack,
  IconChevronLeft,
  IconChevronRight,
  IconSparkles,
  IconStar,
  IconType,
  IconX
} from './Icons';

interface ArticleNavTarget {
  id: number;
  title: string;
}

interface ArticleSheetProps {
  entryId: number | null;
  open: boolean;
  feeds?: Feed[];
  defaultTranslateDisplay?: AiTranslateDisplay;
  prefs: ReaderPrefs;
  onChangePrefs: (patch: Partial<ReaderPrefs>) => void;
  prevEntry: ArticleNavTarget | null;
  nextEntry: ArticleNavTarget | null;
  onNavigateEntry: (id: number) => void;
  onBack: () => void;
  onOpenAiSettings?: () => void;
  onStateChange: (id: number, patch: { read?: boolean; starred?: boolean }) => void;
  onToast: (msg: string) => void;
}

type ReaderViewMode = 'feed' | 'extracted' | 'iframe';

function renderInlineBold(text: string): ReactNode[] {
  const parts = text.split(/(\*\*[^*]+\*\*)/g);
  return parts.map((part, idx) => {
    if (part.startsWith('**') && part.endsWith('**') && part.length > 4) {
      return <strong key={idx}>{part.slice(2, -2)}</strong>;
    }
    return <span key={idx}>{part}</span>;
  });
}

function SummaryMarkdown({ text }: { text: string }) {
  const lines = text.split(/\r?\n/);
  const nodes: ReactNode[] = [];
  let bullets: string[] = [];

  function flushBullets(keyBase: string) {
    if (bullets.length === 0) return;
    nodes.push(
      <ul key={keyBase} className="ai-summary-list">
        {bullets.map((b, i) => (
          <li key={i}>{renderInlineBold(b)}</li>
        ))}
      </ul>
    );
    bullets = [];
  }

  lines.forEach((rawLine, idx) => {
    const line = rawLine.trim();
    if (!line) {
      flushBullets(`b-${idx}`);
      return;
    }
    const bulletMatch = line.match(/^[-*•]\s+(.+)/);
    if (bulletMatch) {
      bullets.push(bulletMatch[1]);
      return;
    }
    flushBullets(`b-${idx}`);
    if (line.startsWith('#')) {
      const headingText = line.replace(/^#{1,6}\s*/, '');
      nodes.push(
        <p key={`h-${idx}`} className="ai-summary-heading">
          {renderInlineBold(headingText)}
        </p>
      );
    } else {
      nodes.push(
        <p key={`p-${idx}`} className="ai-summary-para">
          {renderInlineBold(line)}
        </p>
      );
    }
  });
  flushBullets('b-end');

  return <div className="ai-summary-body">{nodes}</div>;
}

export function ArticleSheet({
  entryId,
  open,
  feeds = [],
  defaultTranslateDisplay = 'bilingual',
  prefs,
  onChangePrefs,
  prevEntry,
  nextEntry,
  onNavigateEntry,
  onBack,
  onOpenAiSettings,
  onStateChange,
  onToast
}: ArticleSheetProps) {
  const [detail, setDetail] = useState<EntryDetail | null>(null);
  const [loading, setLoading] = useState(false);
  const [extracting, setExtracting] = useState(false);
  const [viewMode, setViewMode] = useState<ReaderViewMode>('feed');
  const [lightbox, setLightbox] = useState<{
    images: Array<{ src: string; alt: string }>;
    index: number;
    zoomed: boolean;
  } | null>(null);
  const [aiSheetOpen, setAiSheetOpen] = useState(false);
  const [prefsSheetOpen, setPrefsSheetOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // M3: AI Summary state
  const [summary, setSummary] = useState<AiSummaryPayload | null>(null);
  const [summaryStreaming, setSummaryStreaming] = useState(false);
  const [summaryText, setSummaryText] = useState('');
  const [summaryCollapsed, setSummaryCollapsed] = useState(false);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const summaryAbortRef = useRef<AbortController | null>(null);

  // M3: Bilingual Translation state
  const [trMode, setTrMode] = useState<AiTranslateMode>('original');
  const [trTitle, setTrTitle] = useState<string | null>(null);
  const [trBlocks, setTrBlocks] = useState<Record<string, string>>({});
  const [trMeta, setTrMeta] = useState<{ provider: string; model: string; cached: boolean } | null>(null);
  const [trLoading, setTrLoading] = useState(false);
  const [trProgress, setTrProgress] = useState<{ done: number; total: number } | null>(null);
  const trAbortRef = useRef<AbortController | null>(null);
  const autoTriggeredRef = useRef<string>('');

  const contentRef = useRef<HTMLDivElement | null>(null);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const headerRef = useRef<HTMLElement | null>(null);
  const bottomPillsRef = useRef<HTMLDivElement | null>(null);
  const progressBarRef = useRef<HTMLDivElement | null>(null);
  const headerHiddenRef = useRef(false);
  const atTopRef = useRef(true);
  const scrollRafRef = useRef<number | null>(null);
  const lastScrollTopRef = useRef(0);
  const deltaAccumRef = useRef(0);
  const reportedHostsRef = useRef<Set<string>>(new Set());

  const abortAiRequests = useCallback(() => {
    if (summaryAbortRef.current) {
      summaryAbortRef.current.abort();
      summaryAbortRef.current = null;
    }
    if (trAbortRef.current) {
      trAbortRef.current.abort();
      trAbortRef.current = null;
    }
    setSummaryStreaming(false);
    setTrLoading(false);
    setTrProgress(null);
  }, []);

  // Reset AI state when entry or view mode changes or sheet closes
  useEffect(() => {
    abortAiRequests();
    setSummary(null);
    setSummaryText('');
    setSummaryCollapsed(false);
    setSummaryError(null);
    setTrMode('original');
    setTrTitle(null);
    setTrBlocks({});
    setTrMeta(null);
    setLightbox(null);
    setAiSheetOpen(false);
    setPrefsSheetOpen(false);
    autoTriggeredRef.current = '';
  }, [entryId, open, viewMode, abortAiRequests]);

  useEffect(() => {
    return () => abortAiRequests();
  }, [abortAiRequests]);

  // Reset scroll/header state via refs & direct DOM ops (zero React re-renders during scroll)
  useEffect(() => {
    if (scrollRafRef.current !== null) {
      cancelAnimationFrame(scrollRafRef.current);
      scrollRafRef.current = null;
    }
    headerHiddenRef.current = false;
    atTopRef.current = true;
    lastScrollTopRef.current = 0;
    deltaAccumRef.current = 0;
    headerRef.current?.classList.remove('is-hidden');
    headerRef.current?.classList.add('is-at-top');
    bottomPillsRef.current?.classList.remove('is-hidden');
    if (progressBarRef.current) {
      progressBarRef.current.style.transform = 'scaleX(0)';
    }
    if (scrollRef.current) scrollRef.current.scrollTop = 0;
  }, [entryId, open, viewMode]);

  // Track scroll progress (GPU scaleX) and auto-hide/show floating header without re-rendering React
  useEffect(() => {
    const isFloatingMode = viewMode !== 'iframe';
    if (!open || !isFloatingMode) return;
    const el = scrollRef.current;
    if (!el) return;

    function applyScrollFrame() {
      scrollRafRef.current = null;
      const target = scrollRef.current;
      if (!target) return;
      const st = Math.max(0, target.scrollTop);
      const maxScroll = target.scrollHeight - target.clientHeight;
      const ratio = maxScroll > 0 ? Math.min(1, Math.max(0, st / maxScroll)) : 0;

      if (progressBarRef.current) {
        progressBarRef.current.style.transform = `scaleX(${ratio})`;
      }

      const nextAtTop = st < 16;
      if (nextAtTop !== atTopRef.current) {
        atTopRef.current = nextAtTop;
        headerRef.current?.classList.toggle('is-at-top', nextAtTop);
      }

      const setHidden = (nextHidden: boolean) => {
        if (nextHidden !== headerHiddenRef.current) {
          headerHiddenRef.current = nextHidden;
          headerRef.current?.classList.toggle('is-hidden', nextHidden);
          bottomPillsRef.current?.classList.toggle('is-hidden', nextHidden);
        }
      };

      if (maxScroll <= 0) {
        setHidden(false);
        lastScrollTopRef.current = st;
        deltaAccumRef.current = 0;
        return;
      }

      const delta = st - lastScrollTopRef.current;
      lastScrollTopRef.current = st;
      if (Math.abs(delta) < 1) return;

      if (
        (delta > 0 && deltaAccumRef.current < 0) ||
        (delta < 0 && deltaAccumRef.current > 0)
      ) {
        deltaAccumRef.current = 0;
      }
      deltaAccumRef.current += delta;

      if (st < 48) {
        setHidden(false);
        deltaAccumRef.current = 0;
      } else if (deltaAccumRef.current >= 24) {
        setHidden(true);
        deltaAccumRef.current = 0;
      } else if (deltaAccumRef.current <= -16) {
        setHidden(false);
        deltaAccumRef.current = 0;
      }
    }

    function handleScroll() {
      if (scrollRafRef.current !== null) return;
      scrollRafRef.current = requestAnimationFrame(applyScrollFrame);
    }

    el.addEventListener('scroll', handleScroll, { passive: true });
    return () => {
      el.removeEventListener('scroll', handleScroll);
      if (scrollRafRef.current !== null) {
        cancelAnimationFrame(scrollRafRef.current);
        scrollRafRef.current = null;
      }
    };
  }, [open, viewMode, loading, Boolean(detail)]);

  useEffect(() => {
    if (!open || !entryId) return;
    let cancelled = false;
    setLoading(true);
    setError(null);
    setDetail(null);
    if (scrollRef.current) scrollRef.current.scrollTop = 0;

    api.getEntry(entryId)
      .then((data) => {
        if (cancelled) return;
        setDetail(data);
        const feedCfg = feeds.find((f) => f.id === data.feed_id);
        setViewMode(
          resolveInitialViewMode({
            preferIframe: Boolean(data.prefer_iframe),
            hasUrl: Boolean(data.url),
            hasExtractedHtml: Boolean(data.extracted_html),
            feedFetchFulltext: Boolean(feedCfg?.fetch_fulltext_on_ingest),
            savedMode: loadEntryViewMode(data.id)
          })
        );
        if (!data.read) {
          void api.updateEntryState(data.id, { read: true }).then(() => {
            onStateChange(data.id, { read: true });
          }).catch(() => undefined);
        }
      })
      .catch((err) => {
        if (!cancelled) setError(err instanceof Error ? err.message : '加载失败');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    return () => {
      cancelled = true;
    };
  }, [entryId, open]);

  // Attach image error listener: direct-first fallback to signed /img proxy + auto-learn host
  useEffect(() => {
    const container = contentRef.current;
    if (!container || viewMode === 'iframe') return;

    function handleImgError(e: Event) {
      const target = e.target;
      if (!(target instanceof HTMLImageElement)) return;
      if (target.dataset.retriedProxy === '1') return;
      const proxySrc = target.dataset.proxySrc;
      const host = target.dataset.imgHost;
      if (proxySrc) {
        target.dataset.retriedProxy = '1';
        target.src = proxySrc;
        if (host && !reportedHostsRef.current.has(host)) {
          reportedHostsRef.current.add(host);
          void api.reportImgHost(host);
        }
      }
    }

    container.addEventListener('error', handleImgError, true);
    return () => container.removeEventListener('error', handleImgError, true);
  }, [detail, viewMode]);

  const activeHtml = detail
    ? viewMode === 'extracted' && detail.extracted_html
      ? detail.extracted_html
      : detail.feed_html
    : '';

  const { html: videoHtml } = useMemo(
    () => (viewMode === 'iframe' ? { html: '', videos: [] } : transformArticleVideos(activeHtml)),
    [activeHtml, viewMode]
  );

  const { html: renderedHtml, blocks: translatableBlocks } = useMemo(
    () => (viewMode === 'iframe' ? { html: '', blocks: [] } : annotateTranslatableHtml(videoHtml)),
    [videoHtml, viewMode]
  );

  const sourceMode: 'feed' | 'extracted' = viewMode === 'extracted' && detail?.extracted_html ? 'extracted' : 'feed';

  const runSummary = useCallback(
    async (force: boolean) => {
      if (!detail || viewMode === 'iframe') return;
      if (summaryAbortRef.current) summaryAbortRef.current.abort();
      const ctrl = new AbortController();
      summaryAbortRef.current = ctrl;

      setSummaryCollapsed(false);
      setSummaryError(null);
      setSummaryStreaming(true);
      if (force) setSummaryText('');

      let acc = '';
      try {
        await streamPostSse(
          `/api/entries/${detail.id}/ai/summary`,
          { sourceMode, force },
          (event, raw) => {
            if (ctrl.signal.aborted) return;
            if (event === 'delta') {
              const d = raw as { text?: string };
              if (d?.text) {
                acc += d.text;
                setSummaryText(acc);
              }
            } else if (event === 'done') {
              const payload = raw as AiSummaryPayload;
              setSummary(payload);
              setSummaryText(payload.markdown);
            } else if (event === 'error') {
              const errData = raw as { error?: string };
              setSummaryError(errData?.error || 'AI 摘要生成失败');
            }
          },
          ctrl.signal
        );
      } catch (err) {
        if (!ctrl.signal.aborted) {
          setSummaryError(err instanceof Error ? err.message : 'AI 摘要请求失败');
        }
      } finally {
        if (summaryAbortRef.current === ctrl) {
          summaryAbortRef.current = null;
          setSummaryStreaming(false);
        }
      }
    },
    [detail, viewMode, sourceMode]
  );

  const runTranslate = useCallback(
    async (force: boolean) => {
      if (!detail || viewMode === 'iframe') return;
      if (translatableBlocks.length === 0 && !detail.title.trim()) {
        onToast('没有可翻译的文本段落');
        return;
      }

      if (trAbortRef.current) trAbortRef.current.abort();
      const ctrl = new AbortController();
      trAbortRef.current = ctrl;

      setTrLoading(true);
      setTrProgress(null);
      if (force) {
        setTrTitle(null);
        setTrBlocks({});
      }
      setTrMode(defaultTranslateDisplay);

      let localBlocks: Record<string, string> = force ? {} : { ...trBlocks };
      try {
        await streamPostSse(
          `/api/entries/${detail.id}/ai/translate`,
          {
            sourceMode,
            force,
            title: detail.title,
            blocks: translatableBlocks
          },
          (event, raw) => {
            if (ctrl.signal.aborted) return;
            if (event === 'start') {
              const s = raw as { total: number; provider?: string; model?: string };
              setTrProgress({ done: 0, total: s.total });
              if (s.provider && s.model) {
                setTrMeta({ provider: s.provider, model: s.model, cached: false });
              }
            } else if (event === 'title') {
              const t = raw as { text: string; done: number; total: number };
              setTrTitle(t.text);
              setTrProgress({ done: t.done, total: t.total });
            } else if (event === 'block') {
              const b = raw as { id: string; text: string; done: number; total: number };
              localBlocks = { ...localBlocks, [b.id]: b.text };
              setTrBlocks(localBlocks);
              setTrProgress({ done: b.done, total: b.total });
            } else if (event === 'block_error') {
              const b = raw as { done: number; total: number };
              setTrProgress({ done: b.done, total: b.total });
            } else if (event === 'done') {
              const payload = raw as AiTranslationPayload;
              if (payload.skippedSameLang) {
                setTrMode('original');
                onToast('检测到已是目标语言，已跳过（如需重译请点↻）');
              } else {
                setTrTitle(payload.title);
                setTrBlocks(payload.blocks);
                setTrMeta({
                  provider: payload.provider,
                  model: payload.model,
                  cached: payload.cached
                });
                if (payload.cached) onToast('已加载缓存译文');
              }
            } else if (event === 'error') {
              const errData = raw as { error?: string };
              onToast(`翻译失败：${errData?.error || '未知错误'}`);
              if (Object.keys(localBlocks).length === 0) setTrMode('original');
            }
          },
          ctrl.signal
        );
      } catch (err) {
        if (!ctrl.signal.aborted) {
          onToast(err instanceof Error ? err.message : '翻译请求失败');
          if (Object.keys(localBlocks).length === 0) setTrMode('original');
        }
      } finally {
        if (trAbortRef.current === ctrl) {
          trAbortRef.current = null;
          setTrLoading(false);
          setTrProgress(null);
        }
      }
    },
    [detail, viewMode, sourceMode, translatableBlocks, defaultTranslateDisplay, onToast, trBlocks]
  );

  // Load cached AI summary & translation when opening an article (and lazy-run rule actions)
  useEffect(() => {
    if (!open || !detail || loading || viewMode === 'iframe') return;
    const key = `${detail.id}:${sourceMode}`;
    if (autoTriggeredRef.current === key) return;
    autoTriggeredRef.current = key;

    let cancelled = false;
    api.getEntryAiCache(detail.id, sourceMode)
      .then((cache) => {
        if (cancelled) return;
        if (cache.summary) {
          setSummary(cache.summary);
          setSummaryText(cache.summary.markdown);
        }
        if (cache.translation) {
          setTrTitle(cache.translation.title);
          setTrBlocks(cache.translation.blocks);
          setTrMeta({
            provider: cache.translation.provider,
            model: cache.translation.model,
            cached: true
          });
          if (detail.auto_translate && !detail.skip_ai) {
            setTrMode(defaultTranslateDisplay);
          }
        }
        if (!detail.skip_ai) {
          if (detail.auto_summary && !cache.summary) {
            void runSummary(false);
          }
          if (detail.auto_translate && !cache.translation) {
            void runTranslate(false);
          }
        }
      })
      .catch(() => undefined);

    return () => {
      cancelled = true;
    };
  }, [open, detail, loading, viewMode, sourceMode, defaultTranslateDisplay, runSummary, runTranslate]);

  // Apply bilingual / translated DOM overlay whenever HTML, translation blocks, or mode changes
  useEffect(() => {
    if (viewMode === 'iframe') return;
    applyTranslationsToContainer(contentRef.current, trBlocks, trMode);
  }, [renderedHtml, trBlocks, trMode, viewMode]);

  async function handleSelectExtracted() {
    if (!detail || extracting) return;
    if (detail.extracted_html) {
      saveEntryViewMode(detail.id, 'extracted');
      setViewMode('extracted');
      return;
    }
    setExtracting(true);
    try {
      const res = await api.extractEntry(detail.id);
      if (res.status === 'ok' && res.extracted_html) {
        setDetail((prev) =>
          prev
            ? {
                ...prev,
                extracted_html: res.extracted_html,
                plain_text: res.plain_text,
                extraction_status: 'ok',
                extraction_error: null
              }
            : prev
        );
        saveEntryViewMode(detail.id, 'extracted');
        setViewMode('extracted');
        onToast(`全文抽取成功（${res.method}）`);
      } else {
        setDetail((prev) =>
          prev ? { ...prev, extraction_status: 'failed', extraction_error: res.error } : prev
        );
        onToast(`抽取失败，已保留 Feed 原文${res.error ? `：${res.error}` : ''}`);
      }
    } catch (err) {
      onToast(err instanceof Error ? err.message : '抽取请求失败');
    } finally {
      setExtracting(false);
    }
  }

  async function handleForceExtract() {
    if (!detail || extracting) return;
    setPrefsSheetOpen(false);
    setExtracting(true);
    try {
      const res = await api.extractEntry(detail.id);
      if (res.status === 'ok' && res.extracted_html) {
        setDetail((prev) =>
          prev
            ? {
                ...prev,
                extracted_html: res.extracted_html,
                plain_text: res.plain_text,
                extraction_status: 'ok',
                extraction_error: null
              }
            : prev
        );
        saveEntryViewMode(detail.id, 'extracted');
        setViewMode('extracted');
        onToast('已更新全文');
      } else {
        setDetail((prev) =>
          prev ? { ...prev, extraction_status: 'failed', extraction_error: res.error } : prev
        );
        onToast(`抽取失败${res.error ? `：${res.error}` : ''}`);
      }
    } catch (err) {
      onToast(err instanceof Error ? err.message : '抽取请求失败');
    } finally {
      setExtracting(false);
    }
  }

  async function handleCopyUrl() {
    if (!detail?.url) return;
    try {
      if (navigator.clipboard) {
        await navigator.clipboard.writeText(detail.url);
        onToast('已复制原文链接');
      }
    } catch {
      onToast('复制失败');
    }
  }

  async function handleToggleStar() {
    if (!detail) return;
    const next = !detail.starred;
    setDetail({ ...detail, starred: next });
    onStateChange(detail.id, { starred: next });
    try {
      await api.updateEntryState(detail.id, { starred: next });
      onToast(next ? '已加星标' : '已取消星标');
    } catch {
      setDetail({ ...detail, starred: !next });
      onStateChange(detail.id, { starred: !next });
      onToast('操作失败');
    }
  }

  async function handleToggleRead() {
    if (!detail) return;
    const next = !detail.read;
    setDetail({ ...detail, read: next });
    onStateChange(detail.id, { read: next });
    try {
      await api.updateEntryState(detail.id, { read: next });
      onToast(next ? '已标为已读' : '已标为未读');
    } catch {
      setDetail({ ...detail, read: !next });
      onStateChange(detail.id, { read: !next });
      onToast('操作失败');
    }
  }

  async function handleShare() {
    if (!detail) return;
    if (navigator.share) {
      try {
        await navigator.share({ title: detail.title, url: detail.url });
      } catch {
        // cancelled
      }
    } else if (navigator.clipboard) {
      await navigator.clipboard.writeText(detail.url);
      onToast('已复制文章链接');
    }
  }

  // Delegated click handler for fullscreen image lightbox
  useEffect(() => {
    const container = contentRef.current;
    if (!container || viewMode === 'iframe') return;

    function handleClick(e: MouseEvent) {
      const target = e.target as HTMLElement | null;
      if (!target) return;

      // Fullscreen image lightbox (preserve external non-image links)
      const imgEl = target.closest('img') as HTMLImageElement | null;
      if (imgEl && !imgEl.closest('.video-inline-player')) {
        const parentLink = imgEl.closest('a') as HTMLAnchorElement | null;
        if (parentLink) {
          const href = parentLink.href || '';
          const isImgLink = /\.(jpe?g|png|webp|gif|avif)(\?|$)/i.test(href) || href === imgEl.currentSrc || href === imgEl.src;
          if (!isImgLink) return;
          e.preventDefault();
        }
        const allImgs = Array.from(container!.querySelectorAll('img')).filter(
          (im) => !im.closest('.video-inline-player') && (im.currentSrc || im.src)
        );
        const images = allImgs.map((im) => ({ src: im.currentSrc || im.src, alt: im.alt || '' }));
        const index = Math.max(0, allImgs.indexOf(imgEl));
        if (images.length > 0) {
          setLightbox({ images, index, zoomed: false });
        }
        return;
      }
    }

    container.addEventListener('click', handleClick);
    return () => container.removeEventListener('click', handleClick);
  }, [viewMode]);

  useEffect(() => {
    if (!lightbox) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        setLightbox(null);
      } else if (e.key === 'ArrowLeft') {
        setLightbox((prev) =>
          prev && prev.images.length > 1
            ? { ...prev, index: (prev.index - 1 + prev.images.length) % prev.images.length, zoomed: false }
            : prev
        );
      } else if (e.key === 'ArrowRight') {
        setLightbox((prev) =>
          prev && prev.images.length > 1
            ? { ...prev, index: (prev.index + 1) % prev.images.length, zoomed: false }
            : prev
        );
      }
    }
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [lightbox]);

  const hasTranslation = Boolean(trTitle) || Object.keys(trBlocks).length > 0;
  const isFloatingHeader = viewMode !== 'iframe';
  const aiActive = Boolean(summaryText) || trLoading || trMode !== 'original';
  const canWebShare = typeof navigator !== 'undefined' && typeof navigator.share === 'function';

  return (
    <aside className={`sheet article-sheet-shell ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="文章详情">
      <header
        ref={headerRef}
        className={`sheet-header article-sheet-header${isFloatingHeader ? ' is-floating is-at-top' : ''}`}
      >
        <button type="button" className="icon-btn header-back-btn" onClick={onBack}>
          <IconBack size={16} />
          <span>返回</span>
        </button>

        <div className="view-switch" role="tablist" aria-label="阅读视图切换">
          <button
            type="button"
            className={`view-switch-btn ${viewMode === 'feed' ? 'active' : ''}`}
            disabled={!detail}
            onClick={() => {
              if (detail) saveEntryViewMode(detail.id, 'feed');
              setViewMode('feed');
            }}
          >
            Feed
          </button>
          <button
            type="button"
            className={`view-switch-btn ${viewMode === 'extracted' ? 'active' : ''}`}
            disabled={!detail || extracting}
            onClick={() => void handleSelectExtracted()}
          >
            {extracting ? '抽取中' : '全文'}
          </button>
          <button
            type="button"
            className={`view-switch-btn ${viewMode === 'iframe' ? 'active' : ''}`}
            disabled={!detail}
            onClick={() => {
              if (detail) saveEntryViewMode(detail.id, 'iframe');
              setViewMode('iframe');
            }}
          >
            原页
          </button>
        </div>

        <div className="article-bar-group">
          <button
            type="button"
            className={`article-bar-group-btn ${aiActive ? 'is-purple' : ''}`}
            disabled={!detail}
            aria-label="AI 总结与翻译"
            title="AI 总结与翻译"
            onClick={() => setAiSheetOpen(true)}
          >
            <IconSparkles size={17} />
          </button>
          <button
            type="button"
            className={`article-bar-group-btn ${detail?.starred ? 'is-amber' : ''}`}
            onClick={() => void handleToggleStar()}
            disabled={!detail}
            aria-pressed={detail?.starred}
            aria-label={detail?.starred ? '取消星标' : '星标'}
            title={detail?.starred ? '取消星标' : '星标'}
          >
            <IconStar size={17} fill={detail?.starred ? 'currentColor' : 'none'} />
          </button>
          <button
            type="button"
            className="article-bar-group-btn"
            disabled={!detail}
            aria-label="排版与操作"
            title="排版与操作"
            onClick={() => setPrefsSheetOpen(true)}
          >
            <IconType size={17} />
          </button>
        </div>
      </header>

      {isFloatingHeader && detail && !loading && (
        <div className="reading-progress-track" aria-hidden="true">
          <div ref={progressBarRef} className="reading-progress-bar" />
        </div>
      )}

      {viewMode === 'iframe' && detail && !loading ? (
        <div className="iframe-container">
          <div className="iframe-tip-bar">
            <span>内嵌原页 · 若显示空白或拒绝连接，请点右侧浏览器打开</span>
            <a href={detail.url} target="_blank" rel="noopener noreferrer" className="btn btn-xs btn-accent">
              浏览器打开
            </a>
          </div>
          <iframe
            key={detail.url}
            src={detail.url}
            title={detail.title}
            className="article-iframe"
            referrerPolicy="no-referrer"
            allow="fullscreen"
          />
        </div>
      ) : (
        <div ref={scrollRef} className="sheet-body article-sheet-body">
          {loading && <div className="state-box">加载中…</div>}
          {error && <div className="state-box error">{error}</div>}
          {detail && !loading && (
            <article className="reader-article">
              <div className="article-meta">
                <span className="source-tag">{detail.feed_title}</span>
                {detail.author && <span className="meta-muted">{detail.author}</span>}
                <span className="meta-muted">{formatRelativeTime(detail.published_at)}</span>
                {detail.labels.map((lbl) => (
                  <span key={lbl} className="label-pill">{lbl}</span>
                ))}
              </div>

              {!(trTitle && trMode === 'translated') && (
                <h2 className="article-title">{detail.title}</h2>
              )}
              {trTitle && trMode !== 'original' && (
                <h2 className={`article-title-tr ${trMode === 'translated' ? 'is-primary' : ''}`}>
                  {trTitle}
                </h2>
              )}

              {detail.rule_hits.length > 0 && (
                <div className="rule-hit-note">
                  命中规则：{detail.rule_hits.map((h) => h.ruleName).join('、')}
                </div>
              )}

              {detail.extraction_status === 'failed' && detail.extraction_error && (
                <div className="warn-note">
                  全文抽取失败：{detail.extraction_error}（已回退为 Feed 原文，可切「原页」浏览）
                </div>
              )}

              <div
                ref={contentRef}
                className="article-content"
                dangerouslySetInnerHTML={{
                  __html: renderedHtml || '<p class="meta-muted">（该条没有正文，请点击顶部「全文」或「原页」）</p>'
                }}
              />
            </article>
          )}
        </div>
      )}

      {isFloatingHeader && detail && !loading && (prevEntry || nextEntry) && (
        <div ref={bottomPillsRef} className="article-bottom-pills" aria-label="上下篇导航">
          {prevEntry && (
            <button
              type="button"
              className="article-nav-pill"
              onClick={() => onNavigateEntry(prevEntry.id)}
            >
              <IconChevronLeft size={16} />
              <span>上一篇</span>
            </button>
          )}
          {nextEntry && (
            <button
              type="button"
              className="article-nav-pill"
              onClick={() => onNavigateEntry(nextEntry.id)}
            >
              <span>下一篇</span>
              <IconChevronRight size={16} />
            </button>
          )}
        </div>
      )}

      {aiSheetOpen && detail && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="AI 总结与翻译"
          onClick={(e) => {
            if (e.target === e.currentTarget) setAiSheetOpen(false);
          }}
        >
          <div className="modal-sheet">
            <div className="modal-header">
              <span style={{ width: 30 }} aria-hidden="true" />
              <h3>AI 总结与翻译</h3>
              <button
                type="button"
                className="modal-close-btn"
                aria-label="关闭"
                onClick={() => setAiSheetOpen(false)}
              >
                <IconX size={16} />
              </button>
            </div>
            <div className="modal-body">
              <section className="ios-section">
                <div className="ios-section-header">双语阅读</div>
                <div className="ios-group-card">
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">显示模式</div>
                      <div className="ios-row-sub">
                        {trLoading
                          ? `正在翻译 ${trProgress ? `${trProgress.done} / ${trProgress.total}` : '准备中…'}`
                          : hasTranslation
                            ? `已缓存 ${Object.keys(trBlocks).length} 段译文，切换瞬时生效`
                            : '切换双语或译文后将流式回填正文'}
                      </div>
                    </div>
                    <div className="tr-switch tr-switch-inline" role="group" aria-label="译文显示模式">
                      {(['original', 'bilingual', 'translated'] as AiTranslateMode[]).map((m) => (
                        <button
                          key={m}
                          type="button"
                          className={`tr-switch-btn ${trMode === m ? 'active' : ''}`}
                          onClick={() => {
                            if (viewMode === 'iframe') {
                              onToast('原页模式不支持翻译，请切回 Feed 或全文');
                              return;
                            }
                            if (m === 'original') {
                              setTrMode('original');
                              return;
                            }
                            setTrMode(m);
                            if (!hasTranslation && !trLoading) {
                              void runTranslate(false);
                            }
                          }}
                        >
                          {m === 'original' ? '原文' : m === 'bilingual' ? '双语' : '译文'}
                        </button>
                      ))}
                    </div>
                  </div>
                  {trLoading && (
                    <button
                      type="button"
                      className="ios-row ios-row-btn is-danger is-centered"
                      onClick={() => {
                        trAbortRef.current?.abort();
                        trAbortRef.current = null;
                        setTrLoading(false);
                        setTrProgress(null);
                      }}
                    >
                      停止翻译
                    </button>
                  )}
                  {hasTranslation && !trLoading && (
                    <button
                      type="button"
                      className="ios-row ios-row-btn is-accent is-centered"
                      onClick={() => {
                        if (viewMode === 'iframe') {
                          onToast('原页模式不支持翻译，请切回 Feed 或全文');
                          return;
                        }
                        if (trMode === 'original') setTrMode(defaultTranslateDisplay);
                        void runTranslate(true);
                      }}
                    >
                      重新翻译全文
                    </button>
                  )}
                </div>
              </section>

              <section className="ios-section">
                <div className="ios-section-header">AI 文章总结</div>
                <div className="ios-group-card">
                  {!summaryText && !summaryStreaming && !summaryError ? (
                    <div className="sheet-section-pad">
                      <p className="ios-row-sub" style={{ whiteSpace: 'normal', margin: 0 }}>
                        点击生成当前文章的结构化中文总结，结果会缓存在服务端。
                      </p>
                      <button
                        type="button"
                        className="btn btn-accent"
                        style={{ width: '100%' }}
                        onClick={() => {
                          if (viewMode === 'iframe') {
                            onToast('原页模式不支持 AI 总结，请切回 Feed 或全文');
                            return;
                          }
                          void runSummary(false);
                        }}
                      >
                        生成 AI 总结
                      </button>
                    </div>
                  ) : (
                    <>
                      <div className="ai-summary-card-bare">
                        <div className="sheet-pill-row">
                          {summaryStreaming && (
                            <span className="label-pill is-purple">流式生成中…</span>
                          )}
                          {!summaryStreaming && summary?.model && (
                            <span className="label-pill is-purple">{summary.model}</span>
                          )}
                          {!summaryStreaming && summary?.cached && (
                            <span className="label-pill">已缓存</span>
                          )}
                        </div>
                        {summaryError && (
                          <div className="ai-summary-error" style={{ marginTop: 0 }}>
                            <span>{summaryError}</span>
                          </div>
                        )}
                        {summaryText && <SummaryMarkdown text={summaryText} />}
                        {summaryStreaming && summaryText && <span className="ai-cursor" aria-hidden="true" />}
                      </div>
                      {!summaryStreaming && summaryError && summaryError.includes('尚未配置') && onOpenAiSettings && (
                        <button
                          type="button"
                          className="ios-row ios-row-btn is-accent is-centered"
                          onClick={() => {
                            setAiSheetOpen(false);
                            onOpenAiSettings();
                          }}
                        >
                          前往配置 AI
                        </button>
                      )}
                      {summaryText && !summaryStreaming && (
                        <>
                          <button
                            type="button"
                            className="ios-row ios-row-btn is-accent is-centered"
                            onClick={async () => {
                              if (navigator.clipboard) {
                                await navigator.clipboard.writeText(summaryText);
                                onToast('已复制总结');
                              }
                            }}
                          >
                            复制总结内容
                          </button>
                          <button
                            type="button"
                            className="ios-row ios-row-btn is-centered"
                            onClick={() => void runSummary(true)}
                          >
                            重新生成总结
                          </button>
                        </>
                      )}
                      {!summaryStreaming && summaryError && !summaryText && (
                        <button
                          type="button"
                          className="ios-row ios-row-btn is-accent is-centered"
                          onClick={() => void runSummary(true)}
                        >
                          重试生成总结
                        </button>
                      )}
                    </>
                  )}
                </div>
              </section>
            </div>
          </div>
        </div>
      )}

      {prefsSheetOpen && detail && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="排版与操作"
          onClick={(e) => {
            if (e.target === e.currentTarget) setPrefsSheetOpen(false);
          }}
        >
          <div className="modal-sheet">
            <div className="modal-header">
              <span style={{ width: 30 }} aria-hidden="true" />
              <h3>排版与操作</h3>
              <button
                type="button"
                className="modal-close-btn"
                aria-label="关闭"
                onClick={() => setPrefsSheetOpen(false)}
              >
                <IconX size={16} />
              </button>
            </div>
            <div className="modal-body">
              <section className="ios-section">
                <div className="ios-section-header">阅读排版</div>
                <div className="ios-group-card">
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">主题</div>
                    </div>
                    <select
                      className="ios-select"
                      value={prefs.theme}
                      onChange={(e) => onChangePrefs({ theme: e.target.value as ReaderTheme })}
                    >
                      <option value="system">跟随系统</option>
                      <option value="light">浅色</option>
                      <option value="dark">深色</option>
                    </select>
                  </div>
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">正文字号</div>
                    </div>
                    <select
                      className="ios-select"
                      value={prefs.fontSize}
                      onChange={(e) => onChangePrefs({ fontSize: Number(e.target.value) as ReaderFontSize })}
                    >
                      <option value={14}>14 px</option>
                      <option value={16}>16 px</option>
                      <option value={18}>18 px</option>
                      <option value={20}>20 px</option>
                    </select>
                  </div>
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">正文行距</div>
                    </div>
                    <select
                      className="ios-select"
                      value={prefs.lineHeight}
                      onChange={(e) => onChangePrefs({ lineHeight: e.target.value as ReaderLineHeight })}
                    >
                      <option value="compact">紧凑</option>
                      <option value="normal">舒适</option>
                      <option value="relaxed">宽松</option>
                    </select>
                  </div>
                </div>
              </section>

              <section className="ios-section">
                <div className="ios-section-header">文章操作</div>
                <div className="ios-group-card">
                  <button
                    type="button"
                    className="ios-row ios-row-btn is-accent is-centered"
                    disabled={extracting}
                    onClick={() => void handleForceExtract()}
                  >
                    {extracting ? '正在抽取全文…' : '重新抽取全文'}
                  </button>
                  <button
                    type="button"
                    className="ios-row ios-row-btn is-centered"
                    onClick={() => {
                      setPrefsSheetOpen(false);
                      void handleToggleRead();
                    }}
                  >
                    {detail.read ? '标为未读' : '标为已读'}
                  </button>
                  {detail.url && (
                    <a
                      href={detail.url}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="ios-row ios-row-btn is-centered"
                      style={{ textDecoration: 'none' }}
                      onClick={() => setPrefsSheetOpen(false)}
                    >
                      在浏览器打开原文
                    </a>
                  )}
                  {canWebShare && detail.url && (
                    <button
                      type="button"
                      className="ios-row ios-row-btn is-centered"
                      onClick={() => {
                        setPrefsSheetOpen(false);
                        void handleShare();
                      }}
                    >
                      分享链接
                    </button>
                  )}
                  {detail.url && (
                    <button
                      type="button"
                      className="ios-row ios-row-btn is-centered"
                      onClick={() => {
                        setPrefsSheetOpen(false);
                        void handleCopyUrl();
                      }}
                    >
                      复制原文链接
                    </button>
                  )}
                </div>
              </section>
            </div>
          </div>
        </div>
      )}

      {lightbox && lightbox.images[lightbox.index] && (
        <div
          className="img-lightbox-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="图片预览"
          onClick={(e) => {
            if (e.target === e.currentTarget) setLightbox(null);
          }}
        >
          <div
            className={`img-lightbox-stage ${lightbox.zoomed ? 'is-zoomed' : ''}`}
            onClick={(e) => {
              if (e.target === e.currentTarget) setLightbox(null);
            }}
          >
            <img
              src={lightbox.images[lightbox.index].src}
              alt={lightbox.images[lightbox.index].alt}
              className={`img-lightbox-img ${lightbox.zoomed ? 'is-zoomed' : ''}`}
              onClick={() => setLightbox((prev) => (prev ? { ...prev, zoomed: !prev.zoomed } : prev))}
            />
          </div>
          <div className="img-lightbox-bar">
            {lightbox.images.length > 1 && (
              <button
                type="button"
                className="img-lightbox-btn"
                onClick={() =>
                  setLightbox((prev) =>
                    prev
                      ? { ...prev, index: (prev.index - 1 + prev.images.length) % prev.images.length, zoomed: false }
                      : prev
                  )
                }
              >
                ← 上一张
              </button>
            )}
            <span className="img-lightbox-counter">
              {lightbox.index + 1} / {lightbox.images.length}
            </span>
            <button
              type="button"
              className="img-lightbox-btn"
              onClick={() => setLightbox((prev) => (prev ? { ...prev, zoomed: !prev.zoomed } : prev))}
            >
              {lightbox.zoomed ? '还原' : '放大'}
            </button>
            {lightbox.images.length > 1 && (
              <button
                type="button"
                className="img-lightbox-btn"
                onClick={() =>
                  setLightbox((prev) =>
                    prev
                      ? { ...prev, index: (prev.index + 1) % prev.images.length, zoomed: false }
                      : prev
                  )
                }
              >
                下一张 →
              </button>
            )}
          </div>
        </div>
      )}
    </aside>
  );
}
