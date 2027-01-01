# 06 规则引擎（内容规则）

> 锚定 `main@e003dd7`｜状态：已冻结（2027-01-02 确认）｜迁移状态：B2/B3/B4/B5 已迁移（文本行 / 选择行 / 开关 / Toast / 删除确认弹窗 / 列表行·图标块 / 顶栏返回·懒加载骨架与分组 DSL·下拉刷新）；B6 缺口已迁移（`AppPill`、`AppEmptyState`、`AppSwipeRow`、`AppIcon`）；B7 完成（mochi 依赖已清零）

## 1. 入口

- 入口有三处：订阅页的「内容规则」菜单项（`FeedsScreen.kt:606-615` → `onOpenRules`）、订阅源/分组操作面板里的「为此源/分组新建内容规则」（→ `onCreateRuleForFeed/Group`）、设置页「内容规则」行（`SettingsScreen.kt`）→ 都汇到 `AppRoute.Rules`（`RssReaderApp.kt:322-338`）→ `RulesScreen.kt:48`。
- 编辑：`AppRoute.RuleEditor(ruleId?, presetFeedId?, presetGroup?)`（`RssReaderApp.kt:340-350`）→ `RuleEditorScreen.kt:77`。
- 「规则隐藏」列表：`Rules` 页「查看规则隐藏的文章」（`RulesScreen.kt:127-128`）→ `AppRoute.ScopedTimeline(filterWire = "hidden", title = "规则隐藏")`（`RssReaderApp.kt:329-336`），空态见 `ScopedTimelineScreen.kt:377`「当前没有被规则隐藏的文章。」。

## 2. 用户可见行为与状态

### 2.1 规则列表 `RulesScreen`
- 顶栏：标题「内容规则」（`:81`）+ 操作「新建规则」（`:110`，`+`）。加载中「正在加载规则…」（`:119`）。
- 加载失败：「加载规则失败」（`:74`）+ 重试。
- **重新回放规则**（`:102`）：成功 toast「规则回放完成 / 处理 N 条，耗时 Xms」，失败「回放失败」。
- 入口卡片：**查看规则隐藏的文章**（副标题「检查被隐藏规则过滤掉的内容」，`:127-128`）。
- 空态（`:144-145`）：「暂无规则」+「点击右上角加号新建规则，可按关键词、域名或单源自动隐藏、折叠、打标或内嵌原页。」。
- 列表：标题「已配置规则（N）」（`:160`）+ 说明「点击规则可编辑，切换开关会自动回放，左滑可删除。」（`:161`）。
- 行内容：名称；作用域 chip（`单源 / 分组 / 全局`，`:167-169`）；动作 chips（`隐藏 / 折叠 / 标读 / 星标 / 抓原文 / 跳过AI / 自动总结 / 自动翻译`，`:173-181`）；命中说明——无条件规则显示「命中作用域内全部文章（优先级 N）」（`:184`），有多个条件时用「 且 / 或 」拼接（`:186`）。
- 开关：`store.toggleRuleEnabled(id, enabled)` → toast「已启用并回放 / 已停用并回放」（`:227`）；失败「更新失败」（`:229`）。
- 左滑删除（`MochiSwipeRow` + `MochiSwipeAction`，`:193`）：先弹确认「删除规则「X」？」+「删除后将自动重新回放剩余规则，恢复历史文章状态。」+「取消 / 删除」（`:245-248`）；成功「已删除并回放规则」，失败「删除失败」（`:257-259`）。

### 2.2 规则编辑 `RuleEditorScreen`
- 顶栏：标题「新建规则 / 编辑规则」（`:314`）+「保存」（`保存中 / 保存`，`:320`）；加载中「正在加载规则…」；异常「未找到对应规则」（`:206`）/「加载规则失败」（`:210`）。
- 表单分区：
  - **基本信息**（`:334`）：**名称**（必填；空 →「请填写规则名称」，占位「例如：默认内嵌原页 / 屏蔽推广」）；**作用域**（`全局 / 按分组 / 按单源`，`:345-376`；按分组→「选择分组」（无可选项提示「暂无可用分组，请先添加订阅源」）；按单源→「选择订阅源」（「暂无可用订阅源，请先添加订阅源」）；校验「请选择生效分组 / 请选择生效订阅源」）；**优先级**（默认 `100`，占位「100（数字越小越先执行）」）；**启用此规则**（Switch）。
  - **匹配条件**（`:409`）：留空条件 = 命中作用域内全部文章（`:410`）；**组合逻辑**：`任一 (OR)` / `全部 (AND)`（`:413-419`）；「添加条件」；每个条件卡：**匹配字段**（`标题 / 正文 / 作者 / 域名 / 源名称`）、**匹配方式**（`包含 / 不包含 / 等于 / 正则`）、**匹配值**（占位「输入关键词」/「输入正则表达式」）、**区分大小写** Switch、**删除此条件**。
  - **执行动作**（`:488-530`）：`隐藏文章`（从默认阅读列表移入「规则隐藏」）、`折叠显示`（列表中收起为单行标题）、`自动标为已读`、`自动加星标`、`自动抓取原文`（入库时自动抓取正文）、`跳过 AI 处理`（不自动触发总结和翻译）、`打开时自动总结`、`打开时自动翻译`、`打标签`（可选，如：推广 / 必读）。
  - **应用与预览**（`:533-545`）：说明「保存后立即回放存量文章 / 可随时停用或删除规则撤销」；按钮「预览命中效果」→ `正在预览…`；失败「预览失败」（`:307`）。
- 保存：成功 toast「已创建规则 / 已更新规则」；存量回放 `processed > 0` 时追加「并重放 N 篇」（`:277-278`）；失败「保存失败」（`:282`）。
- 未保存修改离开保护：`RuleEditorScreen` 经 `SettingsFormScaffold` / `rememberSettingsFormState`（`SettingsFormSupport.kt:43/47/82`）——`dirty` 时返回键/返回按钮弹离开确认，且禁止整页右滑返回。

## 3. 数据与副作用

- 读：`RssUiState.rules`、`enabledRulesCount`、`feeds`（选择器与分组列表）、规则详情（`loadRules` 内匹配后取当前）。
- 写（`RssStore`）：`loadRules`（`:904`）、`createRule`（`:927`）、`updateRule`（`:934`）、`previewRule`（`:941`）、`toggleRuleEnabled`（`:947`）、`deleteRule`（`:954`）、`replayRules`（`:961`）。
- API（`RssClient.kt`）：`getRules`(282)、`createRule`(289)、`updateRule`(304)、`previewRule`(320)、`setRuleEnabled`(335)、`deleteRule`(355)、`replayRules`(371)；请求体由 `buildRulePayload`(223) 组装。
- 模型（`RssModels.kt:221-305`）：`RuleConditionDto / RuleMatchDto / RuleActionsDto / RuleInputDto / RulePreviewSampleDto / RulePreviewResultDto / RuleDto / RuleReplayResultDto / RuleMutateResponseDto`。
- 规则变化后服务端回放会改存量文章状态；客户端 `reloadFeeds() + reloadTimeline()` 刷新（沿用现有 store 行为）。

## 4. 当前用到的 Mochi 组件

| 文件 | 符号 | 批 |
|---|---|---|
| `RulesScreen.kt` | `MochiLazyCompactTitleScaffold`、`MochiBackButton`、`MochiBarIconButton`、`MochiButton`、`MochiEmptyState`、`MochiListSection`、`MochiListRow`、`MochiListIconTile`、`MochiListLeadingStyle`、`MochiPill`、`MochiSwitch`、`MochiSwipeRow`、`MochiSwipeAction`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiLucideIcon`、`MochiToastState` | B4/B5/B3/B6/B2 |
| `RuleEditorScreen.kt` | `MochiBarButton`、`MochiDialog`/`MochiDialogAction`/`MochiDialogActionRole`、`MochiListSection`、`MochiListRow`、`MochiListButton`、`MochiListTextFieldRow`、`MochiListPickerRow`、`MochiSwitch`、`MochiPill`、`MochiTheme`、`MochiToastState` | B2/B3/B4 |
| `SettingsFormSupport.kt` | `MochiBackButton`（`SettingsFormScaffold` 顶栏返回） | B5 |

## 5. 验收项

**单测（已有，须保持绿）**
- `RssClientIntegrationTest.exercisesAllFeedRuleMaintenanceAndTimelineEndpoints`（规则 CRUD/开关/回放端点与 payload）。
- `RssModelsAndHtmlTest.parsesPhase2AiRulesRetentionAndOpmlShapes`。
- 表单可比较快照与校验逻辑集中在 `RuleEditorScreen.kt:48-76` 一带的纯函数（`ruleFieldLabel / ruleOpLabel` 等），迁移时保持可单测。

**真机手工（K90）**
- 列表：空态、加载、失败重试；新建（+）→ 保存后回列表出现；点击行编辑；开关切换有回放提示；左滑删除有确认与「已删除并回放规则」。
- 编辑器：四种作用域校验；条件 AND/OR 切换与空条件（命中全部）；每个动作打开后列表/正文/摘要行为按文案生效；预览命中效果成功/失败；保存并回放 N 篇。
- 未保存修改：按返回键/返回按钮弹确认；确认离开不保存；取消留在页面；右滑返回被屏蔽。
- 「查看规则隐藏的文章」可进入并看到被隐藏条目；规则停用后条目回到主列表。

**迁移期不可改变的行为约束**
- 表单校验文案、动作清单语义（隐藏→「规则隐藏」列表、折叠→单行标题、跳过 AI、自动总结/翻译）、预览与保存后回放语义不变。
- 删除规则确认文案与「自动重新回放剩余规则」的承诺不变。
- `RuleInputDto` 序列化口径、`buildRulePayload` 不变。
- 脏状态离开保护（确认弹窗 + 禁右滑）在换 `OverlayDialog` / `OverlayBottomSheet` / `Scaffold` 后行为一致（B3/B5 联测）。
