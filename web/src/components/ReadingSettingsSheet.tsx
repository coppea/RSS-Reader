import type {
  DefaultTimelineFilter,
  ReaderFontSize,
  ReaderLineHeight,
  ReaderPrefs,
  ReaderTheme
} from '../prefs';
import { IconBack } from './Icons';

interface ReadingSettingsSheetProps {
  open: boolean;
  prefs: ReaderPrefs;
  defaultFilter: DefaultTimelineFilter;
  onChangePrefs: (patch: Partial<ReaderPrefs>) => void;
  onChangeDefaultFilter: (filter: DefaultTimelineFilter) => void;
  onBack: () => void;
}

export function ReadingSettingsSheet({
  open,
  prefs,
  defaultFilter,
  onChangePrefs,
  onChangeDefaultFilter,
  onBack
}: ReadingSettingsSheetProps) {
  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="阅读与外观">
      <header className="sheet-header">
        <button type="button" className="icon-btn header-back-btn" onClick={onBack}>
          <IconBack size={16} />
          <span>设置</span>
        </button>
        <div className="sheet-title">阅读与外观</div>
        <span style={{ width: 62 }} aria-hidden="true" />
      </header>

      <div className="sheet-body diag-body">
        <section className="ios-section">
          <div className="ios-section-header">排版预览</div>
          <div className="ios-group-card typo-preview-card">
            <div className="typo-preview-title">好的阅读体验应当安静、清晰且专注</div>
            <p className="typo-preview-body">
              调整下方字号与行距时，这段文字会实时更新。A calm typography makes long-form reading effortless across light and dark screens.
            </p>
          </div>
        </section>

        <section className="ios-section">
          <div className="ios-section-header">外观与排版</div>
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
          <div className="ios-section-header">列表与默认视图</div>
          <div className="ios-group-card">
            <div className="ios-row is-static">
              <div className="ios-row-main">
                <div className="ios-row-title">默认打开视图</div>
              </div>
              <select
                className="ios-select"
                value={defaultFilter}
                onChange={(e) => onChangeDefaultFilter(e.target.value as DefaultTimelineFilter)}
              >
                <option value="unread">未读</option>
                <option value="all">全部</option>
              </select>
            </div>
            <label className="ios-row ios-row-clickable">
              <div className="ios-row-main">
                <div className="ios-row-title">时间线显示缩略图</div>
                <div className="ios-row-sub">在文章卡片右侧展示首图预览</div>
              </div>
              <input
                type="checkbox"
                className="ios-toggle"
                checked={prefs.showThumbnails}
                onChange={(e) => onChangePrefs({ showThumbnails: e.target.checked })}
              />
            </label>
          </div>
          <div className="ios-section-footer">所有阅读与外观偏好均即时生效并自动保存在当前浏览器中。</div>
        </section>
      </div>
    </aside>
  );
}
