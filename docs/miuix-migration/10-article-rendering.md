# 10 正文渲染契约（HTML / CSS / JS）

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B1 已迁移（`ArticlePalette` 改由 miuix 色槽派生，27 个变量名不变）；其余契约冻结

## 1. 入口

- `ArticleHtmlBuilder.kt`（对象 `:17`）：`installAssets(css, js)` `:25`、`escapeHtml` `:43`、`rewriteRelativeProxyUrls` `:59`、`resolveTopInsetDp` `:67`、`resolveStatusFadeDp` `:73`、`jsonString` `:76`、各片段构建 `:100-172`、`buildDocument` `:174`、`buildApplyArticleJs` `:249`、`buildStyleUpdateJs` `:272`、`buildSummaryUpdateJs` `:293`。
- 资源：`android/app/src/main/assets/article/article.css`（584 行）、`article.js`（1022 行）；Kotlin 侧常量 `buildStyleUpdateJs` 的 `:root` 变量与 `ArticlePalette.cssVars()` 同源（`ArticlePalette.kt`）。
- 颜色唯一来源：`ArticlePalette.of(isDark)`（`ArticlePalette.of(isDark)` 的 `Dark` / `Light` 两套，27 个变量）。
- 调用方：`ArticleScreen.kt`（WebView 加载与 `evaluateJavascript`，见 03）。

## 2. 契约内容（迁移期不可破坏）

### 2.1 HTML 文档 `buildDocument`
- 入参（`ArticleHtmlBuilder.kt:174-189`）：`entry, bodyHtml, serverBase, isDark, showExtractWarn, fontSizeSp=16, lineHeight=1.75f, topInsetDp=112, bottomInsetDp=112, statusFadeDp=56, baseUrl, renderKey`。
- `:root` 变量 = `ArticlePalette.of(isDark).cssVars()` 全部 27 个 + `--status-fade` + `--top-inset` + `--bottom-inset` + `--fs` + `--lh`（CSS 侧共 32 个自定义属性）。
- 片段：标题（`buildTitleHtml`）、元信息（`buildMetaHtml`）、规则命中（`buildRuleHitHtml`）、抽取警告（`buildExtractWarnHtml`，默认条件 `extractionStatus == "failed" && extractionError 非空`；有抽取正文时隐藏，单测 `hidesExtractWarningWhenExtractedBodyIsShown`）、正文（`buildBodyHtml`，相对图片 URL 经 `/img` 代理重写）、顶部下拉区（`buildPullRefreshTopHtml`：有原文链接才有）、底部上拉区（`buildPullFooterHtml`）。
- `base` 标签：`baseUrl` 非空才输出 `<base id="article-base" …>`；`renderKey` 非空才在 `<html>` 上输出 `data-render-key`（供 WebView 加载守卫判定当前文档是否匹配，单测 `ArticleApplyTest.buildDocumentCarriesBaseAndRenderKeyForLoadGuard` / `…OmitsBaseAndRenderKeyWhenAbsent`）。

### 2.2 原地切篇 `buildApplyArticleJs`
- 输出：`window.__applyArticle && window.__applyArticle({baseUrl, titleHtml, metaHtml, ruleHitHtml, warnHtml, bodyHtml, pullTopHtml, pullFooterHtml});`（JSON 经 `jsonString` 转义）。
- 首次进页整页 `buildDocument`；此后切文章/切正文源都走 `__applyArticle` 原地替换 DOM（`ArticleScreen.kt:230-235`）。
- 单测：`buildApplyArticleJsEmitsEscapedJsonPayload`、`buildApplyArticleJsOmitsPullHandlesAndUsesEmptyHintWhenNoUrlOrBody`。

### 2.3 样式热更 `buildStyleUpdateJs`
- 输出 IIFE，逐条 `r.setProperty('--xxx', value)` 写 `document.documentElement.style`：27 个 palette 变量 +（可选）`--top-inset / --bottom-inset / --status-fade` + 必写 `--fs`、`--lh`。
- **`ArticlePalette` 迁移（B1）**：只改 27 个变量的**取值来源**（从手写 hex 改成 `MiuixTheme.colorScheme` 派生），变量名、数量、CSS 选择器、`buildStyleUpdateJs` 结构不变；`ArticlePalette.Dark/Light` 两个入口保持存在（或改为纯函数 `paletteOf(colorScheme)`，但 `cssVars()` 键集合必须完全一致）。

### 2.4 摘要推送 `buildSummaryUpdateJs`
- 输出：`window.__applyAiSummary && window.__applyAiSummary({expanded, loading, error, model, html});`
- `html` = `SummaryMarkdownHtml.toHtml(markdown)`（段落/粗体/标题/列表/代码/引用/斜体/删除线/链接；转义 HTML、拦截不安全链接）。
- 单测：`SummaryMarkdownHtmlTest` 4 条 + `buildsSummaryUpdateJsWithEscapedHtml`。

### 2.5 翻译推送（`ArticleScreen.kt:298-320`）
- `window.__applyTranslation(...)`、`window.__applyTranslationTitle(...)`、`window.__applyTranslationBlock(...)` 逐块写入译文；模式切换与进度状态在 Kotlin 侧（03 §2.6）。

### 2.6 JS → 原生 8 个桥回调（`ArticleScreen.kt:123-190`）
`onImageClick(urlsJson, index)`、`onImageFallback(host)`、`onScroll(progress, hideBar, atBottom)`、`onBlocksReady(blocksJson)`、`onPullOpenHaptic()`、`onPullOpenOriginal()`、`onRetryExtract()`、`onSummaryAction(action)`。
- 方法名、参数顺序与类型、主线程派发（`Handler(Looper.getMainLooper())`）不变；改名/删参 = 破坏契约。
- `article.js` 中调用的原生对象名以 `ArticleScreen` 实际 `addJavascriptInterface` 注册名为准（迁移时检查 `ArticleScreen` WebView 设置处，不在本文档引用）。

### 2.7 JS 全局入口（`article.js`）
`window.__applyArticle`、`window.__applyAiSummary`、`window.__applyTranslation`、`window.__applyTranslationTitle`、`window.__applyTranslationBlock`。
- 另有页内查找、灯箱索引、下拉/上拉提示、滚动进度上报等由 JS 内部驱动；任何对 `article.js` 的修改都需要 `ArticleApplyTest` + 真机回归（见 03）。

## 3. 数据与副作用

- 无持久化；纯渲染层。`ArticlePalette` 是唯一颜色来源；`ArticleHtmlBuilder` 不持有状态（`cachedCss/cachedJs` 为进程内缓存）。
- `RssApplication.kt:14` 启动时调用 `ArticleHtmlBuilder.installAssets(css, js)` 注入 assets 内联内容；纯 JVM 单测未注入时 `readFallback`（`ArticleHtmlBuilder.kt:34`）从源码目录回退读取。

## 4. 当前用到的 Mochi 组件

**无。** 本域不引用 Mochi；唯一关联是 `ArticlePalette` 手写色值将改由 `MiuixTheme.colorScheme` 派生（B1）。

## 5. 验收项

**单测（已有，须保持绿）**
- `ArticleApplyTest`（4 条，见上）。
- `SummaryMarkdownHtmlTest`（4 条）。
- `RssModelsAndHtmlTest`：`formatsRelativeTimeAndBuildsSafeHtml`、`resolvesSingleViewArticleBodyWithoutDefaultViewPreference`、`hidesExtractWarningWhenExtractedBodyIsShown`。
- `SseParserTest`（流式事件解析，AI 摘要/翻译共用）。

**迁移后新增验收（B1 专项）**
- `ArticlePalette.cssVars()` 键集合与迁移前完全一致（27 个）；`article.css` 用到的 32 个自定义属性一个不少。
- 浅色/深色两套 palette 均无透明/空值；主要文本对比度 ≥ 4.5:1（正文 fg 对 bg、muted 对 bg 目测复核）。
- 深浅色切换（系统切换或强制）后正文即时换色、不闪白、不丢滚动位置。
- 代码块/引用/链接/警告/规则命中/摘要卡片/翻译块 在深色与浅色下均可读，无「白底白字」。

**迁移期不可改变的行为约束**
- HTML 结构（`<base id="article-base">`、`data-render-key`、类名、id）不变。
- 5 个 JS 全局入口名与 payload 字段名（`baseUrl/titleHtml/metaHtml/ruleHitHtml/warnHtml/bodyHtml/pullTopHtml/pullFooterHtml`；`expanded/loading/error/model/html`）不变。
- 8 个桥回调签名不变；主线程派发不变。
- `ArticleHtmlBuilder` 公开函数签名不变；`buildStyleUpdateJs` 的 JS 形状（`setProperty` 逐条）不变。
- `article.css` 的 32 个 CSS 自定义属性名不变。
