# 04 订阅源与分组管理

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B2/B3/B4/B5 已迁移（文本行 / 开关 / Toast / 操作面板 Sheet / 删除确认弹窗 / 列表行·分组·图标块·折叠行 `MiuixListDisclosure` / 懒加载骨架与分组 DSL / 返回键与顶栏按钮）；B6 缺口已迁移（`AppSwipeRow`、`AppEmptyState`、`AppSuggestionField`、`AppIcon`）；B7 完成（mochi 依赖已清零）
> OPML 迁移动线（`OpmlSettingsScreen`）归在 `07-settings.md`，这里只在相关处提及。

## 1. 入口

- 首页 Tab 1「订阅」→ `RssReaderApp.kt:182-196` → `FeedsScreen.kt:71`（入参：`store, toast, listState, onOpenScopedTimeline, onOpenSearch, onOpenServerSettings, onCreateRuleForFeed, onCreateRuleForGroup, onOpenRules`）。
- 新增/编辑订阅源：`FeedEditorSheet.kt:39`（add 模式 / edit 模式由传入的 `FeedDto?` 决定）。
- 订阅源/分组的二级列表：`ScopedTimelineScreen`（路由 `AppRoute.ScopedTimeline(feedId?, group?, filterWire?, title)`，共用件见 `02`）——**本页所有「进入某源/某组」都 push 到该路由**。
- 组内重命名/解散：`FeedsScreen.kt:674`（重命名弹窗）、`:792`（解散确认）。

## 2. 用户可见行为与状态

### 2.1 顶区入口
- 顶栏：标题「订阅」（`:206`）+ 操作「添加订阅源」（`:217`，注入 `FeedEditorSheet`）。
- 功能入口卡片（`MochiListSection`/`MochiListRow` 形态）：**星标文章**（`:265` → `ScopedTimeline(filterWire = starred)`）、**搜索文章**（`:285` → `AppRoute.Search`）。
- 未配置：`!config.isReady` →「尚未连接 RSS 服务」+「配置服务器地址与 APP_TOKEN 后即可管理订阅源。」+「前往配置服务器」（`:247-252`）。
- **需要关注** section（`:307-345`）：仅当有 `lastError` 非空的源；标题「需要关注（N）」+ 展开/收起（「点此收起 / 有订阅源更新异常，点此展开」）；行尾「异常」状态 chip。
- 来源清单：`MochiLazyCompactTitleScaffold` + `MochiListSection` 分组卡片；一次性提示「左滑订阅源可刷新、编辑、删除；长按订阅源或分组、或点分组右侧菜单可查看更多操作。」（`:403`）；订阅总数「N 个订阅源」（`:420`）。
- 空态（无订阅源，`:365-390`）：「暂无订阅源」+ 说明（右上角加号添加，或在设置→OPML 导入）；按钮「导入示例订阅源」→ 进行中「正在导入示例源…」；成功 toast「示例源已导入 / 新增 N 个，跳过 M 个」，失败「导入失败」。

### 2.2 分组（按 `groupName` 分组，`DEFAULT_FEED_GROUP = "默认"`，排序见 `FeedGroupingTest`）
- 组头：组名 + 未读数（`$groupUnread 未读`，`:436`）+ 组菜单按钮（`MochiPageMenuHost`，`分组操作` `:444`、`:643`）；点组头 → `查看全部文章`（`:470`，push `ScopedTimeline(group=…)`）；可展开/收起（`:422` `已展开/已收起`）。
- 组操作（`:674-708`）：**重命名分组**、**分组全部标为已读**、**解散分组**、**为此分组新建内容规则**（`onCreateRuleForGroup`）。
- 重命名弹窗（`:751-778`）：输入组名 → 保存（`保存中 / 保存`）；校验文案：「分组名称不能为空」「新名称与原分组相同」「「默认」是保留分组名，请换一个名称」「已存在同名分组」；成功 toast「已重命名分组」，若 `res.rulesFailed > 0` 追加「N 条分组规则未能同步更新」；失败「重命名失败」。
- 解散确认（`:792-798`）：「解散分组「X」？」+ 说明（源移到「默认」，源和文章不删除；分组专属规则不自动删除）+「取消 / 解散」；成功「已解散分组 / 已将 N 个订阅源移到「默认」」，失败「解散失败」。

### 2.3 订阅源行
- 展示：标题、分组、未读（`$unread 未读`，`:519`）、状态文案（`错误：{lastError}`「已暂停定时更新」`更新于 {relativeTime}`，`:487-489`）+ 状态 chip（`MochiListStatusChip`，异常/正常）。
- 点击行 → `onOpenScopedTimeline(ScopedTimeline(feedId, title))`。
- **左滑**（`MochiSwipeRow` + `MochiSwipeAction`，`:132-155`）：**删除**（带确认）、**编辑**、**刷新**。刷新结果统一由 `formatFeedRefreshResult`（`TimelineShared.kt:44-48`）出 toast：刷新失败 / 暂无更新 / 新增 N 篇 / 已是最新。
- **长按行 / 行菜单**（`FeedActionSheet`，`:550-626`）：标题「订阅源操作」+ 源名，操作：**编辑订阅源**、**刷新此订阅源**、**全部标为已读**、**内容规则**（子项：**为此源新建内容规则** → `onCreateRuleForFeed(feedId)`；**管理全部内容规则** → `onOpenRules`）、**删除此订阅源**（确认弹窗见 `02` / `TimelineShared.ConfirmDeleteFeedDialog`）。删除成功 toast「已删除订阅源」，失败「删除失败」（`:822-823`）。

### 2.4 新增/编辑订阅源 `FeedEditorSheet`
- 顶部：「添加订阅源」/「编辑订阅源」+「保存」（`保存中 / 保存`）+「关闭」（`:129-140`）。
- 基本信息（`:152`）：**地址**（必填；占位 `https://example.com/feed.xml 或 rsshub://路由`，`:161`；空 → 提示「请填写订阅源地址」`:88`）、**名称**（留空自动读取；占位「订阅源备注名称」）、**分组（默认）**（选择器，默认分组名「默认」`:59`）。
- 高级选项（`:199`）：**走海外代理/中继**（`use_proxy`，副标题「适用于国内直连超时的源」）、**自动抓取原文**（「新文章入库时提前抓取正文，只对之后入库的文章生效」）、**启用定时更新**。
- 内容规则区（仅编辑态，`:240-253`）：**为此源新建内容规则**（→ `onCreateRuleForFeed`）、**删除此订阅源**。
- 保存：成功 toast「已添加订阅源」/「已保存订阅设置」（`:115`）；失败「保存失败」（`:120`）。删除成功「已删除订阅源」/ 失败「删除失败」（`:274`、`:279`）。
- 地址建议：`MochiSuggestionField`（对 RSSHub 路由给出补全建议，见符号表）。

## 3. 数据与副作用

- 读：`RssUiState.feeds`、`groups`（`RssStore.kt:105-109` 派生字段：去空白、去重、`sorted`；`FeedGroupingTest` 锁中文排序与「默认」末位）、`config.isReady`。
- 写（`RssStore`）：`reloadFeeds`（`:582`）、`refreshSingleFeed`（`:798`）/`refreshScope`（`:771`）、`createFeed`（`:812`）、`updateFeed`（`:832`）、`deleteFeed`（`:846`）、`seedDefaultFeeds`（`:856`）、`renameGroup`（`:1529`）、`dissolveGroup`（`:1586`）、`markAllRead(feedId?, group?)`（`:1406`）。
- API（`RssClient.kt`）：`getFeeds`(61)、`createFeed`(68)、`updateFeed`(95)、`deleteFeed`(121)、`refreshFeed`(129)、`refreshAllFeeds`(141)、`seedDefaultFeeds`(153)。
- 失败路径 toast 全部有出口（AGENTS.md #4）；删除/解散/重命名是破坏性操作，确认弹窗期间不可重复提交。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `FeedsScreen.kt` | `MochiLazyCompactTitleScaffold`、`MochiBarButton`、`MochiBarIconButton`、`MochiButton`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListIconTile`、`MochiListLeadingStyle`、`MochiListStatusChip`、`MochiListTrailingValue`、`MochiListTextFieldRow`、`MochiCompactSurface`、`MochiEmptyState`、`MochiActivityIndicator`、`MochiPageMenuHost`、`MochiSheet`/`MochiSheetHeader`/`MochiSheetContent`、`MochiSwipeRow`、`MochiSwipeAction`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiLucideIcon`、`MochiTheme`、`MochiToastState` | B4/B5/B3/B6/B2 |
| `FeedEditorSheet.kt` | `MochiSheet`/`MochiSheetHeader`/`MochiSheetContent`/`MochiSheetState`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListTextFieldRow`、`MochiSuggestionField`、`MochiListDisclosure`、`MochiSwitch`、`MochiBarButton`、`MochiBarIconButton`、`MochiLucideIcon`、`MochiToastState` | B2/B3/B4/B5 |
| `ScopedTimelineScreen.kt`、`TimelineShared.kt`、`TimelineEntryRows.kt` | 见 `02`（同一批共用件） | B3/B4/B6 |

## 5. 验收项

**单测（已有，须保持绿）**
- `FeedGroupingTest`：`blankAndPaddedGroupNamesFallBackAndTrim`、`groupsAreSortedByChineseCollationAndDefaultStaysLast`、`onlyDefaultGroupKeepsItsPosition`、`groupFilterChipsPutAllFirstInGroupOrderAndSumUnread`。
- `RssClientIntegrationTest.exercisesAllFeedRuleMaintenanceAndTimelineEndpoints`（feeds/rules 维护端点全链路）。
- `RssStoreTest`（store 分组的读写/离线行为）。

**真机手工（K90）**
- 未配置进入：引导页 + 按钮可跳转。
- 添加订阅源：必填校验、RSSHub 路由输入、新建后出现在默认分组；编辑：改名/分组/高级选项保存生效；保存中按钮禁用防重复提交。
- 左滑行三动作（刷新/编辑/删除）顺序与语义正确；删除有确认且成功后行消失、未读数更新。
- 长按行菜单 5 项均可跳转/执行；长按组头与组右侧菜单等价。
- 重命名分组四条校验文案逐一触发；解散分组确认说明正确，源落到「默认」。
- 「需要关注」section 展开/收起；有错误源时出现。
- 示例源导入：空态按钮 → 进度 → 成功/失败 toast。

**迁移期不可改变的行为约束**
- 左滑三动作（刷新/编辑/删除）顺序、长按菜单项与跳转目标不变。
- 重命名/解散文案与校验规则逐字保留；`DEFAULT_FEED_GROUP` 语义不变。
- `formatFeedRefreshResult` 四种文案不变（`TimelineShared.kt:44-48`）。
- `groups` 派生排序（中文排序、「默认」固定末位）不变。
- `FeedEditorSheet` 是 `MochiSheet` 迁 `OverlayBottomSheet`（B3）的典型调用点：打开/关闭/回退栈语义须一致（`rememberSaveableMochiSheetState` 对应 miuix 可保存的 sheet 状态方案，B3 落地时确认）。
