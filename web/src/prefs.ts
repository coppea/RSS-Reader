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
  compact: '1.62',
  normal: '1.78',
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
