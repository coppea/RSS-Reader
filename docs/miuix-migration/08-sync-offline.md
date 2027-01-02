# 08 同步与离线缓存

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：**不涉及 UI 组件迁移**（本域冻结；UI 呈现只在 02 离线横幅与 07 缓存页体现）

## 1. 入口

- 装配：`AppContainer.kt:27-96`（`RssStore`、`SyncScheduler.schedule` 初始排程 `:65-71`、`registerNetworkCallback` `:73-88`）。
- 同步/回放入口（`RssStore.kt`）：`syncIncremental`(:448)、`flushPendingMutations`(:384)、`prefetchUnreadContents`(:404)、`clearLocalCache`(:431)、`ensureInitialLoaded`(:439)、`loadInitial`(:569)、`fetchTimelinePage`(:729)、`setEntryState`(:1198)、`batchSetEntryState`(:1313)、`markAllRead`(:1406)。
- 存储：`LocalRssStorage.kt`（接口 `:64-104`；`PendingMutationKind`：`SET_STATE / BATCH_STATE / MARK_ALL_READ`；`OfflineMutationReplayer`：`isOfflineError`、`replayPending`）。
- 后台：`BackgroundSyncWorker.kt:16`、`SyncScheduler.kt:14`（`WORK_NAME = "rss_bg_sync"`）。

## 2. 用户可见行为与状态

### 2.1 冷启动
- 构造 `RssStore` 时同步读 prefs（`loadInitialState`，`:223-256`）；`deferSecretLoad = true`（生产构造，`:125-141`）→ 初始 `initialConfigLoading = true`，Keystore 解密在 `ioScope` 的 `loadDeferredSecrets`（`:179-200`）完成。
- 期间 UI 不闪「尚未连接 RSS 服务」（`TimelineScreen` 显示居中 loading，见 02）。
- 缓存预填充 `hydrateCacheAsync`（`:202-221`，IO 线程）：本地 `getFeeds()` + `queryTimeline(defaultFilter, limit=30, offset=0)` + `getCacheStats()`；仅当内存为空时填入。
- `configWriteEpoch`（`:157-159`）保护：异步读密钥期间用户保存/清空配置，旧结果作废（单测 `StartupConfigTest.saveConfigDuringDeferredSecretLoadIsNotOverwritten`）。

### 2.2 前台增量同步（`syncIncremental`，`:448-568`）
- `syncMutex` 互斥；未配置 → 失败「尚未配置服务器」；`showSpinner` 时置 `loading=true` 并清 `error/loadMoreError`。
- 先 `flushPendingMutations()` 回传离线队列。
- 复合游标 `SyncCursor(sinceTs, sinceId)` 来自本地 `getSyncCursor(base)`（`forceFull` 时从 0,0 开始）；分页拉 `/api/sync`；写回 `replaceFeeds/upsertEntries/setSyncCursor`；推进条件用（时间, id）字典序，不前进即停（`BackgroundSyncWorker` 同款逻辑 `:62-67`）。
- 同步后刷新时间线/订阅源/未读数；离线错误时把 `isOffline=true` 并回退本地分页。

### 2.3 离线判定与回退
- `isOfflineError(err)`（`LocalRssStorage.kt:121-126`）：`IOException`、HTTP 5xx、或 `cause is IOException` 视为离线。
- `fetchTimelinePage`（`RssStore.kt:729`）在线失败且判离线 → 查本地 SQLite `queryTimeline`（仅标题/摘要，分页语义一致）。
- 状态字段：`isOffline`、`pendingSyncCount`；横幅与重试见 `02-timeline-triage.md` §2.3。

### 2.4 乐观更新与离线队列
- `setEntryState`（`:1198`）：先 `captureSnapshot()`（entries / entryCache / overrides）；按 override → 列表项 → 详情 的优先级算旧值；乐观改内存 + 本地 SQLite；API 成功后以服务端返回为准；**永久 4xx 回滚**到快照（AGENTS.md #2）；**离线错误 → 入队** `enqueueMutation(SET_STATE, payload)`，并保留 `entryStateOverrides`（上限 `MAX_OVERRIDES = 200`，`RssStore.kt:270-276,1639`）。
- `batchSetEntryState`（`:1313`）：批量版本（`BATCH_STATE`），同样「成功或入队前不写本地永久态」。
- `markAllRead`（`:1406`，`MARK_ALL_READ`，可带 `feedId`/`group` 作用域）：成功后 `reloadFeeds() + reloadTimeline()`。
- 撤销路径由 `TimelineShared` 的批量函数回调 store 再次设置（见 02）。

### 2.5 离线队列回放
- `flushPendingMutations`（`:384`）：`flushMutex.withLock` → `OfflineMutationReplayer.replayPending`（`LocalRssStorage.kt:128+`）。
- 回放规则：按 `listPendingMutations` 顺序逐条；payload 解不出 → `deleteMutation` 跳过；离线错误 → `hitOfflineError = true` 停止后续；每条 `deleteMutation` / `incrementRetry`。
- 返回 `flushed` 条数，刷新 `pendingSyncCount`（`refreshPendingSyncCount`，`:261-268`）。

### 2.6 网络恢复自动重试
- `AppContainer.registerNetworkCallback`（`AppContainer.kt:73-88`）：`onAvailable` 时若 `pendingSyncCount > 0 || isOffline` → `syncIncremental(showSpinner = false)`。

### 2.7 后台同步 `BackgroundSyncWorker`
- 前置：读 Keystore 得 base/token，缺失 → `Result.success()`（空跑）；读 `offline_max_articles`（夹取 100..500，默认 200）。
- 步骤（`BackgroundSyncWorker.kt:31-85`）：
  1. `replayPending`；`hitOfflineError` → `Result.retry()`。
  2. 增量同步：最多 10 页 × `limit = 300`；每页 `replaceFeeds`、`upsertEntries`、`setSyncCursor`；`!hasMore || entries.isEmpty() || 游标未前进` 即停；一页都没成功 → `Result.retry()`。
  3. 批量预取：`getUncachedUnreadEntryIds(20)` → 单请求 `getEntriesContents` → `upsertEntryDetails`。
  4. 收尾：`pruneContents(maxArticles)`、`pruneEntries()`（默认上限 `DEFAULT_MAX_CACHED_ENTRIES = 1000`）→ `Result.success()`。
- 排程 `SyncScheduler.schedule(context, intervalHours, wifiOnly)`（`SyncScheduler.kt:14`）：`intervalHours == 0` 关闭；`wifiOnly` 走 Wi‑Fi 约束；由 `updatePrefs` 变更触发重排；App 启动时按 prefs 再排一次（`AppContainer.kt:66-69`）。
- 前台手动触发：设置页「立即同步并预缓存未读」→ `flushPendingMutations + prefetchUnreadContents`（`07-settings.md` §2.5）。

### 2.8 正文预取与清理
- `prefetchUnreadContents(maxFetch = 20)`（`:404`）：取未缓存未读 id → `getEntriesContents` 批拉（服务端单次上限 30）→ `upsertEntryDetails`。
- `clearLocalCache`（`:431`）：清正文 + AI 缓存，不动待同步队列与服务端（文案见 07）。
- `pruneContents` / `pruneEntries`：本地 SQLite 控制体积。

## 3. 数据与副作用

- prefs（`rss_reader_prefs_v1`）：`bg_sync_interval_hours`、`offline_wifi_only`、`offline_max_articles`。
- SQLite（WAL）：feeds、entries、entry_details、AI 缓存、pending_mutations、sync_cursor、统计。
- API（`RssClient.kt`）：`sync`(410)、`getEntriesContents`(430)、`getEntry`(454)、`updateEntryState`(472)、`batchEntryState`(492)、`markAllRead`(518)、`getTimeline`(383)、`reportImgHost`(537)。
- `RssUiState` 相关字段：`isOffline / pendingSyncCount / localCacheStats / entryCache / entryStateOverrides / initialConfigLoading / configError`。

## 4. 当前用到的 Mochi 组件

本域无直接 Mochi 组件。UI 呈现归属：离线/待同步横幅（`02`）、缓存与同步设置页（`07`）、`StartupConfig` 引导（`02`）。

## 5. 验收项

**单测（已有，须保持绿）**
- `OfflineAndReadLaterTest`（6 条：`replaceFeeds / getFeeds / upsertEntries / queryTimeline / upsertEntryDetail / getEntryDetail`）。
- `StartupConfigTest`：`homeTabChromeOnlyDependsOnBadgeAndFeedErrors`、`deferredSecretLoadResolvesSavedConfigOffConstructor`、`saveConfigDuringDeferredSecretLoadIsNotOverwritten`。
- `RssStoreTest`、`RssClientIntegrationTest`、`SecretStoreContractTest`。

**真机手工（K90）**
- 冷启动：不闪「尚未连接 RSS 服务」；有本地缓存时首屏直接出内容。
- 飞行模式：标已读/星标/批量已读 → 立即生效并出现「N 条操作待同步」；关飞行模式 → 自动回传，横幅变「已同步」后消失；服务端数据一致。
- 离线状态下拉刷新 → `isOffline` 置位、读本地缓存；有网后自动恢复。
- 服务端 4xx（如 token 失效）→ 操作回滚 + 错误提示，不残留乐观状态。
- 后台：设置「每 1 小时」→ 触发后本地缓存与未读数更新（可查 WorkManager 任务存在）。
- 正文预取：缓存上限 100/200/500 生效；「清空本地正文缓存」只清正文与 AI 缓存、队列仍在。

**迁移期不可改变的行为约束**
- 本域所有逻辑（store/storage/client/worker）**一行不动**；任何 UI 迁移不得改动 `RssStore` 公共方法签名与 `PendingMutationKind` wire 值（`set_state / batch_state / mark_all_read`）。
- 乐观更新「快照→改→失败回滚 / 离线入队」语义不变；`MAX_OVERRIDES = 200`、`MAX_ENTRY_CACHE = 24`、`OFFLINE_MAX_ARTICLES_DEFAULT = 200` 等常量不变。
- 游标推进条件（时间, id 字典序）与「不前进即停」不变。
- 同步互斥（`syncMutex`）与回放互斥（`flushMutex`）不变。
