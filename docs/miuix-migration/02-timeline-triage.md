# 02 时间线列表与 triage

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B2/B3/B4/B5 已迁移（范围时间线的搜索框；Toast/撤销提示、批量已读面板、删除确认弹窗、订阅源下拉菜单；列表行/图标块/行尾值/状态标签；懒加载骨架 `MiuixLazyScaffold` + 分组 DSL `miuixListSection`/`rows` + 下拉刷新 + 返回键）；B6 缺口已迁移（`AppSwipeRow` 自研滑动行、`AppEmptyState`、`AppLoadMore`/`LoadMoreEffect`、`AppChip`/`AppChipGroup`、`AppCapsuleSurface`/`AppPill`、`AppIcon`）；B7 完成（mochi 依赖已清零）

## 1. 入口

- 首页 Tab 0「阅读」→ `RssReaderApp.kt:173-180` → `TimelineScreen.kt:59`（入参：`store, imageLoader, toast, onOpenArticle, onOpenServerSettings, listState`）。
- 共用件：`TimelineShared.kt`（手势动作构建、批量已读撤销、错误横幅、空态、加载项、列表 section、删除确认）、`TimelineEntryRows.kt`（行与长按快捷面板）、`core/ui/MochiBadges.kt`（`MochiCompactSurface` / `MochiPill`）、`core/ui/MochiListTrailingValue.kt`、`core/ui/GestureModifiers.kt`（`onLongPressOverlay`）。
- 同一套 `TimelineShared` 还被 `ScopedTimelineScreen`（04）与 `SearchScreen`（05）复用——**这层共用接口是 B4 的主要波及面**。

## 2. 用户可见行为与状态

### 2.1 顶区
- 标题区含分组胶囊行（`GroupFilterChipRow`，`TimelineScreen.kt:349`）；仅当 `feeds` 形成 ≥2 个分组时展示（`groupFilterChips`，见 `FeedGroupingTest`）。
- 胶囊内容：「全部分组 · 未读 N 篇」/「分组 X · 未读 N 篇」（`:392-394`）；选中 = `store.selectGroup(group)` 并 `scrollToItem(0)`（`:155-161`）；长按 = 该组整组标已读（全部胶囊 = 全部标已读，`markGroupRead` `:109-121`）。
- 未读/全部切换：眼睛图标（`MochiBarIconButton`），文案「只看未读 / 显示全部」切换（`:373-374`）；`EntryFilter.HIDDEN` 不在首页合法 → 自动回退 `UNREAD`（`:91-95`）。
- 标签筛选条（`:232-240`）：「标签筛选：{label}」+「清除」→ `store.selectLabel(null)`。

### 2.2 未配置 / 初始加载
- `!config.isReady`：`initialConfigLoading` 时显示居中 loading（`:158-168`）；否则空态「尚未连接 RSS 服务」/ 配置错误文案 + 说明 + 按钮「前往配置服务器」（`:170-195`）。

### 2.3 离线 / 待同步横幅（`:199-228`）
- 触发：`state.isOffline || state.pendingSyncCount > 0`。
- 标题：`当前离线，展示本地缓存` 或 `有 N 条操作待同步`；副标题：两者同时成立 →「N 条离线操作将在联网后自动回传」，否则「点此立即重试同步」。
- 尾部状态 chip：`离线` / `待同步`（`MochiListStatusChip`）。
- 点击：`flushPendingMutations()` → `reloadFeeds()` → `reloadTimeline(showSpinner=false)` → toast「已同步 N 条操作」或「已重试连接」。

### 2.4 列表主体（`timelineEntriesSection`，`TimelineShared.kt:192`）
- 加载中（entries 空且 `state.loading`）→ `TimelineLoadingItem`（`:171`）。
- 空态（`:255-272`，`TimelineEmptyState` `:183`）：分四种文案——「未读已读完，点上方胶囊行最左的眼睛图标可看已读文章。」/「「组名」的未读已读完…」/「下拉刷新，或前往「订阅」页添加订阅源。」/「「组名」里还没有文章，下拉刷新试试。」。
- 行类型（`TimelineEntryRows.kt`）：
  - `TimelineEntryRow`（`:108`）：缩略图受 `prefs.showThumbnails` 控制；标题、来源、时间；规则命中徽标（`规则命中` / `命中规则：…`）；已读态降对比；规则折叠行用 `CollapsedEntryRow`（`:65`，单行标题 + 「折叠」，点击展开并记入 `expandedCollapsedIds`）。
  - 行的已读/星标取 `withStateOverride`（`:53`）叠加 `state.entryStateOverrides`（乐观更新层，见 08）。
  - 点击行 → `onOpenArticle(id)`。
- **手势**（`TimelineShared.kt`）：
  - 左滑 = 标已读/未读：`buildTimelineReadAction`（`:50-88`）——未读→「已标为已读」+ 操作「撤销」（失败「撤销失败」）；已读→「已标为未读」；失败「更新失败」。
  - 右滑 = 星标：`buildTimelineStarAction`（`:89-113`）——星标「已加入星标」/ 取消「已取消星标」，失败「操作失败」。
  - 长按 = 快捷面板 `EntryQuickActionSheet`（`TimelineEntryRows.kt:272`）：批量已读「此条及以上标为已读」/「此条及以下标为已读」（`:308`、`:315`）与「关闭」；触发 `markRangeReadWithUndo`（`TimelineShared.kt:294`）——上方/下方无未读时提示「上方暂无未读文章」/「下方暂无未读文章」，成功 toast「已标读 N 篇文章」+ 撤销（恢复为未读：「已恢复为未读」）。
  - 列表 footer 手势提示（`TimelineScreen.kt:321`）：「右滑星标，左滑标为已读/未读，长按文章批量标为已读，长按上方分组胶囊整组标为已读。」（`TIMELINE_SWIPE_FOOTER`）。
- **加载更多**：`resolveLoadMoreState` 产出 `MochiLoadMoreState`；`MochiLoadMore` / `MochiLoadMoreEffect` 自动分页 + 文案「加载更多 / 加载更多… / 已全部加载」（`TimelineShared.kt:282-284`）。
  - 守则（AGENTS.md #3）：自动加载 trigger 必须 `loadMoreError == null` 才触发，失败后显示显式重试。
- 下拉刷新：`performRefresh` = `store.pullRefresh()`（`TimelineScreen.kt:101-107`）；失败 toast「刷新失败」+ subtitle。
- 错误横幅：`timelineErrorBanner(error, onRetry)`（`TimelineShared.kt:155-170`）：「加载失败」+「重试」→ `store.reloadTimeline(showSpinner=false)`；同时仍展示已有 entries。

### 2.5 批量已读撤销（`markAllReadWithUndo`，`TimelineShared.kt:114-154`）
- 成功 toast「已标读 N 篇文章」+ 操作「撤销」；无未读 →「没有未读文章」；撤销后 `reloadFeeds() + reloadTimeline(showSpinner=false)` 重新对齐未读数。

### 2.6 删除订阅源确认（共用 `ConfirmDeleteFeedDialog`，`TimelineShared.kt:330`）
- 「删除「X」？」+「该订阅源及其关联文章都会从服务端删除，无法恢复。」+「取消 / 删除」。

## 3. 数据与副作用

- 读：`RssUiState` 的 `config/feeds/entries/unreadTotal/nextCursor/hasMore/filter/selectedLabel/selectedGroup/loading/loadingMore/loadMoreError/refreshing/isOffline/pendingSyncCount/error/entryStateOverrides/entryCache`。
- 写（`RssStore`）：
  - `selectFilter`（`:1089`）洗 `selectedLabel`（未读/全部切换时清标签）；`selectGroup`（`:1106`）；`selectLabel`（`:1095`）。
  - `pullRefresh`（`:796`）→ `refreshScope`（`:771`）；`reloadTimeline`（`:598`）；`loadMore`（`:655`）；`fetchTimelinePage`（`:729`，离线自动回退本地 SQLite，见 08）。
  - `setEntryState`（`:1198`）、`batchSetEntryState`（`:1313`）、`markAllRead`（`:1406`）。
  - `flushPendingMutations`（`:384`）、`reloadFeeds`（`:582`）、`ensureInitialLoaded`（`:439`）。
- 乐观更新约束（AGENTS.md #2）：变更前先拍快照，失败回滚；批量/破坏性操作在 API 成功（或进离线队列）前不写本地 SQLite 永久态。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `TimelineScreen.kt` | `MochiLazyCompactTitleScaffold`、`MochiBarIconButton`、`MochiButton`、`MochiListRow`、`MochiListStatusChip`、`MochiListDefaults.SectionSpacing`（`contentSpacing` 分支：无胶囊用 `SectionSpacing`，有胶囊 12dp，`TimelineScreen.kt:140`）、`MochiChip`/`MochiChipGroup`、`MochiCompactSurface`、`MochiEmptyState`、`MochiActivityIndicator`、`MochiLoadMoreState`/`MochiLoadMoreEffect`、`MochiLucideIcon`、`MochiToastState`、`MochiTheme` | B4/B5/B6/B3 |
| `TimelineShared.kt` | `MochiSwipeRow`、`MochiSwipeAction`、`MochiEmptyState`、`MochiLoadMore`、`MochiLoadMoreState`、`MochiListRow`、`MochiListTrailingValue`、`MochiActivityIndicator`、`MochiLucideIcon`、`MochiDialog`、`MochiDialogAction`、`MochiDialogActionRole`、`MochiToastState` | B6/B4/B3 |
| `TimelineEntryRows.kt` | `MochiListSection`、`MochiListButton`、`MochiBarIconButton`、`MochiCapsule`/`MochiPill`/`MochiRoundedRectangle`、`MochiSheet`/`MochiSheetHeader`/`MochiSheetContent`/`MochiSheetState`、`MochiLucideIcon`、`MochiTheme` | B4/B3/B6 |
| `RssModels.kt` | `MochiLoadMore`、`MochiLoadMoreState`（`resolveLoadMoreState` 返回类型） | B6（类型去 Mochi 化） |
| `core/ui/MochiBadges.kt`、`core/ui/MochiListTrailingValue.kt`、`core/ui/GestureModifiers.kt` | 本地封装 `MochiCompactSurface`/`MochiPill`/`MochiListTrailingValue`；`onLongPressOverlay` | B6/B4 |

## 5. 验收项

**单测（已有，须保持绿）**
- `FeedGroupingTest`：`groupFilterChipsPutAllFirstInGroupOrderAndSumUnread`、`groupFilterChipsAppearOnlyWithAtLeastTwoGroups`。
- `RssStoreTest`：分组/未读/筛选/批量已读/离线回滚相关用例。

**真机手工（K90）**
- 空/加载/错误：首启未配置引导；有数据时错误横幅能重试且不清空列表；加载更多失败出现显式重试，不自动死循环刷接口（可用飞行模式验证）。
- 手势：左滑未读行→已读 +「撤销」；撤销回到未读且分组未读数恢复；右滑星标/取消；长按行→「此条及以上/以下」批量已读 + 撤销；长按分组胶囊→整组已读 + 撤销。
- 规则折叠行：显示单行标题，点开显示正文摘要行。
- 未读/全部眼睛切换、标签筛选条出现/清除。
- 离线：飞行模式下拉刷新→离线横幅出现、点心重新尝试；恢复网络后横幅消失（见 08）。
- 底部手势提示脚注存在；滚到底无更多时显示「已全部加载」。

**迁移期不可改变的行为约束**
- 「右滑星标 / 左滑已读未读 / 长按批量已读」方向与语义不可互换。
- **滑动操作行（方案 C，冻结中）**：单动作/侧、槽位常驻挂载、`fire()` 在同一回调内 `close + onTrigger`（不设 120ms 延迟）、toast 不等 `onSuccess` 提前弹（撤销竞态用 `RssStore` per-entry pending Job join）。迁移时按**不依赖 Mochi 原语**的版本实现，不写两遍。
- 乐观更新先快照后可回滚；批量/破坏性操作在成功或入离线队列前不写本地永久态。
- 加载更多自动触发必须 `loadMoreError == null`；失败后只能用户点重试。
- `TimelineShared` 对外函数签名（供 Scoped/搜索复用）的调用约定不可变；迁 B4 时三处调用点同批更新。
