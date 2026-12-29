import { useEffect, useMemo, useRef, useState } from 'react';
import type { EntryDetail } from '@rss-reader/shared';
import { api, formatRelativeTime } from '../api';
import { transformArticleVideos, type DetectedVideo } from '../video';

interface ArticleSheetProps {
  entryId: number | null;
  open: boolean;
  onBack: () => void;
  onStateChange: (id: number, patch: { read?: boolean; starred?: boolean }) => void;
  onToast: (msg: string) => void;
}

type ReaderViewMode = 'feed' | 'extracted' | 'iframe';

export function ArticleSheet({ entryId, open, onBack, onStateChange, onToast }: ArticleSheetProps) {
  const [detail, setDetail] = useState<EntryDetail | null>(null);
  const [loading, setLoading] = useState(false);
  const [extracting, setExtracting] = useState(false);
  const [viewMode, setViewMode] = useState<ReaderViewMode>('feed');
  const [modalVideo, setModalVideo] = useState<DetectedVideo | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [headerHidden, setHeaderHidden] = useState(false);
  const [atTop, setAtTop] = useState(true);
  const [readProgress, setReadProgress] = useState(0);
  const contentRef = useRef<HTMLDivElement | null>(null);
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const lastScrollTopRef = useRef(0);
  const deltaAccumRef = useRef(0);
  const reportedHostsRef = useRef<Set<string>>(new Set());

  // Reset scroll/header state when switching entries, opening/closing, or changing view mode
  useEffect(() => {
    setHeaderHidden(false);
    setAtTop(true);
    setReadProgress(0);
    lastScrollTopRef.current = 0;
    deltaAccumRef.current = 0;
    if (scrollRef.current) scrollRef.current.scrollTop = 0;
  }, [entryId, open, viewMode]);

  // Track scroll progress and auto-hide/show floating header in article reading modes
  useEffect(() => {
    const isFloatingMode = viewMode !== 'iframe';
    if (!open || !isFloatingMode) return;
    const el = scrollRef.current;
    if (!el) return;

    function handleScroll() {
      const target = scrollRef.current;
      if (!target) return;
      const st = Math.max(0, target.scrollTop);
      const maxScroll = target.scrollHeight - target.clientHeight;
      setAtTop(st < 16);

      if (maxScroll <= 0) {
        setReadProgress(0);
        setHeaderHidden(false);
        lastScrollTopRef.current = st;
        deltaAccumRef.current = 0;
        return;
      }

      setReadProgress(Math.min(100, Math.max(0, (st / maxScroll) * 100)));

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
        setHeaderHidden(false);
        deltaAccumRef.current = 0;
      } else if (deltaAccumRef.current >= 24) {
        setHeaderHidden(true);
        deltaAccumRef.current = 0;
      } else if (deltaAccumRef.current <= -16) {
        setHeaderHidden(false);
        deltaAccumRef.current = 0;
      }
    }

    el.addEventListener('scroll', handleScroll, { passive: true });
    return () => el.removeEventListener('scroll', handleScroll);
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
        if (data.prefer_iframe) {
          setViewMode('iframe');
        } else if (data.extracted_html) {
          setViewMode('extracted');
        } else {
          setViewMode('feed');
        }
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

  async function handleSelectExtracted() {
    if (!detail || extracting) return;
    if (detail.extracted_html) {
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

  const activeHtml = detail
    ? viewMode === 'extracted' && detail.extracted_html
      ? detail.extracted_html
      : detail.feed_html
    : '';

  const { html: renderedHtml, videos } = useMemo(
    () => (viewMode === 'iframe' ? { html: '', videos: [] } : transformArticleVideos(activeHtml)),
    [activeHtml, viewMode]
  );

  // Delegated click handler for video facade cards (inline play or modal popup)
  useEffect(() => {
    const container = contentRef.current;
    if (!container || viewMode === 'iframe') return;

    function handleClick(e: MouseEvent) {
      const target = e.target as HTMLElement | null;
      if (!target) return;
      if (target.closest('a')) return; // let external "原站 ↗" link work natively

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

  const isFloatingHeader = viewMode !== 'iframe';

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="文章详情">
      <header
        className={`sheet-header article-sheet-header${isFloatingHeader ? ' is-floating' : ''}${isFloatingHeader && atTop ? ' is-at-top' : ''}${isFloatingHeader && headerHidden ? ' is-hidden' : ''}`}
      >
        <button type="button" className="icon-btn" onClick={onBack}>
          ←
        </button>

        <div className="view-switch" role="tablist" aria-label="阅读视图切换">
          <button
            type="button"
            className={`view-switch-btn ${viewMode === 'feed' ? 'active' : ''}`}
            disabled={!detail}
            onClick={() => setViewMode('feed')}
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
            onClick={() => setViewMode('iframe')}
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
          <div className="reading-progress-bar" style={{ width: `${readProgress}%` }} />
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

              <h2 className="article-title">{detail.title}</h2>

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
            </article>
          )}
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
