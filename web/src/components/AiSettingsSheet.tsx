import { useEffect, useState, type FormEvent } from 'react';
import type {
  AiSettingsPublic,
  AiTestResult,
  AiTranslateDisplay,
  AiTranslateProvider
} from '@rss-reader/shared';
import { api } from '../api';
import { IconBack } from './Icons';

interface AiSettingsSheetProps {
  open: boolean;
  onBack: () => void;
  onSaved: (settings: AiSettingsPublic) => void;
  onToast: (msg: string) => void;
}

const BILI_MODELS = [
  { id: 'Index-Translate-9B', label: 'Index-Translate-9B（均衡）' },
  { id: 'Index-Translate-2B', label: 'Index-Translate-2B（极速）' },
  { id: 'Index-Translate-35B-A3B', label: 'Index-Translate-35B-A3B（高质量）' }
];

export function AiSettingsSheet({ open, onBack, onSaved, onToast }: AiSettingsSheetProps) {
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [testingSummary, setTestingSummary] = useState(false);
  const [testingTranslate, setTestingTranslate] = useState(false);
  const [summaryTest, setSummaryTest] = useState<AiTestResult | null>(null);
  const [translateTest, setTranslateTest] = useState<AiTestResult | null>(null);

  const [translateProvider, setTranslateProvider] = useState<AiTranslateProvider>('bilibili');
  const [translateBaseUrl, setTranslateBaseUrl] = useState('https://index-translate.bilibili.com/v1');
  const [translateApiKey, setTranslateApiKey] = useState('');
  const [translateKeyPreview, setTranslateKeyPreview] = useState('');
  const [translateHasKey, setTranslateHasKey] = useState(false);
  const [clearTranslateKey, setClearTranslateKey] = useState(false);
  const [translateModel, setTranslateModel] = useState('Index-Translate-9B');
  const [targetLang, setTargetLang] = useState('zh-CN');
  const [defaultTranslateDisplay, setDefaultTranslateDisplay] = useState<AiTranslateDisplay>('bilingual');

  const [summaryBaseUrl, setSummaryBaseUrl] = useState('');
  const [summaryApiKey, setSummaryApiKey] = useState('');
  const [summaryKeyPreview, setSummaryKeyPreview] = useState('');
  const [summaryHasKey, setSummaryHasKey] = useState(false);
  const [clearSummaryKey, setClearSummaryKey] = useState(false);
  const [summaryModels, setSummaryModels] = useState('');
  const [summaryPromptExtra, setSummaryPromptExtra] = useState('');

  function applySettings(s: AiSettingsPublic) {
    setTranslateProvider(s.translateProvider);
    setTranslateBaseUrl(s.translateBaseUrl);
    setTranslateHasKey(s.translateHasApiKey);
    setTranslateKeyPreview(s.translateApiKeyPreview);
    setTranslateApiKey('');
    setClearTranslateKey(false);
    setTranslateModel(s.translateModel);
    setTargetLang(s.targetLang);
    setDefaultTranslateDisplay(s.defaultTranslateDisplay);

    setSummaryBaseUrl(s.summaryBaseUrl);
    setSummaryHasKey(s.summaryHasApiKey);
    setSummaryKeyPreview(s.summaryApiKeyPreview);
    setSummaryApiKey('');
    setClearSummaryKey(false);
    setSummaryModels(s.summaryModels);
    setSummaryPromptExtra(s.summaryPromptExtra);
  }

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setLoading(true);
    setSummaryTest(null);
    setTranslateTest(null);
    api.getAiSettings()
      .then((s) => {
        if (!cancelled) applySettings(s);
      })
      .catch((err) => {
        if (!cancelled) onToast(err instanceof Error ? err.message : '加载 AI 设置失败');
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [open, onToast]);

  async function saveCurrent(showSuccessToast: boolean): Promise<AiSettingsPublic | null> {
    setSaving(true);
    try {
      const updated = await api.updateAiSettings({
        translateProvider,
        translateBaseUrl: translateBaseUrl.trim(),
        translateModel: translateModel.trim(),
        translateApiKey: translateApiKey.trim() || undefined,
        clearTranslateApiKey: clearTranslateKey || undefined,
        targetLang,
        defaultTranslateDisplay,
        summaryBaseUrl: summaryBaseUrl.trim(),
        summaryModels: summaryModels.trim(),
        summaryPromptExtra: summaryPromptExtra.trim(),
        summaryApiKey: summaryApiKey.trim() || undefined,
        clearSummaryApiKey: clearSummaryKey || undefined
      });
      applySettings(updated);
      onSaved(updated);
      if (showSuccessToast) onToast('已保存 AI 配置');
      return updated;
    } catch (err) {
      onToast(err instanceof Error ? err.message : '保存失败');
      return null;
    } finally {
      setSaving(false);
    }
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    await saveCurrent(true);
  }

  async function handleTest(channel: 'summary' | 'translate') {
    const saved = await saveCurrent(false);
    if (!saved) return;
    if (channel === 'summary') {
      setTestingSummary(true);
      setSummaryTest(null);
    } else {
      setTestingTranslate(true);
      setTranslateTest(null);
    }
    try {
      const res = await api.testAiChannel(channel);
      if (channel === 'summary') setSummaryTest(res);
      else setTranslateTest(res);
      const label = channel === 'summary' ? '总结通道' : '翻译通道';
      onToast(res.ok ? `${label}正常（${res.latencyMs}ms）` : `${label}失败：${res.error}`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : '测试失败';
      const fail: AiTestResult = { ok: false, channel, latencyMs: 0, error: msg };
      if (channel === 'summary') setSummaryTest(fail);
      else setTranslateTest(fail);
      onToast(msg);
    } finally {
      if (channel === 'summary') setTestingSummary(false);
      else setTestingTranslate(false);
    }
  }

  return (
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="AI 总结与翻译">
      <header className="sheet-header">
        <button type="button" className="icon-btn header-back-btn" onClick={onBack}>
          <IconBack size={16} />
          <span>设置</span>
        </button>
        <div className="sheet-title">AI 总结与翻译</div>
        <button
          type="button"
          className="icon-btn icon-btn-primary header-add-btn"
          disabled={saving || loading}
          onClick={() => void saveCurrent(true)}
        >
          {saving ? '保存中' : '保存'}
        </button>
      </header>

      <div className="sheet-body diag-body">
        {loading ? (
          <section className="ios-section">
            <div className="ios-group-card">
              <div className="ios-row is-static">
                <div className="ios-row-main">
                  <div className="ios-row-title">正在读取 AI 配置…</div>
                </div>
              </div>
            </div>
          </section>
        ) : (
          <form className="hub-container" style={{ padding: 0 }} onSubmit={handleSubmit}>
            <section className="ios-section">
              <div className="ios-section-header">总结通道（OpenAI 兼容）</div>
              <div className="ios-group-card">
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="ai-sum-url">接口</label>
                  <input
                    id="ai-sum-url"
                    type="url"
                    className="ios-field-input"
                    placeholder="https://api.openai.com/v1"
                    value={summaryBaseUrl}
                    onChange={(e) => setSummaryBaseUrl(e.target.value)}
                  />
                </div>
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="ai-sum-key">Key</label>
                  <input
                    id="ai-sum-key"
                    type="password"
                    className="ios-field-input"
                    placeholder={summaryHasKey && !clearSummaryKey ? `已保存：${summaryKeyPreview}` : '留空保持不变'}
                    value={summaryApiKey}
                    onChange={(e) => {
                      setSummaryApiKey(e.target.value);
                      if (e.target.value) setClearSummaryKey(false);
                    }}
                  />
                </div>
                {summaryHasKey && !clearSummaryKey && (
                  <button
                    type="button"
                    className="ios-row ios-row-btn is-danger is-centered"
                    onClick={() => setClearSummaryKey(true)}
                  >
                    清空已存总结 Key
                  </button>
                )}
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="ai-sum-models">模型</label>
                  <input
                    id="ai-sum-models"
                    type="text"
                    className="ios-field-input"
                    placeholder="gpt-4o-mini, deepseek-chat"
                    value={summaryModels}
                    onChange={(e) => setSummaryModels(e.target.value)}
                  />
                </div>
                <div className="ios-field-row">
                  <label className="ios-field-label" htmlFor="ai-sum-prompt">提示词</label>
                  <input
                    id="ai-sum-prompt"
                    type="text"
                    className="ios-field-input"
                    placeholder="可选附加总结要求"
                    value={summaryPromptExtra}
                    onChange={(e) => setSummaryPromptExtra(e.target.value)}
                  />
                </div>
                <button
                  type="button"
                  className="ios-row ios-row-btn is-accent is-centered"
                  disabled={testingSummary || saving}
                  onClick={() => void handleTest('summary')}
                >
                  {testingSummary ? '正在测试总结通道…' : '保存并测试总结通道'}
                </button>
                {summaryTest && (
                  <div className={`ios-row-test-box ${summaryTest.ok ? 'is-ok' : 'is-error'}`}>
                    {summaryTest.ok
                      ? `正常：${summaryTest.model || ''}（${summaryTest.latencyMs}ms） ${summaryTest.sample || ''}`
                      : `失败：${summaryTest.error}`}
                  </div>
                )}
              </div>
              <div className="ios-section-footer">多个模型可用英文逗号分隔，调用失败时服务端会自动顺延回退。</div>
            </section>

            <section className="ios-section">
              <div className="ios-section-header">翻译通道</div>
              <div className="ios-group-card">
                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">服务来源</div>
                  </div>
                  <select
                    className="ios-select"
                    value={translateProvider}
                    onChange={(e) => {
                      const next = e.target.value as AiTranslateProvider;
                      setTranslateProvider(next);
                      if (next === 'bilibili') {
                        setTranslateBaseUrl('https://index-translate.bilibili.com/v1');
                        if (!BILI_MODELS.some((m) => m.id === translateModel)) {
                          setTranslateModel('Index-Translate-9B');
                        }
                      }
                    }}
                  >
                    <option value="bilibili">B站免费</option>
                    <option value="shared">复用总结</option>
                    <option value="custom">自定义</option>
                  </select>
                </div>

                {translateProvider === 'bilibili' && (
                  <div className="ios-row is-static">
                    <div className="ios-row-main">
                      <div className="ios-row-title">翻译模型</div>
                    </div>
                    <select
                      className="ios-select"
                      value={BILI_MODELS.some((m) => m.id === translateModel) ? translateModel : 'Index-Translate-9B'}
                      onChange={(e) => setTranslateModel(e.target.value)}
                    >
                      {BILI_MODELS.map((m) => (
                        <option key={m.id} value={m.id}>{m.label}</option>
                      ))}
                    </select>
                  </div>
                )}

                {translateProvider === 'custom' && (
                  <>
                    <div className="ios-field-row">
                      <label className="ios-field-label" htmlFor="ai-tr-url">接口</label>
                      <input
                        id="ai-tr-url"
                        type="url"
                        className="ios-field-input"
                        placeholder="https://example.com/v1"
                        value={translateBaseUrl}
                        onChange={(e) => setTranslateBaseUrl(e.target.value)}
                      />
                    </div>
                    <div className="ios-field-row">
                      <label className="ios-field-label" htmlFor="ai-tr-key">Key</label>
                      <input
                        id="ai-tr-key"
                        type="password"
                        className="ios-field-input"
                        placeholder={translateHasKey && !clearTranslateKey ? `已保存：${translateKeyPreview}` : '可选'}
                        value={translateApiKey}
                        onChange={(e) => {
                          setTranslateApiKey(e.target.value);
                          if (e.target.value) setClearTranslateKey(false);
                        }}
                      />
                    </div>
                    {translateHasKey && !clearTranslateKey && (
                      <button
                        type="button"
                        className="ios-row ios-row-btn is-danger is-centered"
                        onClick={() => setClearTranslateKey(true)}
                      >
                        清空已存翻译 Key
                      </button>
                    )}
                    <div className="ios-field-row">
                      <label className="ios-field-label" htmlFor="ai-tr-model">模型</label>
                      <input
                        id="ai-tr-model"
                        type="text"
                        className="ios-field-input"
                        placeholder="Index-Translate-9B"
                        value={translateModel}
                        onChange={(e) => setTranslateModel(e.target.value)}
                      />
                    </div>
                  </>
                )}

                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">目标语言</div>
                  </div>
                  <select className="ios-select" value={targetLang} onChange={(e) => setTargetLang(e.target.value)}>
                    <option value="zh-CN">简体中文</option>
                    <option value="zh-TW">繁體中文</option>
                    <option value="en">English</option>
                    <option value="ja">日本語</option>
                  </select>
                </div>

                <div className="ios-row is-static">
                  <div className="ios-row-main">
                    <div className="ios-row-title">默认样式</div>
                  </div>
                  <select
                    className="ios-select"
                    value={defaultTranslateDisplay}
                    onChange={(e) => setDefaultTranslateDisplay(e.target.value as AiTranslateDisplay)}
                  >
                    <option value="bilingual">双语对照</option>
                    <option value="translated">仅译文</option>
                  </select>
                </div>

                <button
                  type="button"
                  className="ios-row ios-row-btn is-accent is-centered"
                  disabled={testingTranslate || saving}
                  onClick={() => void handleTest('translate')}
                >
                  {testingTranslate ? '正在测试翻译通道…' : '保存并测试翻译通道'}
                </button>
                {translateTest && (
                  <div className={`ios-row-test-box ${translateTest.ok ? 'is-ok' : 'is-error'}`}>
                    {translateTest.ok
                      ? `正常：${translateTest.model || ''}（${translateTest.latencyMs}ms） ${translateTest.sample || ''}`
                      : `失败：${translateTest.error}`}
                  </div>
                )}
              </div>
              <div className="ios-section-footer">默认使用 B 站免费 Index-Translate-9B 接口，无需 API Key。</div>
            </section>
          </form>
        )}
      </div>
    </aside>
  );
}
