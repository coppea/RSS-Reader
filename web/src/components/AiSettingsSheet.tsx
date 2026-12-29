import { useEffect, useState, type FormEvent } from 'react';
import type {
  AiSettingsPublic,
  AiTestResult,
  AiTranslateDisplay,
  AiTranslateProvider
} from '@rss-reader/shared';
import { api } from '../api';

interface AiSettingsSheetProps {
  open: boolean;
  onBack: () => void;
  onSaved: (settings: AiSettingsPublic) => void;
  onToast: (msg: string) => void;
}

const BILI_MODELS = [
  { id: 'Index-Translate-9B', label: 'Index-Translate-9B（推荐 · 均衡）' },
  { id: 'Index-Translate-2B', label: 'Index-Translate-2B（极速 · 轻量）' },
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
      if (showSuccessToast) onToast('AI 设置已保存');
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
      onToast(res.ok ? `连通性正常（${res.latencyMs}ms）` : `测试失败：${res.error}`);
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
    <aside className={`sheet ${open ? 'open' : ''}`} aria-hidden={!open} role="dialog" aria-label="AI 设置">
      <header className="sheet-header">
        <button type="button" className="icon-btn" onClick={onBack}>
          ← 返回
        </button>
        <div className="sheet-title">AI 摘要与翻译设置</div>
        <button
          type="button"
          className="icon-btn icon-btn-primary"
          disabled={saving || loading}
          onClick={() => void saveCurrent(true)}
        >
          {saving ? '保存中' : '保存'}
        </button>
      </header>

      <div className="sheet-body diag-body">
        {loading ? (
          <div className="state-box">加载中…</div>
        ) : (
          <form onSubmit={handleSubmit}>
            <section className="card">
              <div className="card-head">
                <h2>双语翻译引擎</h2>
                <button
                  type="button"
                  className="btn btn-xs btn-outline"
                  disabled={testingTranslate || saving}
                  onClick={() => void handleTest('translate')}
                >
                  {testingTranslate ? '测试中…' : '测试连通'}
                </button>
              </div>

              <div className="ai-form-grid">
                <div className="form-group">
                  <label className="form-label">翻译通道</label>
                  <select
                    className="input"
                    value={translateProvider}
                    onChange={(e) => {
                      const next = e.target.value as AiTranslateProvider;
                      setTranslateProvider(next);
                      if (next === 'bilibili') {
                        setTranslateBaseUrl('https://index-translate.bilibili.com/v1');
                        if (!translateModel.startsWith('Index-Translate')) {
                          setTranslateModel('Index-Translate-9B');
                        }
                      }
                    }}
                  >
                    <option value="bilibili">B 站 Index-Translate（免费 · 国内直连 · 免 Key）</option>
                    <option value="shared">复用下方 AI 摘要引擎</option>
                    <option value="custom">自定义 OpenAI 兼容接口</option>
                  </select>
                </div>

                {translateProvider === 'bilibili' && (
                  <div className="form-group">
                    <label className="form-label">B 站翻译模型（失败时若已配摘要引擎会自动回退）</label>
                    <select
                      className="input"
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
                    <div className="form-group">
                      <label className="form-label">翻译 Base URL</label>
                      <input
                        type="url"
                        className="input"
                        placeholder="https://api.example.com/v1"
                        value={translateBaseUrl}
                        onChange={(e) => setTranslateBaseUrl(e.target.value)}
                      />
                    </div>
                    <div className="form-group">
                      <label className="form-label">翻译模型名（支持逗号分隔回退）</label>
                      <input
                        type="text"
                        className="input"
                        placeholder="deepseek-chat"
                        value={translateModel}
                        onChange={(e) => setTranslateModel(e.target.value)}
                      />
                    </div>
                    <div className="form-group">
                      <label className="form-label">
                        翻译 API Key
                        {translateHasKey && !clearTranslateKey && (
                          <span className="meta-muted"> · 已保存：{translateKeyPreview}</span>
                        )}
                      </label>
                      <div className="row-actions">
                        <input
                          type="password"
                          className="input input-sm"
                          placeholder={translateHasKey ? '留空表示保持原 Key' : 'sk-...'}
                          value={translateApiKey}
                          onChange={(e) => {
                            setTranslateApiKey(e.target.value);
                            if (e.target.value) setClearTranslateKey(false);
                          }}
                        />
                        {translateHasKey && (
                          <label className="inline-check">
                            <input
                              type="checkbox"
                              checked={clearTranslateKey}
                              onChange={(e) => setClearTranslateKey(e.target.checked)}
                            />
                            清除
                          </label>
                        )}
                      </div>
                    </div>
                  </>
                )}

                <div className="ai-two-col">
                  <div className="form-group">
                    <label className="form-label">目标语言</label>
                    <select className="input" value={targetLang} onChange={(e) => setTargetLang(e.target.value)}>
                      <option value="zh-CN">简体中文 (zh-CN)</option>
                      <option value="zh-TW">繁體中文 (zh-TW)</option>
                      <option value="en">English (en)</option>
                    </select>
                  </div>
                  <div className="form-group">
                    <label className="form-label">默认译文显示</label>
                    <select
                      className="input"
                      value={defaultTranslateDisplay}
                      onChange={(e) => setDefaultTranslateDisplay(e.target.value as AiTranslateDisplay)}
                    >
                      <option value="bilingual">双语对照</option>
                      <option value="translated">仅译文</option>
                    </select>
                  </div>
                </div>

                {translateTest && (
                  <div className={translateTest.ok ? 'ai-test-ok' : 'feed-error'}>
                    {translateTest.ok
                      ? `✅ ${translateTest.model} · ${translateTest.latencyMs}ms · 示例：${translateTest.sample}`
                      : `❌ ${translateTest.error}`}
                  </div>
                )}
              </div>
            </section>

            <section className="card">
              <div className="card-head">
                <h2>AI 摘要引擎（OpenAI 兼容）</h2>
                <button
                  type="button"
                  className="btn btn-xs btn-outline"
                  disabled={testingSummary || saving}
                  onClick={() => void handleTest('summary')}
                >
                  {testingSummary ? '测试中…' : '测试连通'}
                </button>
              </div>
              <p className="ai-hint">
                兼容 EdgeOne AI 网关、DeepSeek、硅基流动、OpenAI、OpenRouter 等；模型名支持逗号分隔多模型自动回退。配置仅存于你的 VPS SQLite 中。
              </p>

              <div className="ai-form-grid">
                <div className="form-group">
                  <label className="form-label">Base URL</label>
                  <input
                    type="url"
                    className="input"
                    placeholder="https://api.deepseek.com/v1"
                    value={summaryBaseUrl}
                    onChange={(e) => setSummaryBaseUrl(e.target.value)}
                  />
                </div>

                <div className="form-group">
                  <label className="form-label">
                    API Key
                    {summaryHasKey && !clearSummaryKey && (
                      <span className="meta-muted"> · 已保存：{summaryKeyPreview}</span>
                    )}
                  </label>
                  <div className="row-actions">
                    <input
                      type="password"
                      className="input input-sm"
                      placeholder={summaryHasKey ? '留空表示保持原 Key' : 'sk-...'}
                      value={summaryApiKey}
                      onChange={(e) => {
                        setSummaryApiKey(e.target.value);
                        if (e.target.value) setClearSummaryKey(false);
                      }}
                    />
                    {summaryHasKey && (
                      <label className="inline-check">
                        <input
                          type="checkbox"
                          checked={clearSummaryKey}
                          onChange={(e) => setClearSummaryKey(e.target.checked)}
                        />
                        清除
                      </label>
                    )}
                  </div>
                </div>

                <div className="form-group">
                  <label className="form-label">模型链（逗号分隔，主用在前）</label>
                  <input
                    type="text"
                    className="input"
                    placeholder="deepseek-chat,gpt-4o-mini"
                    value={summaryModels}
                    onChange={(e) => setSummaryModels(e.target.value)}
                  />
                </div>

                <div className="form-group">
                  <label className="form-label">附加摘要偏好（可选）</label>
                  <input
                    type="text"
                    className="input"
                    placeholder="例如：偏重技术架构与数据指标"
                    value={summaryPromptExtra}
                    onChange={(e) => setSummaryPromptExtra(e.target.value)}
                  />
                </div>

                {summaryTest && (
                  <div className={summaryTest.ok ? 'ai-test-ok' : 'feed-error'}>
                    {summaryTest.ok
                      ? `✅ ${summaryTest.model} · ${summaryTest.latencyMs}ms · 回复：${summaryTest.sample}`
                      : `❌ ${summaryTest.error}`}
                  </div>
                )}
              </div>
            </section>

            <div className="card" style={{ textAlign: 'center' }}>
              <button type="submit" className="btn btn-accent" style={{ width: '100%' }} disabled={saving}>
                {saving ? '保存中…' : '保存 AI 设置'}
              </button>
            </div>
          </form>
        )}
      </div>
    </aside>
  );
}
