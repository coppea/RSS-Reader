export type ReaderTheme = 'system' | 'light' | 'dark';
export type ReaderFontSize = 14 | 16 | 18 | 20;
export type ReaderLineHeight = 'compact' | 'normal' | 'relaxed';

export interface ReaderPrefs {
  theme: ReaderTheme;
  fontSize: ReaderFontSize;
  lineHeight: ReaderLineHeight;
  showThumbnails: boolean;
}

const PREFS_KEY = 'rss_reader_prefs_v1';

const DEFAULT_PREFS: ReaderPrefs = {
  theme: 'system',
  fontSize: 16,
  lineHeight: 'normal',
  showThumbnails: true
};

const LINE_HEIGHT_MAP: Record<ReaderLineHeight, string> = {
  compact: '1.55',
  normal: '1.75',
  relaxed: '1.95'
};

export function loadReaderPrefs(): ReaderPrefs {
  if (typeof localStorage === 'undefined') return { ...DEFAULT_PREFS };
  try {
    const raw = localStorage.getItem(PREFS_KEY);
    if (!raw) return { ...DEFAULT_PREFS };
    const parsed = JSON.parse(raw) as Partial<ReaderPrefs>;
    const theme: ReaderTheme =
      parsed.theme === 'light' || parsed.theme === 'dark' ? parsed.theme : 'system';
    const fontSize: ReaderFontSize =
      parsed.fontSize === 14 || parsed.fontSize === 16 || parsed.fontSize === 18 || parsed.fontSize === 20
        ? parsed.fontSize
        : 16;
    const lineHeight: ReaderLineHeight =
      parsed.lineHeight === 'compact' || parsed.lineHeight === 'relaxed'
        ? parsed.lineHeight
        : 'normal';
    const showThumbnails =
      typeof parsed.showThumbnails === 'boolean' ? parsed.showThumbnails : true;
    return { theme, fontSize, lineHeight, showThumbnails };
  } catch {
    return { ...DEFAULT_PREFS };
  }
}

export function saveReaderPrefs(prefs: ReaderPrefs): void {
  if (typeof localStorage === 'undefined') return;
  try {
    localStorage.setItem(PREFS_KEY, JSON.stringify(prefs));
  } catch {
    // ignore storage quota errors
  }
}

export function applyReaderPrefs(prefs: ReaderPrefs): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  if (prefs.theme === 'system') {
    root.removeAttribute('data-theme');
  } else {
    root.setAttribute('data-theme', prefs.theme);
  }
  root.style.setProperty('--reader-font-size', `${prefs.fontSize}px`);
  root.style.setProperty('--reader-line-height', LINE_HEIGHT_MAP[prefs.lineHeight]);
}

export type EntryViewMode = 'feed' | 'extracted';

export type DefaultTimelineFilter = 'unread' | 'all';

const DEFAULT_FILTER_KEY = 'rss_reader_default_filter_v1';

export function loadDefaultFilter(): DefaultTimelineFilter {
  if (typeof localStorage === 'undefined') return 'unread';
  try {
    const raw = localStorage.getItem(DEFAULT_FILTER_KEY);
    return raw === 'all' ? 'all' : 'unread';
  } catch {
    return 'unread';
  }
}

export function saveDefaultFilter(filter: DefaultTimelineFilter): void {
  if (typeof localStorage === 'undefined') return;
  try {
    localStorage.setItem(DEFAULT_FILTER_KEY, filter);
  } catch {
    // ignore storage quota errors
  }
}

const FEED_MODES_KEY = 'rss_reader_feed_modes_v1';

let feedModesCache: Record<string, EntryViewMode> | null = null;
let feedModesStorageRef: Storage | null = null;

function readFeedModesMap(): Record<string, EntryViewMode> {
  if (typeof localStorage === 'undefined') return {};
  if (feedModesCache !== null && feedModesStorageRef === localStorage) return feedModesCache;
  feedModesStorageRef = localStorage;
  try {
    const raw = localStorage.getItem(FEED_MODES_KEY);
    if (!raw) {
      feedModesCache = {};
      return feedModesCache;
    }
    const parsed = JSON.parse(raw) as Record<string, unknown>;
    const out: Record<string, EntryViewMode> = {};
    for (const [k, v] of Object.entries(parsed)) {
      if (v === 'feed' || v === 'extracted') {
        out[k] = v;
      }
    }
    feedModesCache = out;
    return feedModesCache;
  } catch {
    feedModesCache = {};
    return feedModesCache;
  }
}

export function loadFeedViewMode(feedId: number): EntryViewMode | null {
  return readFeedModesMap()[String(feedId)] ?? null;
}

export function saveFeedViewMode(feedId: number, mode: EntryViewMode | null): void {
  if (typeof localStorage === 'undefined') return;
  try {
    const map = { ...readFeedModesMap() };
    const key = String(feedId);
    if (mode === null) {
      delete map[key];
    } else {
      map[key] = mode;
    }
    feedModesCache = map;
    localStorage.setItem(FEED_MODES_KEY, JSON.stringify(map));
  } catch {
    // ignore storage quota errors
  }
}

export function resolveInitialViewMode(opts: {
  hasExtractedHtml: boolean;
  feedFetchFulltext: boolean;
  feedDefaultMode?: EntryViewMode | null;
}): EntryViewMode {
  if (opts.feedDefaultMode === 'feed' || opts.feedDefaultMode === 'extracted') {
    return opts.feedDefaultMode;
  }
  if (opts.feedFetchFulltext && opts.hasExtractedHtml) return 'extracted';
  return 'feed';
}
