# 05 搜索

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B2/B3/B5 已迁移（搜索框 / Toast / 空壳页面菜单宿主已删 / 懒加载骨架与返回键）；B6 缺口已迁移（`LoadMoreEffect`/`LoadMoreState`、`AppEmptyState`、`AppIcon`；本页无 B4 行调用点）；B7 完成（mochi 依赖已清零）

## 1. 入口

- 首页 Tab 1「订阅」→ 功能入口「搜索文章」（`FeedsScreen.kt:285`）→ `AppRoute.Search`（`RssReaderApp.kt:234-242`）→ `SearchScreen.kt:35`。
- 入参：`store, imageLoader, toast, backTitle, onOpenArticle`。
- 结果行与长按面板复用 `TimelineShared` / `TimelineEntryRows`（见 `02`）。

## 2. 用户可见行为与状态

- 头部：`MochiLazyCompactTitleScaffold` 标题「搜索文章」（`:149`）；`MochiSearchBar` 占位「搜索标题或正文」（`:156`）。
- 初始（无关键词）空态：「输入标题或正文关键词，搜索全部文章（含已读）。」（`:172`）。
- 输入防抖：`searchInput` 变化 `delay(350L)` 后写入 `searchQuery = searchInput.trim()`（`SearchScreen.kt:104-107`）。
- 查询触发：`searchQuery` 变化且 `config.isReady` 时 `loadPage(reset = true)`；清空则清结果并复位所有状态（`:115-128`）。
- 分页：每页 `limit = 30`；`loadPage(reset)`（`:59-106`）；下一页以 `nextCursor` 追加并去重（按 id）。
- **过期响应丢弃**：如果返回时 `q != searchQuery`（输入已变），直接丢弃旧结果（`:80`）。
- 结果加载/空/错误：
  - 加载中（`loading`）→ `MochiLoadMoreState` 驱动 loading 项；
  - 无结果 →「没有找到相关文章，换个关键词试试。」（`:187`）；
  - 首页失败「搜索失败」（`:96`）与加载更多失败「加载更多失败」（`:98`）分离，后者支持显式重试（`MochiLoadMoreEffect` 文案见 `02`）。
- 结果行：`entries` 经 `withStateOverride`（`TimelineEntryRows.kt:53`）叠加 `state.entryStateOverrides`；点击 → `onOpenArticle(id)`；长按 → `EntryQuickActionSheet` 批量已读（`02`）。
- 提示：footer 文案——离线「离线：仅搜索本地缓存的标题与摘要。」（`:230`）；正常「点文章进入正文；长按可批量标为已读。」（`:232`）。
- 顶栏菜单宿主：`MochiPageMenuHost`（`SearchScreen.kt:147`）。

## 3. 数据与副作用

- 读：`state.config.isReady`、`state.entryStateOverrides`、`state.entryCache`（经回退）。
- 写：仅 `setEntryState`（长按批量已读，经 `TimelineShared` 的批量函数 → `store.batchSetEntryState`）与本地乐观 overrides。
- API：`store.fetchTimelinePage(filter = ALL, query = q, cursor, limit = 30)`（`RssStore.kt:729`）→ 在线跨全部订阅搜索标题与正文（含已读）；离线由 `fetchTimelinePage` 自动回退本地 SQLite（仅标题/摘要）。
- **本页不碰全局时间线状态**（`state.entries / filter / selectedGroup` 等），结果与游标完全页内持有（`SearchScreen.kt:29-33` 注释）。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `SearchScreen.kt` | `MochiLazyCompactTitleScaffold`、`MochiBackButton`、`MochiSearchBar`、`MochiPageMenuHost`、`MochiLoadMoreState`、`MochiLoadMoreEffect`、`MochiToastState` | B2/B3/B4/B6 |
| `TimelineShared.kt`、`TimelineEntryRows.kt` | 见 `02` | B3/B4/B6 |

## 5. 验收项

**单测（已有，须保持绿）**
- `RssClientIntegrationTest` 中 `getTimeline(query=…)` 相关断言（服务端查询参数透传）。
- 现有 `RssStoreTest` 中 `fetchTimelinePage` 在线/离线回退路径。

**真机手工（K90）**
- 输入即搜：连打多字只发最后一次查询（350ms 防抖）；慢响应不覆盖新结果（可切飞行模式/恢复验证）。
- 空态 → 有关键词 → 无结果 → 有关键词有结果 → 清空后回到初始提示。
- 滚动到底自动加载下一页；加载更多失败时出现重试，不无限请求。
- 离线搜索仅出本地缓存；离线提示文案出现。
- 结果行长按批量已读 + 撤销（与时间线一致）。
- 点结果进入正文，返回后搜索词与结果还在（`rememberSaveable`）。

**迁移期不可改变的行为约束**
- 350ms 防抖、30 条分页、过期响应丢弃、离线回退、独立于全局时间线状态——全部不变。
- `MochiSearchBar` → miuix `SearchBar` 时保持：自动聚焦/键盘弹出行为、清空按钮、输入中不丢焦点。
