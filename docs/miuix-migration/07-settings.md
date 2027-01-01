# 07 设置体系

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B1/B2/B3/B4/B5 全部已迁移（`defaultTextStyles` 挂根；文本行 / 选择行 / Switch；Toast / 确认弹窗 / 加载指示；列表分组 / 行 / 按钮 / 图标块 / 状态标签；顶栏返回与页面骨架；`CompactSettingsTextStyles` 已删）；B6 图标已迁移（`AppIcon`；`AppEmptyState` 本页未用）；B7 完成（mochi 依赖已清零）

设置首页 + 7 个设置子页（服务器连接 / 阅读与交互 / AI 总结与翻译 / 离线缓存与同步 / 文章留存与清理 / OPML 订阅迁移 / 版本与更新），另有规则列表与规则编辑页（见 `06-rules-engine.md`）。「版本与更新」细节见 `09-updater.md`。

## 1. 入口

- 首页 Tab 2「设置」→ `RssReaderApp.kt:198-210` → `SettingsScreen.kt:65`。
- 子页路由（均在 `RssReaderApp.kt`）：
  - `ServerSettings`（`:264`）→ `ServerSettingsScreen.kt:24`
  - `ReadingSettings`（`:273`）→ `ReadingSettingsScreen.kt:16`
  - `AiSettings`（`:313`）→ `AiSettingsScreen.kt:40`
  - `Rules`（`:322`）→ 见 `06`
  - `CacheSyncSettings`（`:280`）→ `CacheSyncSettingsScreen.kt:28`
  - `RetentionSettings`（`:288`）→ `RetentionSettingsScreen.kt:29`
  - `OpmlSettings`（`:296`）→ `OpmlSettingsScreen.kt:18`
  - `UpdateSettings`（`:304`）→ `UpdateSettingsScreen.kt:27`（`09`）
- 共用骨架：`core/ui/FeatureSettingsScaffold.kt`（`FeatureSettingsScaffold` = `MochiCompactTitleScaffold` + 内容包 `MochiHostTheme(CompactSettingsTextStyles)` + `contentSpacing = 18.dp`；`SettingsErrorRow` = 错误/重试行）；`feature/rss/SettingsFormSupport.kt`（`SettingsFormState`、`rememberSettingsFormState:43`、`SettingsFormScaffold:47`、`SettingsFormError:70`、`SettingsLeaveGuard:82`）；`core/ui/UnsavedChangesGuard.kt`（`UnsavedChangesLeaveGuard:28`、`Modifier.blockSwipeBack():64`）。

## 2. 用户可见行为与状态

### 2.1 设置首页 `SettingsScreen`
- 分组结构（`SettingsScreen.kt`）：
  - **连接**（`:141`）：`服务器连接`（`:143`）——摘要随配置变化：`已连接` / `未连接` / `正在读取服务器配置…` / `填写地址与 Token 后可开始阅读`（`:148-165`）。
  - **阅读与内容**（`:209`）：`阅读与交互`（`:211`）；`AI 总结与翻译`（`:219`，尾部 `已配置 / 未配置`）；`内容规则`（`:237`，尾部 `N 条启用` / `x/y 启用`）。
  - **数据**（`:247`）：`离线缓存与同步`（`:249`）；`文章留存与清理`（`:263`，尾部 `可清理 N 篇` / `不自动清理` / `保留 N 天`）；`OPML 订阅迁移`（`:263`）。
  - **关于**（`:272`）：`版本与更新`（`:274`）。
- 摘要刷新：进入/恢复时 `store.refreshSettingsSummaries()`（`RssStore.kt:982`）→ 失败提示「部分设置摘要读取失败，点此重试」（`:177`），重试成功「设置摘要已更新」/ 失败「读取失败」（`:193-195`）。
- 行尾文本统一走 `MochiListTrailingValue`（`SettingsScreen.kt:38` 注释：带副标题的行不能用 `value`）。

### 2.2 服务器连接 `ServerSettingsScreen`
- 说明：「公网地址仅支持 https://，本机或内网可使用 http://。Token 仅加密保存在本机 Android Keystore 中。」（`:103`）
- 字段：**地址**（`:106`）、**Token**（`MochiListTextFieldRow`）；脏状态：输入与已保存配置（trim 口径）不一致时保存按钮才可点、离开需确认（`:40`）。
- 操作：**保存**（`保存中 / 保存`，`:94`）→ 成功 toast「已保存服务配置」并 `onSaved()` 返回；失败「保存失败」。**测试连接**（`:126`，进行中「正在测试连接…」）：成功「连接成功 / N 个订阅源，M 篇未读」；Token 问题「Token 验证未通过 / 连接成功，但 Token 验证未通过 / Token 验证失败」；其他「连接失败」。
- **清空本地配置**（`:136`）→ 确认「清空服务配置？」+「将删除本机安全存储的服务器地址、Token 以及本地文章缓存。」+「取消 / 清空」→ 成功「已清空配置」，失败「清空失败」。

### 2.3 阅读与交互 `ReadingSettingsScreen`
- 说明「所有阅读与交互偏好均即时生效并自动保存在本机。」（`:30`）
- 三项：**默认打开视图**（`未读 / 全部`，`:33`）、**列表显示缩略图**（Switch，`:42`）、**音量键上下切换**（Switch，说明「阅读时按音量上键切换上一篇，音量下键切换下一篇」，`:53-54`）。
- 无保存按钮：每项变更即 `store.updatePrefs` 落盘。

### 2.4 AI 总结与翻译 `AiSettingsScreen`
- 加载：`正在读取 AI 配置…`（`:175`）；失败「读取 AI 配置失败」（`:116`）；保存成功「已保存 AI 配置」（`:140`），失败「保存失败」（`:146`）。
- **总结通道（OpenAI 兼容）**（`:181`，说明「多个模型可用英文逗号分隔，调用失败时服务端会自动顺延回退。」）：接口（`:185`）、API Key（`:199-201`：`保存后将清空已存 Key`、`已保存：{preview}`、`留空保持不变`）、模型（`:206`）、提示词（可选附加总结要求，`:212-215`）、`摘要补充背景知识`（Switch，`:218-219`）；`保存并测试总结通道`（`:228`）→「总结通道正常 / 总结通道失败 / 测试失败」。
- **翻译通道**（`:272`，说明「默认使用 B 站免费 Index-Translate-9B 接口，无需 API Key。」）：服务来源（`B站免费 / 复用总结 / 自定义`，`:27`）、翻译模型（`:292`；B 站预置 `Index-Translate-9B（均衡）/ 2B（极速）/ 35B-A3B（高质量）`，`:30-32`）、Key（可选，`:315-316`）、目标语言（`简体中文 / 繁體中文 / 日本語`，`:35`）、默认样式（`双语对照 / 仅译文`，`:37`）；`保存并测试翻译通道`（`:340`）→「翻译通道正常 / 翻译通道失败」。
- 清空 Key 交互：页面右上角「保存」前生效；`清空已存总结 Key / 清空已存翻译 Key` 与 `撤销清空…`（`:385-399`）→ 确认弹窗（`:416-422`）。
- 未保存修改离开保护同上（`SettingsFormScaffold`）。

### 2.5 离线缓存与同步 `CacheSyncSettingsScreen`
- 说明「弱网或离线时自动读取本地 SQLite 缓存，操作队列会在联网后自动回传服务端。」（`:55`）
- 统计行：**已缓存正文**（`摘要 N 篇，AI 结果 M 条`，`:58-59`）、**待同步离线操作**（`N 条` / `已同步`，`:65-66`）、**本地数据库大小**（`:69`）。
- 配置：**后台同步频率**（`关闭 / 每 1 小时 / 每 2 小时 / 每 6 小时`，`:73`，变更即重排 WorkManager，见 `08`）、**正文缓存上限**（`100 / 200 / 500 篇`，`:82`）、**仅 Wi-Fi 后台预缓存**（Switch，`:91`）。
- 操作：**立即同步并预缓存未读**（`:102`，进行中「正在同步并预缓存…」）→ 成功「同步完成 / 回传 N 条操作，新缓存 M 篇正文」，失败「同步失败」（`:113-117`）。
- **清空本地正文缓存**（`:128`）→ 确认「清空本地正文缓存？+ 将清除已下载到本地的文章正文与 AI 缓存，不会影响服务端数据及待同步操作队列。」→「已清空本地正文缓存」（`:149`）。

### 2.6 文章留存与清理 `RetentionSettingsScreen`
- 说明「自动清理仅删除超期且未加星标的旧文章，星标文章永久保留。」（`:59`）
- 统计：**可清理旧文章**（`N 篇`）+ `上次清理：{relativeTime}`（`:62-63`）。
- **文章保留天数**（`:71`）：选项 `保留 30/60/90/180/365 天`、`永久保留`（`:26`）；保存成功「已设为保留 N 天 / 已设为永久保留」，失败「保存失败」（`:80-82`）。
- **立即清理过期未星标文章**（`:90`，进行中「正在清理…」）：天数为 0 时提示「请先选择大于 0 的保留天数」（`:96`）；否则确认「清理过期文章？/ 将立即删除超过当前留存天数且未加星标的旧文章，星标文章不受影响。」→ 成功「已清理 N 篇旧文章 / 剩余 M 篇」，失败「清理失败」（`:108-123`）。

### 2.7 OPML 订阅迁移 `OpmlSettingsScreen`
- 说明「可通过标准 OPML 文件批量导入或备份订阅源列表。」（`:74`）
- **导入 OPML 文件**（`:77`）：文件选择 → 成功「OPML 导入完成 / 新增 N，跳过 M」；读文件失败「无法读取 OPML 文件」；服务端失败「OPML 导入失败」。
- **导出 OPML 文件**（`:83`）：成功「已导出 OPML 文件」；写文件失败「写入文件失败」；其他「导出失败」。

## 3. 数据与副作用

- `ReaderPrefs`（`RssModels.kt:449-464`，prefs 文件 `rss_reader_prefs_v1`，键见 `RssStore.kt:1627-1637`）：`showThumbnails`、`defaultFilter`、`volumeKeySwitch`、`bgSyncIntervalHours`（`0/1/2/6` 夹取，`RssStore.kt:228`）、`offlineWifiOnly`、`offlineMaxArticles`（`100/200/500` 夹取）、`updateProxyCustomUrl`。写入口：`store.updatePrefs`（`RssStore.kt:354`）。
- 服务器配置：`store.saveConfig/clearConfig/testConnection`（`RssStore.kt:292/316/372`）；密钥经 `SecretStore`（Android Keystore）。
- 摘要：`store.refreshSettingsSummaries`（`:982`）、`loadRetention`（`:879`）/`saveRetentionDays`（`:886`）/`purgeExpired`（`:893`）、`loadAiSettings`（`:968`）/`saveAiSettings`（`:975`）/`testAiChannel`（`:1006`）。
- 缓存/同步：`store.refreshCacheStats`（`:278`）、`flushPendingMutations`（`:384`）、`prefetchUnreadContents`（`:404`）、`clearLocalCache`（`:431`）；后台同步排程 `SyncScheduler.schedule`（`SyncScheduler.kt:14`），详见 `08`。
- OPML：`store.importOpml`（`:866`）/`exportOpml`（`:873`）。
- 页面进入/恢复时的摘要刷新（`SettingsScreen` 加载态、失败重试）保持。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `SettingsScreen.kt` | `MochiListSection`、`MochiListRow`、`MochiListIconTile`、`MochiListLeadingStyle`、`MochiListStatusChip`、`MochiListTrailingValue`、`MochiLucideIcon`、`MochiToastState` | B4/B6 |
| `core/ui/FeatureSettingsScaffold.kt` | `MochiCompactTitleScaffold`、`MochiHostTheme`、`MochiTheme`、`MochiListSection`、`MochiListRow`、`MochiListIconTile`、`MochiListLeadingStyle`、`MochiLucideIcon` | B5/B4/B1 |
| `core/ui/MochiListTrailingValue.kt` | `MochiListRow`（`SettingsErrorRow` 复用）、`MochiListTrailingValue` | B4 |
| `SettingsFormSupport.kt` | `MochiBackButton`、`SettingsFormState`（纯状态） | B5 |
| `ServerSettingsScreen.kt` | `MochiBarButton`、`MochiListSection`、`MochiListButton`、`MochiListTextFieldRow`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiToastState` | B2/B3/B4/B5 |
| `ReadingSettingsScreen.kt` | `MochiBackButton`、`MochiListSection`、`MochiListRow`、`MochiListPickerRow`、`MochiSwitch` | B2/B4/B5 |
| `AiSettingsScreen.kt` | `MochiBarButton`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListTextFieldRow`、`MochiListPickerRow`、`MochiSwitch`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiToastState` | B2/B3/B4/B5 |
| `CacheSyncSettingsScreen.kt` | `MochiBackButton`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListPickerRow`、`MochiListTrailingValue`、`MochiSwitch`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiToastState` | B2/B3/B4/B5 |
| `RetentionSettingsScreen.kt` | 同上（无 Switch） | B2/B3/B4/B5 |
| `OpmlSettingsScreen.kt` | `MochiBackButton`、`MochiListSection`、`MochiListButton`、`MochiToastState` | B3/B4/B5 |

## 5. 验收项

**单测（已有，须保持绿）**
- `BaseUrlTest`：`acceptsHttpsAndLocalHttp`、`rejectsPublicHttpAndInvalidInputs`。
- `StartupConfigTest`：`deferredSecretLoadResolvesSavedConfigOffConstructor`、`saveConfigDuringDeferredSecretLoadIsNotOverwritten`。
- `SecretStoreContractTest`（Keystore 加解密契约）。
- `RssClientIntegrationTest.exercisesAiSettingsCacheAndStreamingSuccessAndErrors`。
- `RssStoreTest`、`RssModelsAndHtmlTest.parsesPhase2AiRulesRetentionAndOpmlShapes`。

**真机手工（K90）**
- 设置首页：四组结构完整；四类摘要（连接/规则/留存/AI）正确；摘要失败时出现重试行并可重试。
- 文字层级：设置体系收紧一档的观感（B1 改用 `defaultTextStyles` 后复核，不出现「标题/副标题/脚注」层级错乱）。
- 服务器连接：保存成功/失败、测试连接 5 种结果、清空配置确认、脏状态离开确认、token 仅 Keystore。
- 阅读与交互：三项即时生效并重启后仍保留。
- AI：加载/读取失败/保存/测试两个通道；清空 Key 需保存后生效、可撤销清空；未保存离开确认。
- 缓存与同步：统计四项正确；改频率后 WorkManager 生效；立即同步结果文案；清空内容缓存确认。
- 留存：6 个选项；设为 0 时清理提示；清理确认与结果文案。
- OPML：导入成功/读文件失败；导出成功/写失败。
- 所有子页：返回标题正确；dirty 时返回弹确认且右滑被禁。

**迁移期不可改变的行为约束**
- 设置项落盘键名（`RssStore.kt:1627-1637`）与取值夹取范围不变——**换 UI 不换 prefs**。
- 文案与校验口径（trim）、确认弹窗文案不做简化。
- 错误必须可重试（`SettingsErrorRow` / `SettingsFormError` 语义）。
- 设置页「紧凑文字」只允许通过 `defaultTextStyles` 全局表达，不再逐页包 `MochiHostTheme`。
