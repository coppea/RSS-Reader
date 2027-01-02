# 03 阅读页

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B1/B2/B3/B4/B5 已迁移（主题挂根 / ArticlePalette 派生 / 页内查找搜索框 / Toast / 文章菜单 Sheet / 列表行与图标块 / 返回键与顶栏按钮）；B6 缺口已迁移（`AppLightbox` 简化版、`AppSegmentedControl`、`AppCapsuleSurface`、`AppIcon`）；B7 完成（mochi 依赖已清零）
> 正文渲染的 HTML/CSS/JS 契约单独见 `10-article-rendering.md`。

## 1. 入口

- `AppRoute.Article(entryId)`（`RssReaderApp.kt:244-262`）→ `ArticleScreen.kt:193`。
- 入参：`initialEntryId, store, imageLoader, clipboardHelper, toast, backTitle, onOpenAiSettings, onOpenFeed, onCreateRuleForFeed, onFeedDeleted, onRegisterVolumeNav`。
- 页面内：`RssWebBridge`（`ArticleScreen.kt:123-190`，`@JavascriptInterface` 8 个回调）、`ArticlePalette`（`ArticlePalette.kt`）、`ArticleHtmlBuilder`（`ArticleHtmlBuilder.kt`）、`SummaryMarkdownHtml`（摘要 Markdown→HTML）。

## 2. 用户可见行为与状态

### 2.1 加载与正文源
- 进入：`detail = state.entryCache[activeEntryId]`；无缓存则 `loadingEntry = true` 并 `store.loadEntry(activeEntryId)`（`:531-555`）；加载成功自动 `store.setEntryState(id, read = true)`（`:545`）。
- 失败：`loadError` → 「加载文章失败」+「重试」（`reloadNonce += 1`，`:550`、`:960`）。
- **单一正文视图**：`sourceMode = resolveArticleBodySource(detail)`（`:226`）——有抽取正文用抽取正文，否则用订阅源内容；`sourceMode` 变化时重置下方滚动/摘要/翻译状态（各 `remember(activeEntryId, sourceMode)`）。
- WebView 只整页加载一次（`documentLoaded`），之后切文章 / 切正文源走 `window.__applyArticle` 原地替换 DOM（`:230-235` 注释；契约见 10）。
- 抽取原文：`extracting` 态「正在抓取原文…」/「加载中…」；`store.extractEntry(d.id)`（`:678`）成功 toast「已抓取原文」，失败「抓取失败」；错误态有「加载失败 / 重试」。
- 顶部加载/错误遮罩文案：`:947`、`:955`、`:960`。

### 2.2 顶栏与 chrome 显隐
- 返回：`MochiBackButton(history = backTitle)`。
- 星标切换：`store.setEntryState(activeEntryId, starred = !isStarred)`（`:1112`）；文案「星标 / 取消星标」，toast「已加入星标 / 已取消星标」，失败「操作失败」。
- 分享：「分享」→ 调系统分享；失败 toast「未能打开分享面板，已复制链接」（`:469`）。
- 打开原文：Custom Tabs；失败「未能打开浏览器，已复制链接」（`:448`）；无链接时「该文章缺少原文链接」（`:472`）。
- WebView 滚动回调 `onScroll(progress, hideBar, atBottom)`（`:153`）驱动 `hideChrome`、`atBottom`；快捷操作栏 `railExpanded` 可收起/展开（「收起快捷操作 / 展开快捷操作」`:1172`）。
- 顶栏 `更多操作`（`:1009`）打开「文章菜单」sheet（`:1264-1350`）：**编辑订阅源**（`:1281`，复用 `FeedEditorSheet`）、**查看订阅源**（`:1295`，`onOpenFeed(AppRoute.ScopedTimeline(feedId…))`）、订阅源分组项、**双语阅读 / 双语翻译**（`:1318-1350`）。
- 底部/侧边快捷操作：`上一篇`（`:1216`）、`下一篇`（`:1240`），到边界 toast「已是第一篇 / 已是最后一篇」（`:514`）。

### 2.3 音量键翻篇（`MainActivity.kt:22-49` + `ArticleScreen.kt:258-260`）
- 进页面时 `onRegisterVolumeNav(handler)` 注册；离开置空。
- `prefs.volumeKeySwitch` 为真时：音量上 = 上一篇，音量下 = 下一篇；`event.repeatCount > 0` 长按重复也交给 handler 判断但不连续切换；`onKeyUp` 对已消费的按键吞掉。

### 2.4 页内查找（`:282-285`、`:811-826`）
- 状态：`findBarOpen / findQuery / findActiveOrdinal / findTotalMatches`。
- 控件：「页内查找」「上一个匹配」「下一个匹配」「关闭查找」；`BackHandler(enabled = findBarOpen)` 先关查找条（`:823`）。
- 触发 WebView 查找 JS；计数由 JS 回传（见 10）。

### 2.5 AI 摘要（`:238-260`、`:801-807`、`:947` 上方浮动面板）
- 状态：`summaryText / summaryModel / summaryLoading / summaryError / summaryExpanded / displaySummaryText / summaryJob / summaryRunToken`。
- 来源：先读 `store.getEntryAiCache(entryId, sourceMode)`（`:557`）；没有则点「总结」→ `store.streamEntrySummary(...)`（`:335`）流式填充；`summaryRunToken` 防旧任务覆盖。
- 文案：加载中；失败「总结失败」（`:363`）；可复制「已复制摘要 / 复制失败」（`:712-713`）；展开/收起；`displaySummaryText` 做打字机式渐变（`summaryText` / `summaryLoading` 变化驱动 `LaunchedEffect`，`:249-258`）。
- 摘要经 `SummaryMarkdownHtml` 渲染再 `buildSummaryUpdateJs` 注入 WebView（`:807`）。

### 2.6 AI 双语翻译（`:261-271`、`:576-587`、`:395`）
- 模式 `AiTranslateMode`：`ORIGINAL`（原文）/ `BILINGUAL`（双语对照）/ `TRANSLATION`（仅译文）（`RssModels.kt:419-425`）。
- 可翻译块来自 WebView 回调 `onBlocksReady(blocksJson)` → `translatableBlocks`；`streamEntryTranslate(...)` 流式。
- 状态文案：无块「当前文章暂无可翻译段落」（`:377`）；已是目标语言「当前文章已是目标语言」（`:423`）；翻译失败「翻译失败」（`:435`）；进度「正在翻译 x/y」、停止后「已停止，已译 x/y」、「已翻译，可切换原文、双语或译文」、「选择下方模式开始翻译」；操作「停止翻译」「重新翻译全文」。
- `autoTrTriggered`：规则自动翻译时只自动触发一次（`:270`）；手动换模式可重新触发。

### 2.7 图片灯箱
- 回调 `onImageClick(urlsJson, index)`（`:142-146`）→ `lightboxUrls / lightboxIndex`，`MochiLightbox` 展示，含「上一张 / 下一张」（`:1441`、`:1458`）。
- `onImageFallback(host)`（`:147-151`）→ `store.reportImgHost(host)`（`:626`）。

### 2.8 下拉打开原文 / 上拉提示（10 文档描述 JS 侧）
- 回调 `onPullOpenHaptic()`（触感）、`onPullOpenOriginal()`（打开原文）、`onRetryExtract()`（例如正文源失败后的重试）。

## 3. 数据与副作用

- 读：`state.entryCache`、`state.entryStateOverrides`（经 `withStateOverride`）、`state.prefs.volumeKeySwitch`、`state.articleNavIds`（上下篇顺序，来自 `store.setArticleNavIds`）。
- 写：`store.loadEntry`、`store.extractEntry`、`store.setEntryState`、`store.streamEntrySummary`、`store.streamEntryTranslate`、`store.getEntryAiCache`、`store.reportImgHost`。
- 持久化：AI 结果缓存到本地 `ai_results`（服务端）/ 本地 `getAiCache`；阅读进度无持久化。
- **流式请求并发**：`summaryJob`、`translateJob` 在切文章 / 重开时须取消（`AGENTS.md` #4：切文章时中止旧请求）。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `ArticleScreen.kt`（主） | `MochiBackButton`、`MochiBarIconButton`、`MochiIconButton`、`MochiButton`/`MochiButtonDefaults`/`MochiButtonStyle`、`MochiSearchBar`（页内查找）、`MochiSegmentedControl`/`MochiSegmentedDefaults`（双语模式）、`MochiCapsule`/`MochiCompactSurface`、`MochiSheet`/`MochiSheetHeader`/`MochiSheetContent`（文章菜单）、`MochiListSection`/`MochiListRow`/`MochiListIconTile`/`MochiListLeadingStyle`、`MochiEmptyState`、`MochiActivityIndicator`、`MochiLightbox`、`MochiLucideIcon`、`MochiMotionTokens`、`MochiToastState`、`MochiTheme` | B2/B3/B4/B5/B6 |
| `FeedEditorSheet.kt`（复用） | 见 `04-feeds-groups.md` | B2/B3/B4 |
| `ArticlePalette.kt` | 无 Mochi 符号；27 个 CSS 变量手写色值（B1 改由 `MiuixTheme.colorScheme` 派生） | B1 |

## 5. 验收项

**单测（已有，须保持绿）**
- `ArticleApplyTest`：`buildDocumentCarriesBaseAndRenderKeyForLoadGuard`、`buildDocumentOmitsBaseAndRenderKeyWhenAbsent`、`buildApplyArticleJsEmitsEscapedJsonPayload`、`buildApplyArticleJsOmitsPullHandlesAndUsesEmptyHintWhenNoUrlOrBody`。
- `SummaryMarkdownHtmlTest`：4 条（段落/粗体/标题/列表/代码/引用/转义/安全链接/摘要 JS 构建）。
- `SseParserTest.parsesEventsMultiLineDataCommentsAndEofFlush`。
- `RssModelsAndHtmlTest`：`resolvesSingleViewArticleBodyWithoutDefaultViewPreference`、`hidesExtractWarningWhenExtractedBodyIsShown`、`checksEditableFeedAndFormatsFindMatchCounter`。

**真机手工（K90）**
- 进入阅读页自动标已读；返回列表该行变已读且未读数 -1。
- 连续上下篇（按钮 + 音量键）：正文原地替换无白屏；滚动位置复位；灯箱索引重置；摘要/翻译状态重置；到首/尾提示正确。
- 抽取原文：提示「正在抓取原文…」→「已抓取原文」；正文源切换后重置状态。
- AI 摘要：首次流式输出、复制摘要、展开/收起、取消后旧任务不回写。
- AI 翻译：三种模式切换、进度 x/y、停止/重新翻译、无块/已是目标语言提示。
- 页内查找：打开→输入→上/下一个→关闭；返回键先关查找条。
- 图片点击灯箱上一张/下一张；图片加载失败上报后重载恢复正常（`/img` 代理回退）。
- 分享/打开原文失败路径有 toast 且不崩（禁用浏览器场景用手工模拟）。
- 深色/浅色切换后正文配色即时更新（`ArticlePalette` 派生自主题后，B1 之后必测）。

**迁移期不可改变的行为约束**
- JS bridge 方法名/参数/顺序不变（`onImageClick/onImageFallback/onScroll/onBlocksReady/onPullOpenHaptic/onPullOpenOriginal/onRetryExtract/onSummaryAction`）。
- WebView 常驻 + 首篇 `buildDocument`、后续 `__applyArticle` 原地替换的机制不变。
- 音量键开关语义（上=上一篇、下=下一篇、长按不连切）不变。
- 摘要/翻译任务在切篇时必须取消旧 Job（竞态用 runToken 兜底）。
- 灯箱换 `MochiLightbox` 时为缺口自建（B6），不得改交互（点击图片进入、左右切换、关闭手势）。
