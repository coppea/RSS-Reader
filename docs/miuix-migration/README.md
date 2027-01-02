# miuix 迁移 · 功能基线文档

> 锚定：`main@e003dd7`（2027-01-02）｜分支：`refactor/miuix`｜状态：**已冻结（2027-01-02 确认）**
>
> 本目录是「用 compose-miuix-ui/miuix 重构 Android 客户端」的**行为验收基线**，不是重写规格。
> 迁移时业务逻辑（store / client / storage / prefs / WebView 契约）一行不动，只替换 UI 组件调用点；本文档回答的是「哪些行为不许改变」。

## 1. 怎么用这套文档

1. **冻结前**：每篇由用户逐篇过一遍，纠偏「这是刻意的 / 这是遗留的」；确认后状态改为 `已冻结`。
2. **每批迁移开始前**：先读该批涉及的文档第 1–3 节（入口 / 行为状态 / 数据副作用），再动手。
3. **每批验收**：按第 5 节走单测 + 真机（K90，394×853 @3.25x）手工清单；PR 描述里引用对应文档小节。
4. **每批完成后**：只改文档头部 `迁移状态` 行（如 `B2 已迁移`），不改写正文；行为若必须变化，同一 commit 内改文档并注明原因。
5. 行号锚定在 `main@e003dd7`，迁移后行号会漂移，以锚定 commit 为准。

## 2. 已拍板的迁移原则（2027-01-02）

- 产品参照：**整体参考 Folo**；移动端保留底部 Tab；设计取舍有分歧时**优先 Folo 的设计**。
- 迁移方式：**按能力批、跨屏迁移**（一项 Mochi 能力迁完全部调用点），不是按屏换皮；也不是按外观重做。
- 依赖与版本：`miuix` **锁 `0.9.5-rc08`**（含 glass / icons-symbol / nav / preference）；进第一批前先跑 B0 spike（Kotlin 2.5.0、Compose 物料对齐、`testReleaseUnitTest lintRelease`、`assembleRelease` R8）。spike 不过，方案重议。
- 主题：`primary` 用 miuix 默认 HyperOS 蓝（`#3482FF` / 深色 `#277AF7`）；**不启用 Monet**（`ThemeController(ColorSchemeMode.System)`）；深色吃 miuix 默认（`background #242424` + `surface #000000`），不覆盖纯黑；`AppTones` 保留为应用级语义色；`ArticlePalette` 27 个变量名不变、取值改由 `MiuixTheme.colorScheme` 派生；设置页文字收紧改用 `defaultTextStyles(...)` 表达，不再照搬 `CompactSettingsTextStyles` 风格名。
- 壳层：底栏保留、换 `miuix NavigationBar`（阅读/订阅/设置）；**「滚动隐藏、向上恢复」的手写状态机保留**并抽薄壳；Pager 仍禁手势滑页；`MochiCompactTitleScaffold → SmallTopAppBar`、`MochiLazyCompactTitleScaffold → TopAppBar`；返回 `IconButton + MiuixIcons.Back`；Toast 保留「各屏共用对象传参」约定，类型换 `AppToastState`（内部委托 `SnackbarHostState`）；删 `ProvideMochiOverscroll`；所有 `Overlay*` 弹层需要 `Scaffold` 祖先。**导航（B7 修订，取代「`mochi-nav-typed` 保留」的旧决定）**：B7 迁到 `miuix-nav`（`mochi-nav-typed` 传递依赖 `mochi-compose`，留着就删不掉 mochi），`backTitle/decodeRoute` 随旧导航一起删除。
- 缺口：miuix 没有的（滑动操作行、空态、加载更多、灯箱、分段控件、Chip、Capsule/Pill/CompactSurface）在 `core/ui/` 自建小组件，只用 miuix token，不引第三方 UI 库。
- **方案 C（`TimelineSwipeRow` 自研滑动操作行）冻结实现**：设计结论（单动作/侧、槽位常驻、`fire()` 同回调内 close+onTrigger、toast 不等 onSuccess 提前弹）并入 `02-timeline-triage.md`，迁移到列表/缺口批时按不依赖 Mochi 的版本一次写完。
- 导航方向更正：此前记录的「逐步删底部 Tab、收进左侧抽屉」**作废**。

## 3. 迁移批次与状态

| 批 | 内容 | 状态 |
|---|---|---|
| B0 | spike：Kotlin 2.5.0 + `miuix 0.9.5-rc08` + 最小 `MiuixTheme` 页 + 单测/lint/assembleRelease(R8) | **完成**（b7dc804，CI run 53185928424 全绿） |
| B1 | 主题挂根（`RssTheme → MiuixTheme`；AppTones isDark 来源；`ArticlePalette` 改派生；`defaultTextStyles`） | **完成**（508a3e3，CI run 53187276107 全绿） |
| B2 | 开关与输入（MochiSwitch 19 / MochiListTextFieldRow 17 / MochiListPickerRow 14 / MochiSearchBar 3，共 53 处） | **完成**（fac5792 + f09000c，CI run 53188723759 全绿） |
| B3 | 反馈与浮层（toast.show 94 + showUndo 3 / MochiDialog 9 / MochiSheet 6 / 加载指示 4 / 页面菜单 3 宿主 + 2 个下拉） | **完成**（997e88b + 8d289da + 34c7d0e，CI run 53190720340 全绿） |
| B4 | 列表与设置行体系（Section 32 / Row 60 / Button 36 / IconTile 10 / Disclosure 1 / TrailingValue 7 / StatusChip 6，共 152 处调用点） | **完成**（1d40415 + c4f9f63，CI run 53192482565 全绿） |
| B5 | 壳层（BackButton 11 / BarIconButton 15 / BarButton 5 / IconButton 7 / Button 5 / 顶栏骨架 2＋懒加载骨架 5 / 底栏 Tab / 懒加载分组 DSL 11 处 / 下拉刷新 4 处） | **完成**（cddc50c + 99d05e8，CI run 53194321253 全绿） |
| B6a | 图标与主题读取（`MochiLucideIcon` 70 → `AppIcon`；`MochiTheme` → `MiuixTheme`；`Text` 导入换 miuix；`MochiCapsule`/`MochiRoundedRectangle` → `AppCapsuleShape`/`appRoundedShape`；`MochiBadges.kt` → `AppCapsule.kt`；`MochiMotionTokens` → `AppMotion`） | **完成**（db23858，CI run 53196608221 全绿） |
| B6b | 缺口自建（`AppEmptyState` 5 处 / `LoadMoreState`+`AppLoadMore`+`LoadMoreEffect` / `AppSegmentedControl` 2 处 / `AppChip`+`AppChipGroup` / `AppLightbox` / `AppSuggestionField`） | **完成**（89b6191，CI run 53196608221 全绿） |
| B6c | 自研滑动操作行（`AppSwipeRow`/`AppSwipeAction`，方案 C；时间线/订阅/规则 3 处 + `TimelineSwipeLogicTest` 13 条） | **完成**（37b63ba + 89c3dd6，CI run 53196608221 全绿） |
| B7a | 导航迁 `miuix-nav`（`AppRoute : NavKey`、`AppNavEntry(uid, route)`、`NavDisplay` + 设备圆角、`enableEdgeToEdge`、去掉 `MochiIosTheme` 兜底、删 `backTitle/decodeRoute`、`activity-compose` 1.13.1、JVM 21） | **完成**（44998a2 + b4c81bc，CI run 53198034774 全绿） |
| B7b | 收尾（删 4 个 mochi 依赖与未用的 `miuix-glass`、14 条 `Mochi*` lint、`wav` noCompress、`AGENTS.md` 第 6 条、`android.yml` job 名、死 `SuppressLint` 清理） | **完成**（736642d，CI run 53198581267 全绿） |

调用点计数为 `grep` 实测（`main@e003dd7`，29 个文件、~898 处 Mochi 引用）。

### B0 实测结论（2027-01-02，CI run 53185928424）

- Kotlin 2.5.0 + Compose BOM `2026.12.00`（映射 compose 1.13.1）+ `AGP 9.5.3` + Gradle 9.9.4：编译、单测、lintRelease、`assembleRelease`（R8 开启）全部通过；`mochi 0.8.8` 与 `miuix 0.9.5-rc08` 并存无冲突。
- **compileSdk 必须升到 37.2**：`miuix 0.9.5-rc08` 全部 AAR 的元数据要求编译期 API ≥ 37.2，写法为 `compileSdk { version = release(37) { minorApiLevel = 2 } }`；`targetSdk` 保持 35、`minSdk` 保持 26。
- **miuix-blur 声明 minSdk 33**：通过清单 `<uses-sdk tools:overrideLibrary="top.yukonga.miuix.kmp.blur" />` 放行；API 26–32 设备跳过玻璃模糊，走库内纯色/fallback（官方 glass 指南口径）。
- B0 引入的临时物：`feature/spike/MiuixSpikeScreen.kt`（不接入产品 UI，B1 挂主题时删除）；`libs.versions.toml` 新增 `miuix` 版本与 5 个库（ui/preference/icons-symbol/glass/nav）。

### B1 实测结论（2027-01-02，CI run 53187276107）

- `RssTheme`：外层 `MiuixTheme(controller = ThemeController(ColorSchemeMode.System), textStyles = MiuixAppTextStyles)`，内层保留 `MochiIosTheme` 给未迁移组件兜底；spike 页已删除。
- `MiuixAppTextStyles`（`defaultTextStyles()` 基础上 copy）：`body1` 15sp/20、`footnote1` 12sp/16、`subtitle` 13sp/18 SemiBold——用 miuix 表达「设置体系收紧一档」，B2/B4 迁过去的组件自动继承；Mochi 组件仍读 `CompactSettingsTextStyles`（B4 完成后删）。
- `AppTones`：深浅判定改为 `MiuixTheme.colorScheme.background.luminance() < 0.5f`（miuix `Colors` 无 `isDark` 字段）；`surfaceVariantTint()` 改读 miuix `surfaceVariant`；10 个语义色值保留。
- `ArticlePalette`：改为 `from(Colors)` 槽位派生（`of(isDark)` 走 miuix 默认浅/深色方案，带 lazy 缓存）；**底色保持浅白 `#FFFFFF`（light `background`）/ 深黑 `#000000`（dark `surface`）**，`--status-fade-end` 等零透明沿用旧格式 `rgba(...,0)`，既有 HTML/JS 断言全绿；`--accent` 变 miuix `primary`（浅 `#3482FF` / 深 `#277AF7`）；`--warn-*` 用 `error`；**唯一例外：`--ai-*` 紫色系固定（miuix 色板无紫槽），透明度深浅各一档**。
- 新增单测 `ArticlePaletteTest`（3 条）：27 个变量名与顺序、CSS 颜色合法、浅白/深黑底 + primary 派生。
- 遗留：`ArticleScreen` 仍从 `MochiTheme.colorScheme` 取 `isDark`（与 miuix 深浅同源），待 B5 壳层迁移时一并换；`--ai-btn-bg` 用 `onSurface` 透明度近似（原为灰蓝 rgba），真机复核观感。

### B2 实测结论（2027-01-02，CI run 53188723759）

- 实际调用点比批次表少（原计数把 import 行也算进去了）：`MochiSwitch` 19、`MochiListTextFieldRow` 17、`MochiListPickerRow` 14、`MochiSearchBar` 3，共 53 处、13 个文件；迁完后 Mochi 侧这四个符号零引用。
- 新增 `core/ui/MiuixControls.kt` 三个薄封装：`MiuixTextFieldRow`（外部 `value/onValueChange` ↔ miuix `TextFieldState` 双向同步）、`MiuixPickerRow`、`MiuixSearchField`；`MochiSwitch` 直接换 miuix `Switch`，不包。
- **选择行用 `WindowDropdownPreference`，不用 `Overlay*Preference`**：Overlay 变体依赖 `Scaffold` 提供的 `MiuixPopupHost`，B5 之前各页还是 Mochi 脚手架，用 Overlay 会点不开；Window 变体窗口级渲染、无宿主要求，B5 之后也不必换回。
- **`0.9.5-rc08` 没有密码行组件**（`SecureTextFieldPreference` / `SecureTextField` 只在 main 上有）：3 处 `secure = true` 退回基础 `TextField` + `OutputTransformation` 掩码（只改显示、不改 state 真值、长度不变）。代价：观感是胶囊输入框而非设置行，且 `placeholder` 的提示文案（如「已保存：sk-…」）没有对应位；真机看观感后再定是否自建密码行。
- 搜索框：`InputField` 的展开态收在封装里、首次点击才展开（不自动抢焦点）；三个调用点（搜索页 / 范围时间线 / 文章页内查找）除换组件外逻辑未动。
- 单测、`lintRelease`、`assembleRelease`（R8）全绿，未改任何既有测试。

### B3 实测结论（2027-01-02，CI run 53190720340）

- 按实际调用点重算（原批次表含 import 与反复引用）：`toast.show` 94 + `showUndo` 3（17 个文件传 `AppToastState`）；`MochiDialog` 9（含 `core/ui/UnsavedChangesGuard`）；`MochiSheet` 6（FeedsScreen 3 / ArticleScreen 1 / FeedEditorSheet 1 / TimelineEntryRows 1）；`MochiActivityIndicator` 4；`MochiPageMenuHost` 3（只有 ScopedTimelineScreen 真挂了 2 个 `MochiBarIconDropdown`，Feeds/Search 的宿主是空壳）。
- **Toast → `AppToastState`（`core/ui/AppToast.kt`）+ 根 `AppToastHost`**：委托 `SnackbarHostState`；`show(title, subtitle)` 拼成 `"title\nsubtitle"`（Snackbar 文本上限 2 行、超出省略），时长 `SnackbarDuration.Custom(2200)`；`showUndo` 用 `actionLabel` + `Custom(5000)`，只有 `SnackbarResult.ActionPerformed` 才回调。**语义差异**：原为顶部胶囊「替换当前」，现为底部 Snackbar「排队/堆叠」；`icon` 参数无对应位（项目未用）。宿主覆盖全屏但只有自身占位，加 navigationBars/ime padding。
- **Dialog → `MiuixDialog`（`core/ui/MiuixDialog.kt`）**：`WindowDialog` 窗口级渲染（不依赖 Scaffold 宿主）；沿用 `(visible, onDismissRequest, title, message, actions)` 形态与 `MiuixDialogActionRole.{Default,Cancel,Destructive}`；动作横排 `TextButton`：Cancel 中性、Destructive `error` 红底、Default 主色。
- **Sheet → `MiuixSheet`（`core/ui/MiuixSheet.kt`）**：`WindowBottomSheet`（窗口级）；原 `MochiSheetHeader` 的 title/关闭/右侧按钮迁到 `title / startAction / endAction` 参数，正文放进 `Column(verticalScroll)`；`rememberSaveableMochiSheetState()` → `rememberAppSheetState()`（`AppSheetState` 保留 `show()/hide()/isVisible`，调用点零改）；`EntryQuickActionSheet`/`FeedEditorSheet` 的 `state` 参数类型改 `AppSheetState`。
- **Loading → miuix `CircularProgressIndicator`**（`size = 24.dp`、`ProgressIndicatorDefaults.progressIndicatorColors(foregroundColor = orange)`）。
- **页面菜单**：`MochiPageMenuHost` 直接删（miuix 窗口级菜单不需要宿主）；ScopedTimelineScreen 两处 `MochiBarIconDropdown` → `WindowIconDropdownMenu(entry = DropdownEntry(items = [DropdownItem(text, icon, onClick)]))`，`onItemClick(index)` 分派改成每项自带 `onClick`，`menuOpen` 状态删除。**已知取舍**：`MochiItem.divider = true` 的分隔线未保留（`WindowIconDropdownMenu` 的 `entries` 重载可在多组之间画线，单组内不画）。
- 单测、`lintRelease`、`assembleRelease`（R8）全绿，未改任何测试。

### B4 实测结论（2027-01-02，CI run 53192482565）

- 按实际调用点重算（原批次表把 import 与注释也计入）：`MochiListRow` 60、`MochiListButton` 36、`MochiListSection` 32、`MochiListIconTile` 10、`MochiListTrailingValue` 7、`MochiListStatusChip` 6、`MochiListDisclosure` 1；`MochiListLeadingStyle` 16 处引用全部是参数行，已直接删参；`leadingSize` 3 处同删（图标块自带 `size`）。迁完这些符号在 Mochi 侧零引用；`core/ui/MochiListTrailingValue.kt` 删除。
- 新增 `core/ui/MiuixList.kt` 七个封装（调用点只换函数名与导入，参数形态保持一致）：
  - `MiuixListSection` = `SmallTitle`（分组标题，左右 28dp）+ `Card`（左右 12dp，`surfaceContainer` 圆角 16）+ 脚注 `footnote1`（左右 28dp）；12 + 16 = 28，标题与行文字左对齐（miuix 示例口径）。
  - `MiuixListRow` = `BasicComponent`（`chevron = true` 用 `ArrowPreference`，自带右侧箭头 `MiuixIcons.Symbol.Next`）；`value`/`loading`/`trailing` 进 `endActions`；`destructive` 把标题与副标题设成 `error`。
  - `MiuixListButton` = `BasicComponent` 整行按钮（primary 文字 / `destructive` 用 `error`；`centered` 用 `BasicComponent` 的 content 重载居中 `Text`）。
  - `MiuixListIconTile` 自绘圆角块（沿用 0.2237 圆角比例；仍用 Mochi 的 `LocalContentColor` 给行内 Mochi 图标传色，B6 一起换）；`MiuixListStatusChip`、`MiuixListTrailingValue`、`MiuixListDisclosure`（箭头旋转 90° 展开）同文件自绘，只用 miuix token。
- 文字阶梯（`MiuixAppTextStyles`，`RssTheme.kt`）：为配合 miuix `BasicComponent`（标题取 `headline1` 字号、Medium；副标题取 `body2` 字号），补 `headline1 = 15sp`、`body2 = 13sp`；`CompactSettingsTextStyles` 与 `FeatureSettingsScaffold` 里的 `MochiHostTheme` 嵌套已删除（Mochi 侧只剩 `RssTextStyles` 给未迁移组件兜底）。
- **lint 坑**：`MiuixList.kt` 里两处 `RoundedCornerShape` 触发 `MochiCircularCorner`（要求用 `MochiRoundedRectangle`）；这是 miuix token 自绘件，不该遵守 Mochi 形状规则，加 `@SuppressLint("MochiCircularCorner")` 放行（B7 删整套 Mochi lint 规则时一并清掉）。
- **未纳入本批（B5）**：懒加载分组 DSL `mochiListSection(key, header, footer) { row { } / rows(items) { } }`（5 个文件 11 处：TimelineShared / TimelineScreen / ScopedTimelineScreen / FeedsScreen / RulesScreen）。它靠 `LocalMochiListItemSpacing` + 分段画卡（`coverItemSpacing`）与外层 `MochiLazyCompactTitleScaffold` 的 `contentSpacing` 强绑定，必须和 B5 的 miuix 脚手架（`LazyColumn` + `Card` 分段）一起设计。本批已把其中的行换成 `MiuixListRow`，卡片表面/分段仍由 Mochi 分段提供，过渡期视觉可接受。
- **未纳入本批（B6）**：`MochiSuggestionField`（FeedEditorSheet 1 处，miuix 无「带候选建议的输入」组件）；`MochiSwipeRow`/`MochiSwipeAction`、`MochiPill`/`MochiCapsule`/`MochiCompactSurface` 等缺口中 B4 范围外的部分照旧。
- 真机观感未验证：行高 56dp（`BasicComponent` 自带 `heightIn(min = 56.dp)`，比 Mochi 的 52dp 高）、行内边距 16dp、`Card` 浅色白卡配 Mochi 脚手架的白底在 B5 换 `Scaffold(surface)` 前可能对比偏弱。

### B5 实测结论（2027-01-02，CI run 53194321253）

- 新增 `core/ui/MiuixShell.kt`：
  - `LocalAppBack`（根部提供：`nav.pop()` 失败则交系统返回 `OnBackPressedDispatcher`）、`LocalAppBottomBarInset`（替代 `LocalMochiBottomBarInset`）、`appContentBottomPadding()`（沿用旧公式：无底栏 = 导航栏 + 40dp；有底栏 = max(导航栏 + 40dp, 底栏 + 16dp)）。
  - `MiuixBackButton`（miuix `IconButton` + `MiuixIcons.Symbol.ArrowLeft`；`history` 参数保留但**长按返回历史菜单未迁移**——旧 MochiBackButton 的历史下拉依赖 Mochi 导航壳，属主动放弃的能力）；`MiuixBarIconButton`（`IconButton` 44dp）；`MiuixBarButton`（`TextButton` 透明底 + primary 文字）；`MiuixIconButton`；`MiuixButton`（`Button` 主色，并把 miuix 内容色转给 Mochi `Text`）。
  - `MiuixScrollScaffold`（替代 `MochiCompactTitleScaffold`）：`SmallTopAppBar` 或 `largeTitle = true` 时 `TopAppBar`（滚动折叠，`MiuixScrollBehavior`）+ 自带 `verticalScroll` 的 Column，左右 16dp、块间距 `contentSpacing`、底部留白 `appContentBottomPadding()`。
  - `MiuixLazyScaffold`（替代 `MochiLazyCompactTitleScaffold`）：**无 `navigationIcon`（顶层 Tab）→ `TopAppBar` 大标题折叠；有 `navigationIcon`（二级页）→ `SmallTopAppBar`**；`searchBar` 仍是 `LazyColumn` 第 0 项（随内容滚走）；`onRefresh: (suspend () -> Unit)?` 用 miuix `PullToRefresh` 包住列表（`isRefreshing` 由挂起调用在飞控制，中文文案，`topAppBarScrollBehavior` 仅大标题页接）。
- 新增 `core/ui/MiuixLazyList.kt`：`miuixListSection(key, header, footer) { row / rows }` + `LocalMiuixListItemSpacing`（由 `MiuixLazyScaffold` 提供）。沿用「项间距 + 分段盖缝」方案：非末行把自己上报高度砍掉一段项间距（`coverItemSpacing`），卡片底色按完整高度画出来盖住缝；首行上圆角 / 末行下圆角（16dp）/ 中间矩形；标题 `SmallTitle`（左右 16dp，16+16=32 与行文字对齐）、脚注 `footnote1`。5 个文件 11 处 `mochiListSection` 全部切换，`mochiListSection`/`rows` 在 Mochi 侧零引用。
- `HomeTabHost.kt` 重写：`MochiTabBar` → miuix `NavigationBar` + `NavigationBarItem`（图标用 `MiuixIcons.Symbol` 的 `Read` / `ListView` / `Settings` 转 `ImageVector`；角标用 `Badge`，空串 = 小圆点）；`MochiTabScaffoldState` → 自持 `HomeTabState` + `rememberHomeTabState()`；`MochiTabItem` → `HomeTabItem`；**保留**滚动显隐状态机（20dp 隐藏 / 16dp 恢复）、禁手势 Pager、重选回顶、`revealTick`；**移除** Mochi 玻璃背景取样（`rememberMochiBackdrop`/`mochiBackdropSource`/`LocalMochiBackdrop`/`mochiHideWhenCovered`）。
- `RssReaderApp.kt`：三 Tab 的定义改为 `HomeTabItem` + `MiuixIcons.Symbol.*.toImageVector()`；`ProvideMochiOverscroll` 删除（改 `CompositionLocalProvider(LocalAppBack provides …)`）；fallback 页换 `MiuixScrollScaffold`；`MochiTypedNavHost`/`rememberMochiTypedNavigator` 按决定保留。
- `FeatureSettingsScaffold`：改用 `MiuixScrollScaffold`，新增 `largeTitle` 参数（`SettingsScreen` 传 `true`，设置首页大标题）；其余设置子页保持小标题 + 返回键。
- 所有调用点：`MochiBackButton`→`MiuixBackButton`、`MochiBarIconButton`→`MiuixBarIconButton`、`MochiBarButton`→`MiuixBarButton`、`MochiIconButton`→`MiuixIconButton`、`MochiButton`→`MiuixButton`、`MochiLazyCompactTitleScaffold`→`MiuixLazyScaffold`；`navId`/`contentKey` 参数（旧 Mochi 导航栏变形用）删除；`ArticleScreen` 的 `railIconColors` 与 MochiButtonDefaults/MochiButtonStyle 删除；`return@…` 标签同步改名。
- **编译坑**：`MiuixScrollBehavior()` 是 `@Composable`，不能包在 `remember { }` 里；`WindowInsets.navigationBars` 需显式 import `androidx.compose.foundation.layout.navigationBars`。
- **本批未覆盖 / 留到后续**：
  - `MochiTheme`（32 处颜色/文字读取）、`MochiLucideIcon`（68 处图标）、`MochiCapsule`/`MochiPill`/`MochiCompactSurface`/`MochiRoundedRectangle`、`MochiSwipeRow`/`MochiSwipeAction`、`MochiEmptyState`、`MochiLoadMore*`、`MochiSegmentedControl`、`MochiChip*`、`MochiLightbox`、`MochiSuggestionField`、`MochiMotionTokens`、`mochiPressIndication` → B6（缺口自建 + 图标映射），`MochiIosTheme` 嵌套与 `mochiEnableEdgeToEdge` 留到 B7 收尾。
  - 真机观感未验证：大标题折叠与底栏隐藏是否同步、`PullToRefresh` 指示器在顶栏下的位置、`NavigationBar` 顶部分割线、懒加载分组卡片的分段圆角与缝隙。

### B6 实测结论（2027-01-02，CI run 53196608221）

- **范围**：B6 按依赖拆成 B6a/B6b/B6c 三条提交推进（先图标+主题读取，再缺口组件，最后滑动行）；编译、单测、`lintRelease`、`assembleRelease`（R8）全绿。`main` 里除 B7 项外已无 mochi 引用（`MochiIosTheme` 兜底主题、`mochiEnableEdgeToEdge`、`mochi-nav-typed` 导航）。B6a 首次提交因 `AppMotion.token` 缺默认参数编译失败，B6b 提交内一并修复；B6b 首跑因 `RssModels` 残留一条 `ui.feice.mochi.list.LoadMoreState` 旧 import 失败，B6c 提交内删除。
- **图标（B6a）**：新增 `core/ui/AppIcon.kt`：`AppIcon(name, modifier, size = 22.dp, tint = LocalContentColor.current, contentDescription)` → miuix `Icon` + `rememberSymbolPainter(MiuixIcons.Symbol.*, weight = SymbolWeights.Regular)`；调用点保留原 Lucide 语义名，映射集中在 `AppIconSymbols`：`x`→Close、`rss`→Messages、`refresh-cw`→Refresh、`ellipsis`→More、`star`→Star、`star-filled`→StarFill、`trash-2`→Delete、`search`→Search、`plus`→Add、`layers`→Layers、`chevron-left/right/up/down`→ChevronBackward/ChevronForward/ExpandLess/ExpandMore、`square`→Stop、`sliders-horizontal`→Tune、`share-2`→Share、`play`→Play、`pencil`→Edit、`info`→Info、`inbox`→NoContent、`globe`→OpenWithOtherApp、`folder`→Folder、`filter`→Filter、`eye-off`/`eye`→Hide/Show、`check-check`→MarkAllAsRead、`mail`/`check`→MarkAsUnread/MarkAsRead、`server`→CloudService、`sparkles`→Ai、`database`→Data、`circle-alert`→Error。**HyperOS 符号没有 RSS 字形，`rss` 暂用 `Messages`**；`SafeLucideIcon` 改为 `AppIconSymbols` 查表回退。
- **主题与文字（B6a）**：`MochiTheme.colorScheme` → `MiuixTheme.colorScheme`；`cs.onSurfaceVariant`（miuix 无此槽）→ `onSurfaceVariantSummary`；`cs.isDark` → 新增 `AppTones.appIsDark()`；`MochiTheme.textStyles.footnote` → `MiuixTheme.textStyles.footnote1`（13sp→12sp）、`.body` → `.body1`（17sp→15sp），**字号随设置体系收紧一档**；7 个页面的 `Text` 导入由 mochi 换 miuix；`MiuixShell`/`MiuixList` 里给 Mochi `LocalContentColor` 转色的包装删除（新图标/文字直接读 miuix `LocalContentColor`）。
- **形状 / 动效 / 胶囊件（B6a）**：`MochiCapsule` → `AppCapsuleShape`、`MochiRoundedRectangle(r)` → `appRoundedShape(r)`（`core/ui/AppShapes.kt`，函数上 `@SuppressLint("MochiCircularCorner")` 过渡到 B7 删规则）；`MochiMotionTokens` → `AppMotion`（Present/Pop/Control/Settle/Pulse，同一组弹簧参数 `stiffness = (2π/response)²`）。`core/ui/MochiBadges.kt` 改名 `AppCapsule.kt`：`MochiCompactSurface` → `AppCapsuleSurface`、`MochiPill` → `AppPill`，点击反馈由 `mochiPressIndication` 换 `LocalIndication.current`（miuix 按压指示）。
- **缺口组件（B6b）**：均放 `core/ui/`、只用 miuix 令牌：
  - `AppEmptyState`（`AppEmptyState.kt`）：图标区 56dp、左右 32dp、上下 24dp、间距 6dp；标题 `title3` 加粗居中，说明 `body1` 居中。
  - `LoadMoreState`/`AppLoadMore`/`LoadMoreEffect`（`AppLoadMore.kt`）：四态同旧；保留 300ms 延迟出转圈 + 500ms 最短停留；失败 `liveRegion = Polite`；重试/加载按钮用 miuix `TextButton`；`RssModels.resolveLoadMoreState` 返回类型改 `LoadMoreState`（同步改 `RssModelsAndHtmlTest` 导入与断言）。
  - `AppSegmentedControl`（`AppSegmentedControl.kt`）：`surfaceContainerHigh` 轨道 + `surfaceContainer` 选中块，各项等宽点按切换；**不做**拖拽选中块 / 果冻变形 / 触感；调用点用 `height = 32.dp / 34.dp` 替代旧 `MochiSegmentedDefaults.behavior(height = …)`。
  - `AppChip`/`AppChipGroup`（`AppChip.kt`）：未选中 `onSurfaceVariantSummary` 透明底（深 0.18 / 浅 0.10）+ `onSurface` 文字，选中 `primary` 底 + `onPrimary` 文字；组为单行 `horizontalScroll`，**去掉**两端渐隐遮罩与选中自动滚入视野（选中只由点按当前可见胶囊触发）。
  - `AppLightbox`/`AppLightboxState`/`rememberAppLightboxState`（`AppLightbox.kt`）：全屏黑底 + 右上关闭按钮 + 系统返回 + 底部 `caption` 槽位，内部 `LocalContentColor` 固定白色。**未迁移**旧灯箱的缩略图共享元素放大 / 拖拽下滑关闭 / 双击缩放。
  - `AppSuggestionField`（`AppSuggestionField.kt`）：miuix 胶囊 `TextField`（`placeholder` 作占位）+ 聚焦且候选非空时下方 `Card` 候选行（`BasicComponent`）；**未迁移**旧组件的键盘上下键 / Esc 高亮选择。
- **自研滑动行（B6c）**：`core/ui/AppSwipeRow.kt` 实现方案 C：`AppSwipeAction(label, color, onTrigger, contentColor, icon)` 与 `AppSwipeRow(actions, modifier, leadingActions, fullSwipe, fullSwipeFraction, actionWidth, content)`。
  - `fire()` 同一回调内完成「触感 Confirm → 脉冲 → 启动收回动画 → `onTrigger()`」，旧库 120ms 定格去除；重入用 `busy` 挡住直到收回动画结束。
  - 手势状态机 / 夹取 / 橡皮筋 / 松手判定逐条移植并抽为顶层纯函数：`swipeArmThreshold`、`disarmThreshold`、`effectiveOpenPx`、`clampSwipeOffset`、`resolveSwipeRelease`、`swipeActionRect`、`rubberBand`、`SwipeGroup`；`TimelineSwipeLogicTest` 13 条 JVM 单测。
  - 多动作（订阅页刷新/编辑/删除 3 个）平分露出空间；`fullSwipe = true`（时间线）武装时首个动作拉满、其余收成 0；`fullSwipe = false`（订阅/规则）超槽位走橡皮筋不触发。
  - 动作按钮：胶囊（`AppCapsuleShape`）+ 图标/文字随露出淡入放大，触发时脉冲缩放 1 + 0.03p；**未迁移**旧库的毛玻璃文字切换（`MochiBlurText`）、按压形变 / 辉光、`removesRow` 删除收起行高（本项目三处均未使用）。
  - 触感：`GestureThresholdActivate`（过阈值）/ `Confirm`（执行）；无障碍自定义操作改用 `CustomAccessibilityAction` 每项一个。
  - 调用点：`TimelineShared` 两个 builder 返回 `AppSwipeAction`（`onClick` 改名 `onTrigger`）；`FeedsScreen`（2 处 3 动作行）与 `RulesScreen`（1 处删除行）由 `MochiSwipeRow` 换 `AppSwipeRow`，`fullSwipe = false`、动作顺序、点击后弹确认框的行为不变。
- **已知行为差异 / 真机待验（K90 394×853 @3.25x）**：图标替换后的辨识度（`rss`→Messages、`globe`→OpenWithOtherApp、`sparkles`→Ai 最没把握）；字号收紧（脚注 12sp、正文 15sp）在时间线 / 文章页的可读性；分段控件与筛选胶囊的观感；灯箱翻页 / 关闭；滑动行在时间线（左右两侧、武装拉满）、订阅页（3 动作）、规则页（单删除）的手感与卡片圆角；`AppLoadMore` 的延迟转圈 / 停留；建议输入框展开候选的位置。

### B7 实测结论（2027-01-02，CI run 53198034774 / 53198581267）

- **范围**：B7 拆成 B7a（导航迁 `miuix-nav` + 去 mochi 主题/edge 兜底）与 B7b（删依赖与规则残留）；编译、单测、`lintRelease`、`assembleRelease`（R8）全绿。`main`/`test` 里 mochi 引用清零（只剩注释里的「对应旧 `MochiXxx`」说明），`libs.versions.toml` 不再有 `mochi` 条目。
- **导航（B7a）**：`AppRoute` 加 `: NavKey`；新增 `core/navigation/AppNavEntry.kt`：`AppNavEntry(uid: Long, route: AppRoute) : NavKey`，**每次 push 递增 uid 包一层**——miuix-nav 以 contentKey 当条目唯一身份，重复 contentKey 在 reconcile 时 `require` 抛异常，而本应用允许同一路由在栈里出现多次（文章 → 该源时间线 → 同源另一篇 → 再开该源）；`uid` 随栈序列化，进程重建后仍唯一（`AppRouteTest` 补一条 `AppNavEntry` 重复路由往返单测）。
- `RssReaderApp`：`rememberNavController<AppNavEntry>(AppNavEntry(0L, AppRoute.Home))` + `NavDisplay(navController, effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()))`，转场用默认 `MiuixDefault`（新页右滑入 + 前页视差 + 进入页圆角裁切）；路由分派从「每个路由一个 `entry<AppRoute.X>`」收成一个 `entry<AppNavEntry> { when (route) { … } }`（sealed 穷尽检查仍生效）。`nav.push` 改走本地 `pushRoute`；`nav.pop()` 作 `LocalAppBack` 与各页 `onSaved/onDone/onFeedDeleted` 的回退；系统返回由 `NavDisplay` 自带的预测性返回接管（栈只剩根时放行给系统），`LocalAppBack` 在根页仍兜底 `OnBackPressedDispatcher.onBackPressed()`。
- **删除的旧导航能力**：`backTitle: (String) -> String` 贯穿 12 个页面的参数与 `MiuixBackButton.history` 参数一并删除（原本只服务长按返回历史菜单，该菜单 B5 起就未迁移，`MiuixBackButton` 早已忽略它）；`MochiTypedNavHost` 的 `fallback`（旧栈里存在已删除路由时显示「页面不可用」）在 miuix-nav 没有对应入口，**改为不做兜底**——新增路由向后兼容，只有「未来删掉某个路由且旧栈里有它」才会在恢复时反序列化失败（单人使用，接受此差异）。
- **必须的版本升级**：`activity-compose` `1.10.1 → 1.13.1`：miuix-nav 的返回手势走 `androidx.navigationevent`，其 `LocalNavigationEventDispatcherOwner` 要靠 Activity 实现 `NavigationEventDispatcherOwner`（`ComponentActivity` 1.12.0 起才有；1.10.1 上 owner 为 null，`NavDisplay` 的返回处理会整体失效）。`activity-compose` 1.13.1 的 `BackHandler` 同走 navigationevent 分发器，与 `NavDisplay` 的优先级按「后组合者优先」正常生效（文章页查找栏 / 未保存守卫 / 灯箱的 `BackHandler` 都在条目内部组合，先于宿主级返回处理）。`coreKtx` 被传递升到 1.18.0。
- **JVM 21（B7a 编译坑）**：miuix `0.9.5-rc08` 全部 AAR 是 Java 21 字节码（major 65）；miuix-ui 没触发是因为它没有我们调用的 inline 函数，而 miuix-nav 的 `rememberNavController` / `entry` 是 inline —— `Cannot inline bytecode built with JVM target 21 into bytecode that is being built with JVM target 17`。修法：`compileOptions` 与 `jvmTarget` 都升到 21（CI JDK 本就是 21）。另一条路 `-Xskip-metadata-version-check` 不解决 inline 字节码版本校验，故不做。
- **其余 B7a**：`mochiEnableEdgeToEdge()` → `androidx.activity.enableEdgeToEdge()`（`MainActivity`）；`RssTheme` 去掉内层 `MochiIosTheme` 与 `RssTextStyles`（不再有 Mochi 组件需要兜底）；`MiuixBackButton` 去掉 `history`。
- **B7b 清理**：删 `mochi-compose` / `mochi-icons` / `mochi-ios` / `mochi-nav-typed` 四项依赖与 `libs.versions.toml` 的 `mochi` 版本；顺带删未使用的 `miuix-glass`（无任何 `kmp.glass`/`kmp.blur` 引用）与清单里为 `miuix-blur` 加的 `tools:overrideLibrary`；proguard 删 `-dontwarn ui.feice.mochi.**`；`lint { }` 删 14 条 `Mochi*` error 规则，`MiuixList.kt` / `AppShapes.kt` / `MiuixLazyList.kt` 的 5 处 `@SuppressLint("MochiCircularCorner")` 与 import 一并删；`androidResources` 删 `noCompress += "wav"`（原给 mochi 音效用，仓库内无 wav）；`android.yml` job/step 改名「单测与 Lint」「运行单测与 Lint」；`AGENTS.md` 第 6 条从「Follow Android Mochi Lint rules」改写为「Follow the miuix design system」，指向 `core/ui/` 的 `Miuix*`/`App*` 封装。
- **已知差异 / 真机待验（K90 394×853 @3.25x）**：页面转场观感（`MiuixDefault` 右滑 + 视差 + 屏幕圆角裁切；旧 mochi 转场与之不同）、系统预测性返回手势是否跟手（确认 `LocalNavigationEventDispatcherOwner` 生效）、同一路由重复打开再逐层返回、`blockSwipeBack` 在新导航里已无「整页右滑返回」可拦（保留但仅作手势拦截，未保存表单仍由 `BackHandler` 拦截）、`enableEdgeToEdge()` 下状态栏/导航栏图标明暗与旧 `mochiEnableEdgeToEdge` 是否一致。

### 真机验收（K90 · 2027-01-02）

- 设备 M332BF（Redmi K90 Ultra，Android 17，1280×2772 @3.25x）；无线 ADB（`adb pair` + `adb connect`，platform-tools 37.0.3）驱动 `screencap` / `uiautomator dump` / `input` / `logcat`；`animator_duration_scale 10` 慢放连拍看转场。完整报告与 26 张截图在工作区 `真机验收-20270102/`（仓库外）。
- **真机抓到 2 个 B6c 的 bug，均已修并过 CI**：
  - `AppSwipeRow` 动作层用 `fillMaxSize`，在 `LazyColumn` 项（高度约束无界）里量出 `Size(1176 × 2147483647)`，横滑必崩 `IllegalStateException: Size(...) is out of range`；改 `BoxScope.matchParentSize()`（`557d54d`，run 53228284047，装 V2.56 回归）。
  - 滑开后动作胶囊只剩蓝色空壳、图标/文字 alpha≈0：`labelAlpha` 读的是布局阶段缓存进普通数组的 rect 宽度，真机绘制期读到旧值；改为绘制期按 `revealed()/armT()` 现算 `swipeActionRect`（`ac0fe31`，run 53229157817，V2.57）。
- 通过项：进入二级页转场（慢放可见右滑入 + 前页视差 + 进入页圆角）、返回按钮逐层出栈、同路由重复压栈再逐层返回（`AppNavEntry` uid 生效）、深色模式、大标题折叠 / 底栏隐藏、下拉刷新、灯箱、分段与筛选胶囊、`WindowIconDropdownMenu`、建议输入候选、滑动行三处（时间线已读/星标 + 撤销 Snackbar、订阅 3 动作、规则删除）、搜索有/无结果与空态。
- **HyperOS 返回手势是离散提交**：拖拽中页面不跟手变形（只有系统返回气泡），松手后 `NavDisplay` 正常播 pop 动画——ROM 未向应用发 predictive progress，App 侧改不了。
- 第二轮（09:45–10:07，报告与 56 张截图同上目录）把上一轮未覆盖项全部补测通过：全部时间线 LoadMore 真实分页（406 篇 / 14 页滚到「已全部加载」）、未保存表单离开确认（服务器连接 + 规则编辑/新建）、规则「预览命中效果」（200 篇中 22 篇）与「规则隐藏」列表、OPML 导出/导入（导出 13 源 2457 字节；导入幂等「新增 0，跳过 13」）、版本与更新（检查更新：当前为测试版，远端最新 V2.27）、离线缓存与同步（预缓存 5→22 篇、频率/上限下拉、清空确认取消）、留存（保留天数下拉、永久保留时提示、临时 30 天确认框、恢复永久保留并核对服务器 `retentionDays=0`）、AI 总结/翻译两通道「保存并测试」正常（`gpt-5.6-terra` 2727ms / `Index-Translate-35B-A3B` 778ms）、订阅编辑保存链路（改名 → 保存 → 服务器变化 → 改回还原）、添加订阅面板、刷新订阅源、阅读设置即时保存（缩略图开关）、星标列表、订阅源未读空态、服务器测试连接。
- 唯一新发现（未修）：**OPML 导出文件名被系统追加 `.xml`**——保存面板默认 `rss-reader-feeds.opml`，`application/xml` 与 `.opml` 不匹配，落盘成 `rss-reader-feeds.opml.xml`；建议导出名改 `rss-reader-feeds.xml` 或换导出 MIME。
- 数据已还原（未读 18 / 订阅名 / 留存 0 / 缩略图开 / 订阅数 13）；「重新回放规则」未点（服务端批量重算 `rule_state`，可逆性差）。

## 4. 文档索引

| # | 文档 | 主要代码 | 主要批次 |
|---|---|---|---|
| 01 | [壳层与导航](./01-shell-navigation.md) | `RssReaderApp.kt`、`HomeTabHost.kt`、`core/navigation/AppRoute.kt`、`core/ui/UnsavedChangesGuard.kt` | B3 B4 B5 |
| 02 | [时间线列表与 triage](./02-timeline-triage.md) | `TimelineScreen.kt`、`TimelineShared.kt`、`TimelineEntryRows.kt`、`RssStore.kt` | B3 B4 B6 |
| 03 | [阅读页](./03-article-reader.md) | `ArticleScreen.kt`、`ArticlePalette.kt`、`SummaryMarkdownHtml.kt` | B1 B2 B3 B4 B6 |
| 04 | [订阅源与分组管理](./04-feeds-groups.md) | `FeedsScreen.kt`、`FeedEditorSheet.kt`、`OpmlSettingsScreen.kt`、`RssStore.kt` | B2 B3 B4 B6 |
| 05 | [搜索](./05-search.md) | `SearchScreen.kt`、`TimelineShared.kt` | B2 B3 B4 B6 |
| 06 | [规则引擎](./06-rules-engine.md) | `RulesScreen.kt`、`RuleEditorScreen.kt` | B2 B3 B4 B5 B6 |
| 07 | [设置体系](./07-settings.md) | `SettingsScreen.kt`、`FeatureSettingsScaffold.kt`、`SettingsFormSupport.kt` 及 6 个子页 | B2 B3 B4 B5 |
| 08 | [同步与离线缓存](./08-sync-offline.md) | `RssStore.kt`、`LocalRssStorage.kt`、`AppContainer.kt`、`BackgroundSyncWorker.kt`、`SyncScheduler.kt` | 无 UI 组件（贯穿） |
| 09 | [更新器](./09-updater.md) | `AppUpdater.kt`、`UpdateSettingsScreen.kt` | B2 B4 |
| 10 | [正文渲染契约](./10-article-rendering.md) | `ArticleHtmlBuilder.kt`、`assets/article/*`、`ArticlePalette.kt` | B1 |

## 5. 每篇文档的固定结构

1. **入口**（路由 / 文件:行）
2. **用户可见行为与状态**（空态 / 加载 / 错误 / 离线 / 并发）
3. **数据与副作用**（store / prefs / storage / API）
4. **当前用到的 Mochi 组件**（文件 → 符号，对应迁移批次）
5. **验收项**（单测 / 真机手工 / 迁移期不可改变的行为约束）
