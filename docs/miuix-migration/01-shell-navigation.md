# 01 壳层与导航

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B3/B4/B5 已迁移（Toast → 根部 SnackbarHost；列表行/分组；顶栏/返回/底栏/懒加载分组 DSL 全部 miuix；导航在 B7 由 `mochi-nav-typed` 迁到 `miuix-nav`）；B6 缺口已迁移（`AppIcon`、`AppEmptyState`、`AppSwipeRow`、`AppCapsuleSurface`/`AppPill`）；B7 完成（`miuix-nav`、去掉 `MochiIosTheme` 兜底与 `mochiEnableEdgeToEdge`、mochi 依赖归零）

## 1. 入口

- `MainActivity.kt:9-20`：`setContent { RssReaderApp(container) }`；`mochiEnableEdgeToEdge()`（`MainActivity.kt:15`）。
- `RssReaderApp.kt:65`：根组件。`RssTheme`（`core/theme/RssTheme.kt:30`，内部 `MochiIosTheme(pureBlackDark, glass, blur, textStyles)`）→ `rememberMochiTypedNavigator(AppRoute.Home)` → `ProvideMochiOverscroll` → `MochiTypedNavHost`（`:140`）→ 末尾 `MochiToastHost(toast)`（`:353`）。
- 路由表 `core/navigation/AppRoute.kt:7-68`（`@Serializable sealed interface`，13 个路由）：
  - `Home`、`ScopedTimeline(feedId, group, filterWire, title)`、`Article(entryId)`、`Search`、`ServerSettings`、`ReadingSettings`、`CacheSyncSettings`、`RetentionSettings`、`OpmlSettings`、`UpdateSettings`、`AiSettings`、`Rules`、`RuleEditor(ruleId, presetFeedId, presetGroup)`。
- 入口接线（`RssReaderApp.kt`）：`Home`（`:154`，内含 `MochiHomeTabHost` `:159`）、`ScopedTimeline`（`:215`）、`Search`（`:234`）、`Article`（`:244`）、`ServerSettings`（`:264`）、`ReadingSettings`（`:273`）、`CacheSyncSettings`（`:280`）、`RetentionSettings`（`:288`）、`OpmlSettings`（`:296`）、`UpdateSettings`（`:304`）、`AiSettings`（`:313`）、`Rules`（`:322`）、`RuleEditor`（`:340`）。

## 2. 用户可见行为与状态

### 2.1 三 Tab 底栏（保留，Folo 式）
- 三个 Tab：**阅读**（newspaper）、**订阅**（rss）、**设置**（settings）；选中态是填充图标、未选中是线框（`RssReaderApp.kt:108-137`）。
- 未读角标：`homeTabChromeFor(state)`（`:55-62`）——未就绪或 `unreadTotal <= 0` 不显示；`> 99` 显示 `"99+"`；否则数字。
- 订阅 Tab 角标：`feeds.any { lastError 非空 }` 时显示空点（`badge = ""`）。
- 根只看 `HomeTabChrome` 两项数据（`unreadBadge` / `hasFeedError`），其余状态变化不触发根重组（`:49-51` 注释；单测 `StartupConfigTest.homeTabChromeOnlyDependsOnBadgeAndFeedErrors`）。
- **重选当前 Tab**：index 0 → `timelineListState.animateScrollToItem(0)`；index 1 → `feedsListState.animateScrollToItem(0)`（`:163-170`，两个 `LazyListState` 在 `:78-79` 提升到根）。

### 2.2 首页容器 `MochiHomeTabHost`（`HomeTabHost.kt:63`）
- `HorizontalPager`，`userScrollEnabled = false`（禁止左右滑切页，避免与列表行左滑冲突），`beyondViewportPageCount = tabs.size`（三页状态常驻）（`:144-152`）。
- 底栏（`MochiTabBar`，`:166-185`）：`AnimatedVisibility` + `slideInVertically/slideOutVertically + fade`（180/160ms）。
- **滚动显隐状态机**（`:83-109`）：内容向下滚（手指上推，`dy < 0`）累计超 `20.dp` → 隐藏；向上滚（手指下拉，`dy > 0`）累计超 `16.dp` → 恢复；方向反转清零累计。
- 切 Tab / 程序切页（`:112-118`）、从二级页返回（`revealTick`，`:130-133`）都会把底栏请回来并清零累计。
- 底栏实测高度（含系统导航栏）经 `onSizeChanged` 写入 `barPx`（`:182`），再经 `LocalMochiBottomBarInset`（`:143`）给页面底部留白，显隐时不跳动。
- 从首页 push 二级页前 `homeBarRevealTick += 1`（`RssReaderApp.kt:155-158`）。

### 2.3 顶栏与返回
- Tab 页标题是动画性的：Home 页标题取当前选中 Tab（`RssReaderApp.kt:84-88`：0 阅读 / 1 订阅 / 2 设置）。
- 二级页统一走 `backTitle`（`:82-103`）：按 `nav.decodeRoute(route)` 映射标题——ScopedTimeline 用它自己的 `title`、Search「搜索文章」、Article「正文」、ServerSettings「服务器连接」、ReadingSettings「阅读与交互」、CacheSyncSettings「离线缓存与同步」、RetentionSettings「文章留存与清理」、OpmlSettings「OPML 订阅迁移」、UpdateSettings「版本与更新」、AiSettings「AI 总结与翻译」、Rules「内容规则」、RuleEditor「新建规则 / 编辑规则」、兜底「返回」。
- 各子页用 `MochiCompactTitleScaffold`（4 处）或 `MochiLazyCompactTitleScaffold`（14 处，配合 `LazyColumn`）做顶栏，`navigationIcon = { MochiBackButton(history = backTitle) }`（23 处）。
- 未匹配路由的兜底页（`RssReaderApp.kt:143-152`）：标题「页面不可用」+ 列表行「未找到对应页面」。
- 设置类页面未保存修改时的离开保护见 `07-settings.md`（`core/ui/UnsavedChangesGuard.kt:28` 的 `UnsavedChangesLeaveGuard` 对话框 + `:64` `Modifier.blockSwipeBack()` 屏蔽整页右滑返回）。

### 2.4 Toast
- 根持有 `rememberMochiToastState()`（`RssReaderApp.kt:69`），经 `MochiToastHost(toast)`（`:353`）挂在最外层；`toast` 逐屏传参（7 个屏幕 + 根，共 36 处引用 `MochiToastState`）。
- 调用形态：`toast.show("标题")` 或 `toast.show("标题", subtitle = ...)`，部分带操作按钮（如「撤销」）。

## 3. 数据与副作用

- 无持久化；导航状态在内存（`nav` = `rememberMochiTypedNavigator`，`tabState = rememberMochiTabScaffoldState()`）。
- `RssReaderApp` 通过 `state.map(::homeTabChromeFor).distinctUntilChanged()` 收集角标数据（`RssReaderApp.kt:70-76`）。
- 不涉及 store 写操作；各屏回调经 `pushFromHome` / `nav.push` / `nav.pop` 传递。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `RssReaderApp.kt` | `MochiTypedNavHost`、`rememberMochiTypedNavigator`、`rememberMochiTabScaffoldState`、`MochiTabItem`、`MochiIconStyle`、`MochiLucideIcon`、`MochiCompactTitleScaffold`、`MochiBackButton`、`MochiListSection`、`MochiListRow`、`MochiToastHost`、`rememberMochiToastState`、`ProvideMochiOverscroll` | B5/B4/B3 |
| `HomeTabHost.kt` | `MochiTabBar`、`MochiTabBarDefaults`、`MochiTabItem`、`LocalMochiBackdrop`、`mochiBackdropSource`、`rememberMochiBackdrop`、`LocalMochiBottomBarInset`、`MochiTabScaffoldState`、`mochiHideWhenCovered`、`MochiDefaults` | B5 |
| `core/ui/UnsavedChangesGuard.kt` | `MochiDialog`、`MochiDialogAction`、`MochiDialogActionRole`、`MochiNavHost`、`MochiBackButton` | B3/B5 |
| `MainActivity.kt` | `mochiEnableEdgeToEdge` | B7（随依赖删） |

## 5. 验收项

**单测（已有，须保持绿）**
- `StartupConfigTest.homeTabChromeOnlyDependsOnBadgeAndFeedErrors`
- `AppRouteTest.roundTripsAllRoutesThroughSerialization`

**真机手工（K90）**
- 首启（未配置）：阅读 Tab 显示「尚未连接 RSS 服务」引导页，底栏在；点「前往配置服务器」push 服务器连接页，返回后底栏可见。
- 三个 Tab 切换：图标填充/线框切换正确；未读角标 0 隐藏、1–99 数字、>99 显示 `99+`；订阅源有错误时订阅 Tab 显示点。
- 任一 Tab 列表下滚：底栏整条滑出；下拉回滚：底栏滑回；方向反转不误触发。
- 阅读/订阅列表滚远后：重选当前 Tab（或连点两次）滚回顶部。
- 三页状态常驻：Tab0 滚到中部 → 切 Tab1 → 切回 Tab0，位置保留。
- 二级页（正文/搜索/规则/各设置页）返回：底栏自动恢复显示；返回按钮显示上一级标题。
- Toast：在二级页/首页触发提示均出现在最上层、不遮挡操作；带「撤销」的提示可点。

**迁移期不可改变的行为约束**
- `mochi-nav-typed` 保留，不换 `miuix-nav`；`backTitle/decodeRoute` 标题映射逐字保持。
- 滚动显隐阈值（20dp / 16dp）、方向反转清零、`revealTick` 机制保持。
- Pager 保持不可手势滑页；`beyondViewportPageCount` 保持三页常驻。
- `ProvideMochiOverscroll` 删除后，overscroll 用 miuix/系统默认，需真机确认无“卡住不回弹”。
- 底栏换 `NavigationBar` 后 `barPx` 实测与 `bottomInset` 逻辑仍需给页面底部留白（显隐不跳动）。
