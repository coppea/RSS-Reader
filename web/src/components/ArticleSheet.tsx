import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import type {
  AiSummaryPayload,
  AiTranslateDisplay,
  AiTranslateMode,
  AiTranslationPayload,
  EntryDetail,
  Feed
} from '@rss-reader/shared';
import {
  api,
  formatRelativeTime,
  getCachedEntry,
  patchCachedEntry,
  setCachedEntry,
  streamPostSse
} from '../api';
import { copyText, openExternalUrl, shareOrCopy } from '../clipboard';
import {
  loadEntryViewMode,
  loadFeedViewMode,
  resolveInitialViewMode,
  saveEntryViewMode,
  saveFeedViewMode
} from '../prefs';
import {
  applySingleTranslationToContainer,
  applyTranslationsToContainer,
  prepareArticleHtml
} from '../translate';
import {
  IconArrowUp,
  IconBack,
  IconCheckCheck,
  IconChevronLeft,
  IconChevronRight,
  IconChevronUp,
  IconCopy,
  IconFileText,
  IconGlobe,
  IconLayers,
  IconLink,
  IconMore,
  IconPin,
  IconRefresh,
  IconShare,
  IconSparkles,
  IconStar,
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
  prevEntry: ArticleNavTarget | null;
  nextEntry: ArticleNavTarget | null;
  onNavigateEntry: (id: number) => void;
  onBack: () => void;
  onOpenAiSettings?: () => void;
  onStateChange: (id: number, patch: { read?: boolean; starred?: boolean }, feedId?: number) => void;
  onToast: (msg: string) => void;
}

type ReaderViewMode = 'feed' | 'extracted' | 'iframe';

function hostOf(rawUrl: string): string {
  try {
    return new URL(rawUrl).hostname || '';
  } catch {
    return '';
  }
}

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
  const [rememberFeedDefault, setRememberFeedDefault] = useState(false);
  const [lightbox, setLightbox] = useState<{
    images: Array<{ src: string; alt: string }>;
    index: number;
    zoomed: boolean;
  } | null>(null);
  const [hubSheetOpen, setHubSheetOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // M3: AI Summary state
  const [summary, setSummary] = useState<AiSummaryPayload | null>(null);
  const [summaryStreaming, setSummaryStreaming] = useState(false);
  const [summaryText, setSummaryText] = useState('');
  const [summaryExpanded, setSummaryExpanded] = useState(false);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const summaryAbortRef = useRef<AbortController | null>(null);

  // M3: Bilingual Translation state
  const [trMode, setTrMode] = useState<AiTranslateMode>('original');
  const [trTitle, setTrTitle] = useState<string | null>(null);
  const [trBlocks, setTrBlocks] = useState<Record<string, string>>({});
  const [trLoading, setTrLoading] = useState(false);
  const [trProgress, setTrProgress] = useState<{ done: number; total: number } | null>(null);
  const trAbortRef = useRef<AbortController | null>(null);
  const trBlocksRef = useRef<Record<string, string>>({});
  const trModeRef = useRef<AiTranslateMode>('original');
  const autoTriggeredRef = useRef<string>('');
  const summaryRafRef = useRef<number | null>(null);

  trBlocksRef.current = trBlocks;
  trModeRef.current = trMode;

  const contentRef = useRef<HTMLDivElement | null>(null);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const headerRef = useRef<HTMLElement | null>(null);
  const bottomPillsRef = useRef<HTMLDivElement | null>(null);
  const progressBarRef = useRef<HTMLDivElement | null>(null);
  const pullFooterRef = useRef<HTMLButtonElement | null>(null);
  const pullFillRef = useRef<HTMLDivElement | null>(null);
  const pullLabelRef = useRef<HTMLSpanElement | null>(null);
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
    if (summaryRafRef.current !== null) {
      cancelAnimationFrame(summaryRafRef.current);
      summaryRafRef.current = null;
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
    setSummaryExpanded(false);
    setSummaryError(null);
    setTrMode('original');
    setTrTitle(null);
    setTrBlocks({});
    trBlocksRef.current = {};
    setLightbox(null);
    setHubSheetOpen(false);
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
    const ctrl = new AbortController();
    setError(null);
    if (scrollRef.current) scrollRef.current.scrollTop = 0;

    const applyEntry = (data: EntryDetail) => {
      setDetail(data);
      const feedDefaultMode = loadFeedViewMode(data.feed_id);
      setRememberFeedDefault(feedDefaultMode !== null);
      const feedCfg = feeds.find((f) => f.id === data.feed_id);
      setViewMode(
        resolveInitialViewMode({
          preferIframe: Boolean(data.prefer_iframe),
          hasUrl: Boolean(data.url),
          hasExtractedHtml: Boolean(data.extracted_html),
          feedFetchFulltext: Boolean(feedCfg?.fetch_fulltext_on_ingest),
          savedMode: loadEntryViewMode(data.id),
          feedDefaultMode
        })
      );
      if (!data.read) {
        void api.updateEntryState(data.id, { read: true }).then(() => {
          if (ctrl.signal.aborted) return;
          patchCachedEntry(data.id, { read: true });
          setDetail((prev) => (prev && prev.id === data.id ? { ...prev, read: true } : prev));
          onStateChange(data.id, { read: true }, data.feed_id);
        }).catch(() => undefined);
      }
    };

    const cached = getCachedEntry(entryId);
    if (cached) {
      setLoading(false);
      applyEntry(cached);
      return () => {
        ctrl.abort();
      };
    }

    setLoading(true);
    setDetail(null);

    api.getEntry(entryId, ctrl.signal)
      .then((data) => {
        if (ctrl.signal.aborted) return;
        setCachedEntry(data);
        applyEntry(data);
      })
      .catch((err) => {
        if (!ctrl.signal.aborted) setError(err instanceof Error ? err.message : '加载失败');
      })
      .finally(() => {
        if (!ctrl.signal.aborted) setLoading(false);
      });

    return () => {
      ctrl.abort();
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

  const { html: renderedHtml, blocks: translatableBlocks } = useMemo(
    () => (viewMode === 'iframe' ? { html: '', blocks: [] } : prepareArticleHtml(activeHtml)),
    [activeHtml, viewMode]
  );

  const sourceMode: 'feed' | 'extracted' = viewMode === 'extracted' && detail?.extracted_html ? 'extracted' : 'feed';

  const runSummary = useCallback(
    async (force: boolean) => {
      if (!detail || viewMode === 'iframe') return;
      if (summaryAbortRef.current) summaryAbortRef.current.abort();
      const ctrl = new AbortController();
      summaryAbortRef.current = ctrl;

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
                if (summaryRafRef.current === null) {
                  summaryRafRef.current = requestAnimationFrame(() => {
                    summaryRafRef.current = null;
                    if (!ctrl.signal.aborted) setSummaryText(acc);
                  });
                }
              }
            } else if (event === 'done') {
              if (summaryRafRef.current !== null) {
                cancelAnimationFrame(summaryRafRef.current);
                summaryRafRef.current = null;
              }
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
        trBlocksRef.current = {};
      }
      setTrMode(defaultTranslateDisplay);
      trModeRef.current = defaultTranslateDisplay;

      const localBlocks: Record<string, string> = force ? {} : { ...trBlocksRef.current };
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
              const s = raw as { total: number };
              setTrProgress({ done: 0, total: s.total });
            } else if (event === 'title') {
              const t = raw as { text: string; done: number; total: number };
              setTrTitle(t.text);
              setTrProgress({ done: t.done, total: t.total });
            } else if (event === 'block') {
              const b = raw as { id: string; text: string; done: number; total: number };
              localBlocks[b.id] = b.text;
              trBlocksRef.current = localBlocks;
              // O(1) targeted DOM update without re-walking all paragraphs or re-rendering ArticleSheet
              applySingleTranslationToContainer(contentRef.current, b.id, b.text, trModeRef.current);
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
                trBlocksRef.current = payload.blocks;
                setTrBlocks(payload.blocks);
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
    [detail, viewMode, sourceMode, translatableBlocks, defaultTranslateDisplay, onToast]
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
          trBlocksRef.current = cache.translation.blocks;
          setTrBlocks(cache.translation.blocks);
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

  async function triggerExtraction(force: boolean) {
    if (!detail || extracting) return;
    if (!force && detail.extracted_html) {
      saveEntryViewMode(detail.id, 'extracted');
      if (rememberFeedDefault) saveFeedViewMode(detail.feed_id, 'extracted');
      setViewMode('extracted');
      return;
    }
    setExtracting(true);
    try {
      const res = await api.extractEntry(detail.id);
      if (res.status === 'ok' && res.extracted_html) {
        const patch = {
          extracted_html: res.extracted_html,
          plain_text: res.plain_text,
          extraction_status: 'ok' as const,
          extraction_error: null
        };
        patchCachedEntry(detail.id, patch);
        setDetail((prev) => (prev ? { ...prev, ...patch } : prev));
        saveEntryViewMode(detail.id, 'extracted');
        if (rememberFeedDefault) saveFeedViewMode(detail.feed_id, 'extracted');
        setViewMode('extracted');
        onToast(force ? '已更新全文' : `全文抽取成功（${res.method}）`);
      } else {
        const patch = { extraction_status: 'failed' as const, extraction_error: res.error };
        patchCachedEntry(detail.id, patch);
        setDetail((prev) => (prev ? { ...prev, ...patch } : prev));
        onToast(`${force ? '抽取失败' : '抽取失败，已保留 Feed 原文'}${res.error ? `：${res.error}` : ''}`);
      }
    } catch (err) {
      onToast(err instanceof Error ? err.message : '抽取请求失败');
    } finally {
      setExtracting(false);
    }
  }

  const handleSelectExtracted = () => triggerExtraction(false);
  const handleForceExtract = () => triggerExtraction(true);

  const handleOpenOriginal = useCallback(() => {
    if (!detail?.url) return;
    if (!openExternalUrl(detail.url)) {
      onToast('浏览器拦截了新窗口，请点右上角复制链接');
    }
  }, [detail?.url, onToast]);

  // Inoreader-style bottom pull-up touch gesture (direct DOM updates, zero React re-renders)
  useEffect(() => {
    if (!open || viewMode === 'iframe' || !detail?.url) return;
    const scroller = scrollRef.current;
    if (!scroller) return;

    let startY = 0;
    let startX = 0;
    let eligible = false;
    let armed = false;

    const resetFooter = () => {
      armed = false;
      pullFooterRef.current?.classList.remove('is-armed');
      if (pullFooterRef.current) pullFooterRef.current.style.transform = '';
      if (pullFillRef.current) pullFillRef.current.style.width = '0%';
      if (pullLabelRef.current) pullLabelRef.current.textContent = '继续上拉，打开原文';
    };

    const isNearBottom = (slack: number) => {
      const maxScroll = Math.max(0, scroller.scrollHeight - scroller.clientHeight);
      return maxScroll <= slack || scroller.scrollTop + scroller.clientHeight >= scroller.scrollHeight - slack;
    };

    const onTouchStart = (ev: TouchEvent) => {
      if (ev.touches.length !== 1) {
        eligible = false;
        return;
      }
      startY = ev.touches[0].clientY;
      startX = ev.touches[0].clientX;
      eligible = isNearBottom(16);
    };

    const onTouchMove = (ev: TouchEvent) => {
      if (!eligible || ev.touches.length !== 1) return;
      const dy = startY - ev.touches[0].clientY;
      const dx = Math.abs(ev.touches[0].clientX - startX);
      if (dx > 20 && dx > dy) {
        eligible = false;
        resetFooter();
        return;
      }
      if (dy > 8 && isNearBottom(24)) {
        const p = Math.min(1, (dy - 8) / 88);
        if (pullFooterRef.current) {
          pullFooterRef.current.style.transform = `translateY(-${Math.round(p * 20)}px)`;
        }
        if (pullFillRef.current) {
          pullFillRef.current.style.width = `${Math.round(p * 100)}%`;
        }
        if (p >= 1 && !armed) {
          armed = true;
          pullFooterRef.current?.classList.add('is-armed');
          if (pullLabelRef.current) pullLabelRef.current.textContent = '松开打开原文';
        } else if (p < 1 && armed) {
          armed = false;
          pullFooterRef.current?.classList.remove('is-armed');
          if (pullLabelRef.current) pullLabelRef.current.textContent = '继续上拉，打开原文';
        }
      } else if (dy <= 0) {
        resetFooter();
      }
    };

    const finishPull = () => {
      const shouldOpen = armed;
      eligible = false;
      resetFooter();
      if (shouldOpen) {
        handleOpenOriginal();
      }
    };

    const cancelPull = () => {
      eligible = false;
      resetFooter();
    };

    scroller.addEventListener('touchstart', onTouchStart, { passive: true });
    scroller.addEventListener('touchmove', onTouchMove, { passive: true });
    scroller.addEventListener('touchend', finishPull, { passive: true });
    scroller.addEventListener('touchcancel', cancelPull, { passive: true });
    return () => {
      scroller.removeEventListener('touchstart', onTouchStart);
      scroller.removeEventListener('touchmove', onTouchMove);
      scroller.removeEventListener('touchend', finishPull);
      scroller.removeEventListener('touchcancel', cancelPull);
    };
  }, [open, viewMode, detail?.url, handleOpenOriginal]);

  async function handleCopyUrl() {
    if (!detail?.url) return;
    const ok = await copyText(detail.url);
    onToast(ok ? '已复制原文链接' : '复制失败，请手动长按复制');
  }

  async function handleToggleStar() {
    if (!detail) return;
    const next = !detail.starred;
    patchCachedEntry(detail.id, { starred: next });
    setDetail({ ...detail, starred: next });
    onStateChange(detail.id, { starred: next }, detail.feed_id);
    try {
      await api.updateEntryState(detail.id, { starred: next });
      onToast(next ? '已加星标' : '已取消星标');
    } catch {
      patchCachedEntry(detail.id, { starred: !next });
      setDetail({ ...detail, starred: !next });
      onStateChange(detail.id, { starred: !next }, detail.feed_id);
      onToast('操作失败');
    }
  }

  async function handleToggleRead() {
    if (!detail) return;
    const next = !detail.read;
    patchCachedEntry(detail.id, { read: next });
    setDetail({ ...detail, read: next });
    onStateChange(detail.id, { read: next }, detail.feed_id);
    try {
      await api.updateEntryState(detail.id, { read: next });
      onToast(next ? '已标为已读' : '已标为未读');
    } catch {
      patchCachedEntry(detail.id, { read: !next });
      setDetail({ ...detail, read: !next });
      onStateChange(detail.id, { read: !next }, detail.feed_id);
      onToast('操作失败');
    }
  }

  async function handleShare() {
    if (!detail) return;
    const result = await shareOrCopy({ title: detail.title, url: detail.url });
    if (result === 'copied') onToast('已复制文章链接');
    else if (result === 'failed') onToast('分享不可用，且复制失败');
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
  const aiActive = Boolean(summaryText) || summaryStreaming || trLoading || trMode !== 'original';
  const detailHost = detail?.url ? hostOf(detail.url) : '';
  const trActive = viewMode !== 'iframe' && (trLoading || trMode !== 'original');
  const summaryHighlighted = viewMode !== 'iframe' && !summaryExpanded && (Boolean(summaryText) || summaryStreaming);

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

        <button
          type="button"
          className={`icon-btn article-more-btn${aiActive ? ' is-purple' : ''}`}
          disabled={!detail}
          aria-label="文章菜单"
          title="文章菜单"
          onClick={() => {
            if (summaryStreaming) setSummaryExpanded(true);
            setHubSheetOpen(true);
          }}
        >
          <IconMore size={19} />
        </button>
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
                  <span>全文抽取失败：{detail.extraction_error}（已回退为 Feed 原文，可切「原页」浏览）</span>
                  <button
                    type="button"
                    className="warn-retry-btn"
                    disabled={extracting}
                    onClick={() => void handleForceExtract()}
                  >
                    {extracting ? '抽取中' : '重试抽取'}
                  </button>
                </div>
              )}

              <div
                ref={contentRef}
                className="article-content"
                dangerouslySetInnerHTML={{
                  __html: renderedHtml || '<p class="meta-muted">（该条没有正文，请点击右上角「•••」切「全文」或「原页」）</p>'
                }}
              />

              {detail.url && (
                <button
                  ref={pullFooterRef}
                  type="button"
                  className="pull-open-footer"
                  onClick={handleOpenOriginal}
                >
                  <span className="pull-open-head">
                    <span className="pull-open-arrow"><IconArrowUp size={15} /></span>
                    <span ref={pullLabelRef}>继续上拉，打开原文</span>
                  </span>
                  <span className="pull-open-track">
                    <div ref={pullFillRef} className="pull-open-fill" />
                  </span>
                  <span className="pull-open-host">
                    <IconGlobe size={13} />
                    <span>{detailHost || '原文网页'}</span>
                  </span>
                </button>
              )}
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

      {hubSheetOpen && detail && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-label="文章菜单"
          onClick={(e) => {
            if (e.target === e.currentTarget) setHubSheetOpen(false);
          }}
        >
          <div className="modal-sheet reader-bento-sheet">
            <div className="bento-sheet-header">
              <div className="bento-sheet-title-group">
                <span className="bento-sheet-feed">{detail.feed_title || '文章'}</span>
                {detailHost && <span className="bento-sheet-host">{detailHost}</span>}
              </div>
              <button
                type="button"
                className="modal-close-btn"
                aria-label="关闭"
                onClick={() => setHubSheetOpen(false)}
              >
                <IconX size={16} />
              </button>
            </div>

            <div className="bento-sheet-body">
              {/* Row 1: 4 x (1x1) action tiles */}
              <div className="bento-actions-grid">
                <button
                  type="button"
                  className={`bento-tile${detail.starred ? ' is-amber' : ''}`}
                  aria-pressed={detail.starred}
                  onClick={() => void handleToggleStar()}
                >
                  <IconStar size={18} fill={detail.starred ? 'currentColor' : 'none'} />
                  <span>{detail.starred ? '已星标' : '星标'}</span>
                </button>
                <button
                  type="button"
                  className={`bento-tile${!detail.read ? ' is-orange' : ''}`}
                  onClick={() => void handleToggleRead()}
                >
                  <IconCheckCheck size={18} />
                  <span>{detail.read ? '标未读' : '标已读'}</span>
                </button>
                <button
                  type="button"
                  className="bento-tile"
                  onClick={() => {
                    setHubSheetOpen(false);
                    void handleShare();
                  }}
                >
                  <IconShare size={18} />
                  <span>分享</span>
                </button>
                <button
                  type="button"
                  className="bento-tile"
                  onClick={() => {
                    setHubSheetOpen(false);
                    void handleCopyUrl();
                  }}
                >
                  <IconLink size={18} />
                  <span>复制链接</span>
                </button>
              </div>

              {/* Row 2: Symmetric twin 3-option mode tiles */}
              <div className="bento-modes-grid">
                <div className="bento-mode-tile">
                  <div className="bento-tile-head">
                    <span className="bento-tile-label is-orange">
                      <IconFileText size={14} />
                      <span>阅读模式</span>
                    </span>
                    <button
                      type="button"
                      className={`bento-pin-btn${rememberFeedDefault ? ' is-active' : ''}`}
                      aria-pressed={rememberFeedDefault}
                      aria-label="记住此订阅源默认视图"
                      title={rememberFeedDefault ? '取消记住此源默认' : '记住此源默认'}
                      onClick={() => {
                        const next = !rememberFeedDefault;
                        setRememberFeedDefault(next);
                        saveFeedViewMode(detail.feed_id, next ? viewMode : null);
                        onToast(next ? '已设为该订阅源默认视图' : '已取消该订阅源默认视图');
                      }}
                    >
                      <IconPin size={13} fill={rememberFeedDefault ? 'currentColor' : 'none'} />
                    </button>
                  </div>
                  <div className="bento-seg" role="tablist" aria-label="阅读模式切换">
                    <button
                      type="button"
                      className={`bento-seg-btn is-orange${viewMode === 'feed' ? ' active' : ''}`}
                      onClick={() => {
                        saveEntryViewMode(detail.id, 'feed');
                        if (rememberFeedDefault) saveFeedViewMode(detail.feed_id, 'feed');
                        setViewMode('feed');
                      }}
                    >
                      Feed
                    </button>
                    <button
                      type="button"
                      className={`bento-seg-btn is-orange${viewMode === 'extracted' ? ' active' : ''}`}
                      disabled={extracting}
                      onClick={() => void handleSelectExtracted()}
                    >
                      {extracting ? '抽取中' : '全文'}
                    </button>
                    <button
                      type="button"
                      className={`bento-seg-btn is-orange${viewMode === 'iframe' ? ' active' : ''}`}
                      disabled={!detail.url}
                      onClick={() => {
                        saveEntryViewMode(detail.id, 'iframe');
                        if (rememberFeedDefault) saveFeedViewMode(detail.feed_id, 'iframe');
                        setViewMode('iframe');
                      }}
                    >
                      原页
                    </button>
                  </div>
                </div>

                <div className={`bento-mode-tile${trActive ? ' is-blue' : ''}${viewMode === 'iframe' ? ' is-muted' : ''}`}>
                  <div className="bento-tile-head">
                    <span className={`bento-tile-label${viewMode === 'iframe' ? ' is-muted' : trActive ? ' is-blue' : ''}`}>
                      <IconLayers size={14} />
                      <span>双语阅读</span>
                    </span>
                    {trLoading ? (
                      <button
                        type="button"
                        className="bento-icon-btn is-tiny is-danger"
                        aria-label="停止翻译"
                        title="停止翻译"
                        onClick={() => {
                          trAbortRef.current?.abort();
                          trAbortRef.current = null;
                          setTrLoading(false);
                          setTrProgress(null);
                        }}
                      >
                        <IconX size={12} />
                      </button>
                    ) : viewMode !== 'iframe' && hasTranslation ? (
                      <button
                        type="button"
                        className={`bento-icon-btn is-tiny${trActive ? ' is-blue' : ' is-muted'}`}
                        aria-label="重新翻译全文"
                        title="重新翻译全文"
                        onClick={() => {
                          if (trMode === 'original') setTrMode(defaultTranslateDisplay);
                          void runTranslate(true);
                        }}
                      >
                        <IconRefresh size={12} />
                      </button>
                    ) : null}
                  </div>
                  {viewMode === 'iframe' ? (
                    <div className="bento-seg-placeholder">原页暂不支持</div>
                  ) : (
                    <div className="bento-seg" role="group" aria-label="译文显示模式">
                      {(['original', 'bilingual', 'translated'] as AiTranslateMode[]).map((m) => (
                        <button
                          key={m}
                          type="button"
                          className={`bento-seg-btn is-blue${trMode === m ? ' active' : ''}`}
                          onClick={() => {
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
                  )}
                  {trLoading && trProgress && (
                    <div className="bento-tile-sub">
                      正在翻译 {trProgress.done}/{trProgress.total}
                    </div>
                  )}
                </div>
              </div>

              {/* Row 3: Full-width expandable AI Summary tile */}
              <div className={`bento-summary-tile${summaryHighlighted ? ' is-purple' : ''}`}>
                {viewMode === 'iframe' ? (
                  <div className="bento-summary-row">
                    <div className="bento-summary-head-left">
                      <IconSparkles size={15} />
                      <span className="bento-summary-sub">原页模式暂不支持 AI 总结</span>
                    </div>
                    <button
                      type="button"
                      className="bento-pill-btn is-blue"
                      onClick={() => void handleSelectExtracted()}
                    >
                      切回全文
                    </button>
                  </div>
                ) : !summaryExpanded ? (
                  <div className="bento-summary-row">
                    <div className="bento-summary-head-left">
                      <IconSparkles size={16} />
                      <div style={{ minWidth: 0 }}>
                        <div className="bento-summary-title">AI 总结</div>
                        <div className="bento-summary-sub">
                          {summaryStreaming
                            ? '流式生成中…'
                            : summaryText
                              ? '已生成，点击展开'
                              : '生成结构化中文要点'}
                        </div>
                      </div>
                    </div>
                    <button
                      type="button"
                      className="bento-pill-btn is-purple"
                      onClick={() => {
                        setSummaryExpanded(true);
                        if (!summaryText && !summaryStreaming) {
                          void runSummary(false);
                        }
                      }}
                    >
                      {summaryText || summaryStreaming ? '展开' : '生成总结'}
                    </button>
                  </div>
                ) : (
                  <>
                    <div className="bento-summary-row">
                      <div className="bento-summary-head-left">
                        <IconSparkles size={15} />
                        <span className="bento-summary-title">AI 总结</span>
                        {summaryStreaming && <span className="label-pill is-purple">生成中</span>}
                        {!summaryStreaming && summary?.model && (
                          <span className="label-pill is-purple">{summary.model}</span>
                        )}
                      </div>
                      <div className="bento-summary-actions">
                        {summaryStreaming ? (
                          <button
                            type="button"
                            className="bento-icon-btn is-danger"
                            aria-label="停止生成"
                            title="停止生成"
                            onClick={() => {
                              summaryAbortRef.current?.abort();
                              summaryAbortRef.current = null;
                              setSummaryStreaming(false);
                            }}
                          >
                            <IconX size={14} />
                          </button>
                        ) : summaryText ? (
                          <>
                            <button
                              type="button"
                              className="bento-icon-btn"
                              aria-label="复制总结"
                              title="复制总结"
                              onClick={async () => {
                                const ok = await copyText(summaryText);
                                onToast(ok ? '已复制总结' : '复制失败，请手动长按复制');
                              }}
                            >
                              <IconCopy size={13} />
                            </button>
                            <button
                              type="button"
                              className="bento-icon-btn"
                              aria-label="重新生成总结"
                              title="重新生成总结"
                              onClick={() => void runSummary(true)}
                            >
                              <IconRefresh size={13} />
                            </button>
                          </>
                        ) : null}
                        <button
                          type="button"
                          className="bento-icon-btn is-muted"
                          aria-label="收起总结"
                          title="收起总结"
                          onClick={() => setSummaryExpanded(false)}
                        >
                          <IconChevronUp size={14} />
                        </button>
                      </div>
                    </div>

                    {summaryError && (
                      <div className="ai-summary-error" style={{ marginTop: 0 }}>
                        <span>{summaryError}</span>
                      </div>
                    )}
                    {!summaryStreaming && summaryError && (
                      <div className="bento-summary-actions">
                        {summaryError.includes('尚未配置') && onOpenAiSettings && (
                          <button
                            type="button"
                            className="bento-pill-btn is-purple"
                            onClick={() => {
                              setHubSheetOpen(false);
                              onOpenAiSettings();
                            }}
                          >
                            前往配置 AI
                          </button>
                        )}
                        <button
                          type="button"
                          className="bento-pill-btn"
                          onClick={() => void runSummary(true)}
                        >
                          重试
                        </button>
                      </div>
                    )}
                    {summaryText && <SummaryMarkdown text={summaryText} />}
                    {summaryStreaming && summaryText && <span className="ai-cursor" aria-hidden="true" />}
                  </>
                )}
              </div>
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
