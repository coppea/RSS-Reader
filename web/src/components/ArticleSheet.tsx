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
import { transformArticleVideos, type DetectedVideo } from '../video';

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
  const [modalVideo, setModalVideo] = useState<DetectedVideo | null>(null);
  const [lightbox, setLightbox] = useState<{
    images: Array<{ src: string; alt: string }>;
    index: number;
    zoomed: boolean;
  } | null>(null);
  const [showPrefs, setShowPrefs] = useState(false);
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
    setShowPrefs(false);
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
    setModalVideo(null);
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

  const { html: videoHtml, videos } = useMemo(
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

  // Delegated click handler for video facade cards & fullscreen image lightbox
  useEffect(() => {
    const container = contentRef.current;
    if (!container || viewMode === 'iframe') return;

    function handleClick(e: MouseEvent) {
      const target = e.target as HTMLElement | null;
      if (!target) return;

      // Fullscreen image lightbox (preserve external non-image links)
      const imgEl = target.closest('img') as HTMLImageElement | null;
      if (imgEl && !imgEl.closest('.video-facade')) {
        const parentLink = imgEl.closest('a') as HTMLAnchorElement | null;
        if (parentLink) {
          const href = parentLink.href || '';
          const isImgLink = /\.(jpe?g|png|webp|gif|avif)(\?|$)/i.test(href) || href === imgEl.currentSrc || href === imgEl.src;
          if (!isImgLink) return;
          e.preventDefault();
        }
        const allImgs = Array.from(container!.querySelectorAll('img')).filter(
          (im) => !im.closest('.video-facade') && (im.currentSrc || im.src)
        );
        const images = allImgs.map((im) => ({ src: im.currentSrc || im.src, alt: im.alt || '' }));
        const index = Math.max(0, allImgs.indexOf(imgEl));
        if (images.length > 0) {
          setLightbox({ images, index, zoomed: false });
        }
        return;
      }

      if (target.closest('a')) return; // let external links work natively

      const facade = target.closest('.video-facade') as HTMLElement | null;
      if (!facade) return;

      const videoId = facade.dataset.videoId;
      const video = videos.find((v) => v.id === videoId);
      if (!video) return;

      const actionEl = target.closest('[data-video-action]') as HTMLElement | null;
      const action = actionEl?.dataset.videoAction || 'inline';

      if (action === 'modal') {
        setModalVideo(video);
        return;
      }

      // Mount responsive 16:9 player inline in place of facade card
      const playerWrap = document.createElement('div');
      playerWrap.className = 'video-inline-player';
      if (video.embedType === 'video') {
        const vid = document.createElement('video');
        vid.src = video.embedUrl;
        vid.controls = true;
        vid.autoplay = true;
        vid.playsInline = true;
        playerWrap.appendChild(vid);
      } else {
        const iframe = document.createElement('iframe');
        iframe.src = video.embedUrl;
        iframe.title = video.title;
        iframe.allowFullscreen = true;
        iframe.setAttribute('allow', 'autoplay; fullscreen; picture-in-picture; encrypted-media');
        iframe.referrerPolicy = 'strict-origin-when-cross-origin';
        playerWrap.appendChild(iframe);
      }
      facade.replaceWith(playerWrap);
    }

    container.addEventListener('click', handleClick);
    return () => container.removeEventListener('click', handleClick);
  }, [videos, viewMode]);

  useEffect(() => {
    if (!modalVideo) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') setModalVideo(null);
    }
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [modalVideo]);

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
  const showSummaryCard = summaryStreaming || Boolean(summaryText) || Boolean(summaryError);

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="文章详情">
      <header
        ref={headerRef}
        className={`sheet-header article-sheet-header${isFloatingHeader ? ' is-floating is-at-top' : ''}`}
      >
        <button type="button" className="icon-btn" onClick={onBack}>
          ←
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

        <div className="sheet-header-actions">
          <button
            type="button"
            className="icon-btn"
            onClick={handleToggleStar}
            disabled={!detail}
            aria-pressed={detail?.starred}
            title="星标"
          >
            {detail?.starred ? '★' : '☆'}
          </button>
          {detail && (
            <a
              href={detail.url}
              target="_blank"
              rel="noopener noreferrer"
              className="icon-btn"
              title="浏览器打开原页"
            >
              ↗
            </a>
          )}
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

              <div className="article-ai-bar">
                <button
                  type="button"
                  className={`ai-bar-btn ${showSummaryCard && !summaryCollapsed ? 'active' : ''}`}
                  disabled={summaryStreaming}
                  onClick={() => {
                    if (summaryText && !summaryError) {
                      setSummaryCollapsed((v) => !v);
                    } else {
                      void runSummary(false);
                    }
                  }}
                >
                  {summaryStreaming ? '✨ 总结中…' : summaryText ? '✨ 摘要' : '✨ AI 摘要'}
                </button>

                {trLoading ? (
                  <div className="ai-bar-group">
                    <span className="ai-progress-pill">
                      译 {trProgress ? `${trProgress.done}/${trProgress.total}` : '准备中…'}
                    </span>
                    <button
                      type="button"
                      className="ai-bar-btn"
                      onClick={() => {
                        trAbortRef.current?.abort();
                        trAbortRef.current = null;
                        setTrLoading(false);
                        setTrProgress(null);
                      }}
                    >
                      停止
                    </button>
                  </div>
                ) : hasTranslation ? (
                  <div className="ai-bar-group">
                    <div className="tr-switch" role="group" aria-label="译文显示模式">
                      {(['original', 'bilingual', 'translated'] as AiTranslateMode[]).map((m) => (
                        <button
                          key={m}
                          type="button"
                          className={`tr-switch-btn ${trMode === m ? 'active' : ''}`}
                          onClick={() => setTrMode(m)}
                        >
                          {m === 'original' ? '原文' : m === 'bilingual' ? '双语' : '译文'}
                        </button>
                      ))}
                    </div>
                    <button
                      type="button"
                      className="ai-bar-icon"
                      title="强制重新翻译"
                      onClick={() => void runTranslate(true)}
                    >
                      ↻
                    </button>
                  </div>
                ) : (
                  <div className="ai-bar-group">
                    <button
                      type="button"
                      className="ai-bar-btn"
                      onClick={() => void runTranslate(false)}
                    >
                      译 双语翻译
                    </button>
                  </div>
                )}

                {trMeta && trMode !== 'original' && !trLoading && (
                  <span className="ai-meta-chip">
                    {trMeta.provider}{trMeta.cached ? ' · 缓存' : ''}
                  </span>
                )}

                <button
                  type="button"
                  className={`ai-bar-btn ai-bar-aa ${showPrefs ? 'active' : ''}`}
                  title="排版与主题设置"
                  onClick={() => setShowPrefs((v) => !v)}
                >
                  Aa
                </button>
              </div>

              {showPrefs && (
                <div className="reader-prefs-panel" role="group" aria-label="排版与主题设置">
                  <div className="prefs-row">
                    <span className="prefs-label">主题</span>
                    <div className="prefs-chips">
                      {([
                        ['system', '跟随'],
                        ['light', '浅色'],
                        ['dark', '深色']
                      ] as Array<[ReaderTheme, string]>).map(([val, label]) => (
                        <button
                          key={val}
                          type="button"
                          className={`prefs-chip ${prefs.theme === val ? 'active' : ''}`}
                          onClick={() => onChangePrefs({ theme: val })}
                        >
                          {label}
                        </button>
                      ))}
                    </div>
                  </div>
                  <div className="prefs-row">
                    <span className="prefs-label">字号</span>
                    <div className="prefs-chips">
                      {([14, 16, 18, 20] as ReaderFontSize[]).map((sz) => (
                        <button
                          key={sz}
                          type="button"
                          className={`prefs-chip ${prefs.fontSize === sz ? 'active' : ''}`}
                          onClick={() => onChangePrefs({ fontSize: sz })}
                        >
                          {sz}px
                        </button>
                      ))}
                    </div>
                  </div>
                  <div className="prefs-row">
                    <span className="prefs-label">行距</span>
                    <div className="prefs-chips">
                      {([
                        ['compact', '紧凑'],
                        ['normal', '标准'],
                        ['relaxed', '宽松']
                      ] as Array<[ReaderLineHeight, string]>).map(([val, label]) => (
                        <button
                          key={val}
                          type="button"
                          className={`prefs-chip ${prefs.lineHeight === val ? 'active' : ''}`}
                          onClick={() => onChangePrefs({ lineHeight: val })}
                        >
                          {label}
                        </button>
                      ))}
                    </div>
                  </div>
                </div>
              )}

              {showSummaryCard && (
                <section className="ai-summary-card" aria-label="AI 摘要">
                  <div className="ai-summary-head">
                    <span className="ai-summary-title">
                      ✨ AI 摘要
                      {summary?.model && (
                        <span className="ai-summary-badge">
                          {summary.model}{summary.cached ? ' · 缓存' : ''}
                        </span>
                      )}
                      {summaryStreaming && <span className="ai-summary-badge">生成中…</span>}
                    </span>
                    <div className="ai-summary-actions">
                      {summaryText && !summaryStreaming && (
                        <button
                          type="button"
                          className="ai-mini-btn"
                          onClick={async () => {
                            if (navigator.clipboard) {
                              await navigator.clipboard.writeText(summaryText);
                              onToast('已复制摘要');
                            }
                          }}
                        >
                          复制
                        </button>
                      )}
                      {!summaryStreaming && (
                        <button
                          type="button"
                          className="ai-mini-btn"
                          title="重新生成"
                          onClick={() => void runSummary(true)}
                        >
                          ↻
                        </button>
                      )}
                      <button
                        type="button"
                        className="ai-mini-btn"
                        onClick={() => setSummaryCollapsed((v) => !v)}
                      >
                        {summaryCollapsed ? '展开' : '收起'}
                      </button>
                    </div>
                  </div>

                  {!summaryCollapsed && (
                    <>
                      {summaryError && (
                        <div className="ai-summary-error">
                          <span>{summaryError}</span>
                          {onOpenAiSettings && summaryError.includes('尚未配置') && (
                            <button
                              type="button"
                              className="btn btn-xs btn-accent"
                              onClick={onOpenAiSettings}
                            >
                              去配置 AI
                            </button>
                          )}
                        </div>
                      )}
                      {summaryText && <SummaryMarkdown text={summaryText} />}
                      {summaryStreaming && !summaryText && (
                        <div className="meta-muted">正在流式生成…</div>
                      )}
                      {summaryStreaming && summaryText && <span className="ai-cursor" aria-hidden="true" />}
                    </>
                  )}
                </section>
              )}

              {detail.rule_hits.length > 0 && (
                <div className="rule-hit-note">
                  命中规则：{detail.rule_hits.map((h) => h.ruleName).join('、')}
                </div>
              )}

              {videos.length > 0 && (
                <button
                  type="button"
                  className="video-pill-bar"
                  onClick={() => setModalVideo(videos[0])}
                >
                  <span className="video-pill-icon">▶</span>
                  <span>
                    检测到 {videos.length} 个视频（{videos.map((v) => v.platformLabel).filter((x, i, a) => a.indexOf(x) === i).join(' / ')}）· 点击弹窗播放
                  </span>
                </button>
              )}

              {detail.extraction_status === 'failed' && detail.extraction_error && (
                <div className="warn-note">
                  全文抽取失败：{detail.extraction_error}（已回退为 Feed 原文，可切「原页」或右上角 ↗ 浏览）
                </div>
              )}

              <div
                ref={contentRef}
                className="article-content"
                dangerouslySetInnerHTML={{
                  __html: renderedHtml || '<p class="meta-muted">（该条没有正文，请点击顶部「全文」或「原页」）</p>'
                }}
              />

              <div className="article-footer-actions">
                <button type="button" className="btn btn-outline" onClick={handleToggleRead}>
                  {detail.read ? '标为未读' : '标为已读'}
                </button>
                <button type="button" className="btn btn-outline" onClick={handleShare}>
                  分享链接
                </button>
                <a
                  href={detail.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="btn btn-accent"
                >
                  浏览器打开原页 ↗
                </a>
              </div>

              {(prevEntry || nextEntry) && (
                <nav className="article-nav-row" aria-label="上下篇导航">
                  {prevEntry ? (
                    <button
                      type="button"
                      className="article-nav-btn"
                      onClick={() => onNavigateEntry(prevEntry.id)}
                    >
                      <span className="article-nav-dir">← 上一篇</span>
                      <span className="article-nav-title">{prevEntry.title}</span>
                    </button>
                  ) : (
                    <div />
                  )}
                  {nextEntry ? (
                    <button
                      type="button"
                      className="article-nav-btn is-next"
                      onClick={() => onNavigateEntry(nextEntry.id)}
                    >
                      <span className="article-nav-dir">下一篇 →</span>
                      <span className="article-nav-title">{nextEntry.title}</span>
                    </button>
                  ) : (
                    <div />
                  )}
                </nav>
              )}
            </article>
          )}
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

      {modalVideo && (
        <div
          className="video-modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="视频播放弹窗"
          onClick={(e) => {
            if (e.target === e.currentTarget) setModalVideo(null);
          }}
        >
          <div className="video-modal">
            <div className="video-inline-player video-modal-player">
              {modalVideo.embedType === 'video' ? (
                <video
                  key={modalVideo.embedUrl}
                  src={modalVideo.embedUrl}
                  controls
                  autoPlay
                  playsInline
                />
              ) : (
                <iframe
                  key={modalVideo.embedUrl}
                  src={modalVideo.embedUrl}
                  title={modalVideo.title}
                  allowFullScreen
                  allow="autoplay; fullscreen; picture-in-picture; encrypted-media"
                  referrerPolicy="strict-origin-when-cross-origin"
                />
              )}
            </div>

            {videos.length > 1 && (
              <div className="video-modal-tabs">
                {videos.map((v, i) => (
                  <button
                    key={v.id}
                    type="button"
                    className={`btn btn-xs ${v.id === modalVideo.id ? 'btn-accent' : 'btn-outline'}`}
                    onClick={() => setModalVideo(v)}
                  >
                    视频 {i + 1}
                  </button>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </aside>
  );
}
