import type { AiTranslateProvider } from '@rss-reader/shared';
import type { ReaderPrefs } from '../prefs';
import {
  IconChevronRight,
  IconDatabase,
  IconFilter,
  IconLogOut,
  IconServer,
  IconSparkles,
  IconType
} from './Icons';

interface SettingsTabProps {
  feedsCount: number;
  unreadTotal: number;
  prefs: ReaderPrefs;
  enabledRulesCount: number;
  translateProvider: AiTranslateProvider | null;
  retentionDays: number | null;
  onOpenReadingSettings: () => void;
  onOpenAiSettings: () => void;
  onOpenRules: () => void;
  onOpenDataSettings: () => void;
  onLogout: () => Promise<void>;
}

const THEME_LABEL: Record<ReaderPrefs['theme'], string> = {
  system: '跟随系统',
  light: '浅色',
  dark: '深色'
};

const LH_LABEL: Record<ReaderPrefs['lineHeight'], string> = {
  compact: '紧凑',
  normal: '舒适',
  relaxed: '宽松'
};

const PROVIDER_LABEL: Record<AiTranslateProvider, string> = {
  bilibili: 'B站免费',
  shared: '复用总结',
  custom: '自定义'
};

export function SettingsTab({
  feedsCount,
  unreadTotal,
  prefs,
  enabledRulesCount,
  translateProvider,
  retentionDays,
  onOpenReadingSettings,
  onOpenAiSettings,
  onOpenRules,
  onOpenDataSettings,
  onLogout
}: SettingsTabProps) {
  const readingSummary = `${THEME_LABEL[prefs.theme]} / ${prefs.fontSize}px / ${LH_LABEL[prefs.lineHeight]}`;
  const retentionSummary =
    retentionDays === null ? '' : retentionDays === 0 ? '永久保留' : `保留 ${retentionDays} 天`;
  const serverHost =
    typeof window !== 'undefined' && window.location.host ? window.location.host : 'RSS 服务';

  return (
    <div className="tab-page">
      <header className="app-header">
        <div className="header-inner">
          <div className="brand">
            <h1>设置</h1>
          </div>
        </div>
      </header>

      <main className="hub-container">
        <section className="ios-section">
          <div className="ios-group-card">
            <div className="ios-row is-static status-hero-row">
              <span className="ios-icon-tile is-lg tone-green">
                <IconServer size={20} />
              </span>
              <span className="ios-row-main">
                <span className="ios-row-title">{serverHost}</span>
                <span className="ios-row-sub">
                  {feedsCount} 个订阅源，{unreadTotal} 篇未读
                </span>
              </span>
              <span className="status-pill is-ok">已连接</span>
            </div>
          </div>
        </section>

        <section className="ios-section">
          <div className="ios-section-header">阅读与内容</div>
          <div className="ios-group-card">
            <button type="button" className="ios-row ios-row-btn" onClick={onOpenReadingSettings}>
              <span className="ios-icon-tile tone-blue"><IconType size={16} /></span>
              <span className="ios-row-main">
                <span className="ios-row-title">阅读与外观</span>
              </span>
              <span className="ios-row-value">{readingSummary}</span>
              <IconChevronRight size={16} className="ios-chevron" />
            </button>
            <button type="button" className="ios-row ios-row-btn" onClick={onOpenAiSettings}>
              <span className="ios-icon-tile tone-purple"><IconSparkles size={16} /></span>
              <span className="ios-row-main">
                <span className="ios-row-title">AI 总结与翻译</span>
              </span>
              {translateProvider && (
                <span className="ios-row-value">{PROVIDER_LABEL[translateProvider]}</span>
              )}
              <IconChevronRight size={16} className="ios-chevron" />
            </button>
            <button type="button" className="ios-row ios-row-btn" onClick={onOpenRules}>
              <span className="ios-icon-tile tone-indigo"><IconFilter size={16} /></span>
              <span className="ios-row-main">
                <span className="ios-row-title">内容规则</span>
              </span>
              <span className="ios-row-value">{enabledRulesCount} 条启用</span>
              <IconChevronRight size={16} className="ios-chevron" />
            </button>
          </div>
        </section>

        <section className="ios-section">
          <div className="ios-section-header">数据与订阅</div>
          <div className="ios-group-card">
            <button type="button" className="ios-row ios-row-btn" onClick={onOpenDataSettings}>
              <span className="ios-icon-tile tone-teal"><IconDatabase size={16} /></span>
              <span className="ios-row-main">
                <span className="ios-row-title">数据与存储</span>
              </span>
              {retentionSummary && <span className="ios-row-value">{retentionSummary}</span>}
              <IconChevronRight size={16} className="ios-chevron" />
            </button>
          </div>
        </section>

        <section className="ios-section">
          <div className="ios-group-card">
            <button
              type="button"
              className="ios-row ios-row-btn is-danger is-centered"
              onClick={() => void onLogout()}
            >
              <IconLogOut size={16} />
              <span>退出登录</span>
            </button>
          </div>
        </section>
      </main>
    </div>
  );
}
