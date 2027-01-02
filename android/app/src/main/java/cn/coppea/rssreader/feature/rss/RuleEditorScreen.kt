package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.AppSegmentedControl
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixPickerRow
import cn.coppea.rssreader.core.ui.MiuixSwitchRow
import cn.coppea.rssreader.core.ui.MiuixTextFieldRow
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
private data class RuleEditorSlice(
    val rules: List<RuleDto>,
    val feeds: List<FeedDto>,
)

/** 规则编辑表单的可比较快照，用来判断有没有未保存的修改（与 buildRuleInputDto 的 trim 口径一致）。 */
private data class RuleEditorSnapshot(
    val name: String,
    val scope: String,
    val group: String,
    val feedId: Long?,
    val priority: String,
    val enabled: Boolean,
    val matchMode: String,
    val conditions: List<RuleConditionDto>,
    val hide: Boolean,
    val collapse: Boolean,
    val markRead: Boolean,
    val star: Boolean,
    val autoExtract: Boolean,
    val skipAi: Boolean,
    val autoSummary: Boolean,
    val autoTranslate: Boolean,
    val label: String,
    val replayAfter: Boolean,
)

@Composable
fun RuleEditorScreen(
    ruleId: Long?,
    presetFeedId: Long? = null,
    presetGroup: String? = null,
    store: RssStore,
    toast: AppToastState,
    onDone: () -> Unit,
) {
    val initialSlice = remember(store) {
        val s = store.state.value
        RuleEditorSlice(rules = s.rules, feeds = s.feeds)
    }
    val slice by remember(store) {
        store.state
            .map { s -> RuleEditorSlice(rules = s.rules, feeds = s.feeds) }
            .distinctUntilChanged()
    }.collectAsState(initial = initialSlice)

    val scope = rememberCoroutineScope()
    val isNew = ruleId == null

    val initialRule = remember(ruleId, slice.rules) {
        if (ruleId == null) null else slice.rules.firstOrNull { it.id == ruleId }
    }

    var hydrated by remember(ruleId) { mutableStateOf(isNew || initialRule != null) }
    var loadingInitial by remember(ruleId) { mutableStateOf(!isNew && initialRule == null) }

    var name by remember(ruleId) { mutableStateOf(initialRule?.name.orEmpty()) }
    var ruleScope by remember(ruleId, presetFeedId, presetGroup) {
        mutableStateOf(
            when {
                initialRule != null -> initialRule.scope
                isNew && presetFeedId != null -> "feed"
                isNew && !presetGroup.isNullOrBlank() -> "group"
                else -> "global"
            },
        )
    }
    var selectedGroup by remember(ruleId, presetGroup) {
        mutableStateOf(
            initialRule?.groupName.orEmpty().ifBlank { if (isNew) presetGroup.orEmpty() else "" },
        )
    }
    var selectedFeedId by remember(ruleId, presetFeedId) {
        mutableStateOf(initialRule?.feedId ?: if (isNew) presetFeedId else null)
    }
    var priorityText by remember(ruleId) { mutableStateOf((initialRule?.priority ?: 100).toString()) }
    var enabled by remember(ruleId) { mutableStateOf(initialRule?.enabled ?: true) }

    var matchMode by remember(ruleId) { mutableStateOf(initialRule?.match?.mode ?: "any") }
    var conditions by remember(ruleId) {
        mutableStateOf(initialRule?.match?.conditions.orEmpty())
    }

    var actionHide by remember(ruleId) { mutableStateOf(initialRule?.actions?.hide ?: false) }
    var actionCollapse by remember(ruleId) { mutableStateOf(initialRule?.actions?.collapse ?: false) }
    var actionMarkRead by remember(ruleId) { mutableStateOf(initialRule?.actions?.markRead ?: false) }
    var actionStar by remember(ruleId) { mutableStateOf(initialRule?.actions?.star ?: false) }
    var actionAutoExtract by remember(ruleId) { mutableStateOf(initialRule?.actions?.autoExtract ?: false) }
    var actionSkipAi by remember(ruleId) { mutableStateOf(initialRule?.actions?.skipAi ?: false) }
    var actionAutoSummary by remember(ruleId) { mutableStateOf(initialRule?.actions?.autoSummary ?: false) }
    var actionAutoTranslate by remember(ruleId) { mutableStateOf(initialRule?.actions?.autoTranslate ?: false) }
    var actionLabel by remember(ruleId) { mutableStateOf(initialRule?.actions?.label.orEmpty()) }

    var replayAfter by remember(ruleId) { mutableStateOf(true) }

    var preview by remember { mutableStateOf<RulePreviewResultDto?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun applyRule(rule: RuleDto) {
        name = rule.name
        ruleScope = rule.scope
        selectedGroup = rule.groupName.orEmpty()
        selectedFeedId = rule.feedId
        priorityText = rule.priority.toString()
        enabled = rule.enabled
        matchMode = rule.match.mode
        conditions = rule.match.conditions
        val a = rule.actions
        actionHide = a.hide
        actionCollapse = a.collapse
        actionMarkRead = a.markRead
        actionStar = a.star
        actionAutoExtract = a.autoExtract
        actionSkipAi = a.skipAi
        actionAutoSummary = a.autoSummary
        actionAutoTranslate = a.autoTranslate
        actionLabel = a.label.orEmpty()
    }

    fun currentSnapshot(): RuleEditorSnapshot = RuleEditorSnapshot(
        name = name.trim(),
        scope = ruleScope,
        group = if (ruleScope == "group") selectedGroup.trim() else "",
        feedId = if (ruleScope == "feed") selectedFeedId else null,
        priority = priorityText.trim(),
        enabled = enabled,
        matchMode = matchMode,
        conditions = conditions,
        hide = actionHide,
        collapse = actionCollapse,
        markRead = actionMarkRead,
        star = actionStar,
        autoExtract = actionAutoExtract,
        skipAi = actionSkipAi,
        autoSummary = actionAutoSummary,
        autoTranslate = actionAutoTranslate,
        label = actionLabel.trim(),
        replayAfter = replayAfter,
    )

    // 打开页面时的初始快照；编辑已有规则但本地还没有数据时为 null，等 loadRules 成功后补上
    var baseline by remember(ruleId) {
        mutableStateOf(if (hydrated) currentSnapshot() else null)
    }
    val form = rememberSettingsFormState()
    val dirty = baseline != null && currentSnapshot() != baseline

    LaunchedEffect(ruleId) {
        if (store.state.value.feeds.isEmpty()) {
            store.reloadFeeds()
        }
        if (!isNew && !hydrated) {
            loadingInitial = true
            store.loadRules()
                .onSuccess { list ->
                    val found = list.firstOrNull { it.id == ruleId }
                    if (found != null) {
                        applyRule(found)
                        baseline = currentSnapshot()
                        hydrated = true
                    } else {
                        errorText = "未找到对应规则"
                    }
                }
                .onFailure { err ->
                    errorText = err.message ?: "加载规则失败"
                }
            loadingInitial = false
        }
    }

    val groups = remember(slice.feeds) { groupFeedNames(slice.feeds) }
    val feeds = slice.feeds
    val feedLabels = remember(feeds) {
        feeds.map { RssFormatters.displayFeedName(it.title, it.siteUrl) }.toImmutableList()
    }

    fun buildInput(): RuleInputDto = buildRuleInputDto(
        name = name,
        scope = ruleScope,
        selectedFeedId = selectedFeedId,
        selectedGroup = selectedGroup,
        priorityText = priorityText,
        enabled = enabled,
        matchMode = matchMode,
        conditions = conditions,
        hide = actionHide,
        collapse = actionCollapse,
        markRead = actionMarkRead,
        star = actionStar,
        label = actionLabel,
        autoExtract = actionAutoExtract,
        skipAi = actionSkipAi,
        autoSummary = actionAutoSummary,
        autoTranslate = actionAutoTranslate,
        replayAfter = replayAfter,
    )

    fun save() {
        if (saving || loadingInitial) return
        val validationError = validateRuleEditorInput(
            name = name,
            scope = ruleScope,
            selectedGroup = selectedGroup,
            selectedFeedId = selectedFeedId,
            requireName = true,
        )
        if (validationError != null) {
            errorText = validationError
            return
        }
        saving = true
        errorText = null
        val input = buildInput()
        scope.launch {
            val res = if (isNew) {
                store.createRule(input)
            } else {
                store.updateRule(ruleId, input)
            }
            saving = false
            res.onSuccess { out ->
                val replayMsg = when {
                    out.replay != null -> "并重放 ${out.replay.processed} 篇"
                    out.replayQueued -> "，后台回放中"
                    else -> ""
                }
                val verb = if (isNew) "已创建规则" else "已更新规则"
                toast.show("$verb$replayMsg")
                onDone()
            }.onFailure { err ->
                errorText = err.message ?: "保存失败"
            }
        }
    }

    fun runPreview() {
        if (previewing) return
        val validationError = validateRuleEditorInput(
            name = name,
            scope = ruleScope,
            selectedGroup = selectedGroup,
            selectedFeedId = selectedFeedId,
            requireName = false,
        )
        if (validationError != null) {
            errorText = validationError
            return
        }
        previewing = true
        errorText = null
        preview = null
        val input = buildInput()
        scope.launch {
            store.previewRule(input)
                .onSuccess { res ->
                    preview = res
                }
                .onFailure { err ->
                    errorText = err.message ?: "预览失败"
                }
            previewing = false
        }
    }

    SettingsFormScaffold(
        title = if (isNew) "新建规则" else "编辑规则",
        dirty = dirty,
        form = form,
        actions = {
            MiuixBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = ::save,
                enabled = !saving && !loadingInitial && dirty,
            )
        },
    ) {
        if (loadingInitial) {
            MiuixListSection {
                MiuixListRow(title = "正在加载规则…", loading = true)
            }
            return@SettingsFormScaffold
        }

        MiuixListSection(header = "基本信息") {
            MiuixTextFieldRow(
                title = "名称",
                value = name,
                onValueChange = {
                    name = it
                    errorText = null
                },
                placeholder = "例如：屏蔽推广 / 关注作者",
            )
            RuleSegmentedRow(
                title = "作用域",
                items = RULE_SCOPE_LABELS,
                selectedIndex = RULE_SCOPES.indexOf(ruleScope).coerceAtLeast(0),
                onSelect = { idx ->
                    val next = RULE_SCOPES.getOrElse(idx) { "global" }
                    ruleScope = next
                    if (next == "group" && selectedGroup.isBlank()) {
                        selectedGroup = groups.firstOrNull().orEmpty()
                    } else if (next == "feed" && selectedFeedId == null) {
                        selectedFeedId = feeds.firstOrNull()?.id
                    }
                    errorText = null
                },
            )
            if (ruleScope == "group") {
                if (groups.isEmpty()) {
                    MiuixListRow(title = "选择分组", subtitle = "暂无可用分组，请先添加订阅源")
                } else {
                    MiuixPickerRow(
                        title = "选择分组",
                        options = groups.toImmutableList(),
                        selectedIndex = groups.indexOf(selectedGroup).coerceAtLeast(0),
                        onSelect = { idx ->
                            selectedGroup = groups.getOrElse(idx) { "" }
                            errorText = null
                        },
                    )
                }
            }
            if (ruleScope == "feed") {
                if (feeds.isEmpty()) {
                    MiuixListRow(title = "选择订阅源", subtitle = "暂无可用订阅源，请先添加订阅源")
                } else {
                    val feedIdx = feeds.indexOfFirst { it.id == selectedFeedId }.coerceAtLeast(0)
                    MiuixPickerRow(
                        title = "选择订阅源",
                        options = feedLabels,
                        selectedIndex = feedIdx,
                        onSelect = { idx ->
                            selectedFeedId = feeds.getOrNull(idx)?.id
                            errorText = null
                        },
                    )
                }
            }
            MiuixTextFieldRow(
                title = "优先级",
                value = priorityText,
                onValueChange = { priorityText = it.filter { ch -> ch.isDigit() || ch == '-' } },
                placeholder = "100（数字越小越先执行）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            MiuixSwitchRow(
                title = "启用此规则",
                checked = enabled,
                onCheckedChange = { enabled = it },
            )
        }

        MiuixListSection(
            header = "匹配条件",
            footer = "留空条件时，将命中当前作用域内的全部文章。",
        ) {
            RuleSegmentedRow(
                title = "组合逻辑",
                items = RULE_MATCH_MODE_LABELS,
                selectedIndex = RULE_MATCH_MODES.indexOf(matchMode).coerceAtLeast(0),
                onSelect = { idx -> matchMode = RULE_MATCH_MODES.getOrElse(idx) { "any" } },
            )
            MiuixListButton(
                text = "添加条件",
                onClick = {
                    conditions = conditions + RuleConditionDto(
                        field = "title",
                        op = "contains",
                        value = "",
                        caseSensitive = false,
                    )
                },
            )
        }

        conditions.forEachIndexed { idx, cond ->
            MiuixListSection(header = "条件 ${idx + 1}") {
                MiuixPickerRow(
                    title = "匹配字段",
                    options = RULE_FIELD_LABELS,
                    selectedIndex = RULE_FIELDS.indexOf(cond.field).coerceAtLeast(0),
                    onSelect = { fIdx ->
                        val nextField = RULE_FIELDS.getOrElse(fIdx) { "title" }
                        conditions = conditions.mapIndexed { i, item ->
                            if (i == idx) item.copy(field = nextField) else item
                        }
                    },
                )
                MiuixPickerRow(
                    title = "匹配方式",
                    options = RULE_OP_LABELS,
                    selectedIndex = RULE_OPS.indexOf(cond.op).coerceAtLeast(0),
                    onSelect = { oIdx ->
                        val nextOp = RULE_OPS.getOrElse(oIdx) { "contains" }
                        conditions = conditions.mapIndexed { i, item ->
                            if (i == idx) item.copy(op = nextOp) else item
                        }
                    },
                )
                MiuixTextFieldRow(
                    title = "匹配值",
                    value = cond.value,
                    onValueChange = { nextVal ->
                        conditions = conditions.mapIndexed { i, item ->
                            if (i == idx) item.copy(value = nextVal) else item
                        }
                    },
                    placeholder = if (cond.op == "regex") "输入正则表达式" else "输入关键词",
                )
                MiuixSwitchRow(
                    title = "区分大小写",
                    checked = cond.caseSensitive,
                    onCheckedChange = { checked ->
                        conditions = conditions.mapIndexed { i, item ->
                            if (i == idx) item.copy(caseSensitive = checked) else item
                        }
                    },
                )
                MiuixListButton(
                    text = "删除此条件",
                    destructive = true,
                    onClick = {
                        conditions = conditions.filterIndexed { i, _ -> i != idx }
                    },
                )
            }
        }

        MiuixListSection(header = "列表与阅读动作") {
            MiuixSwitchRow(
                title = "隐藏文章",
                subtitle = "从默认阅读列表移入「规则隐藏」",
                checked = actionHide,
                onCheckedChange = { checked ->
                    actionHide = checked
                    if (checked) actionCollapse = false
                },
            )
            MiuixSwitchRow(
                title = "折叠显示",
                subtitle = "列表中收起为单行标题",
                checked = actionCollapse,
                onCheckedChange = { checked ->
                    actionCollapse = checked
                    if (checked) actionHide = false
                },
            )
            MiuixSwitchRow(
                title = "自动标为已读",
                checked = actionMarkRead,
                onCheckedChange = { actionMarkRead = it },
            )
            MiuixSwitchRow(
                title = "自动加星标",
                checked = actionStar,
                onCheckedChange = { actionStar = it },
            )
            MiuixTextFieldRow(
                title = "打标签",
                value = actionLabel,
                onValueChange = { actionLabel = it },
                placeholder = "可选，如：推广 / 必读",
            )
        }

        MiuixListSection(header = "正文与 AI 动作") {
            MiuixSwitchRow(
                title = "自动抓取原文",
                subtitle = "入库时自动抓取正文",
                checked = actionAutoExtract,
                onCheckedChange = { actionAutoExtract = it },
            )
            MiuixSwitchRow(
                title = "跳过 AI 处理",
                subtitle = "不自动触发总结和翻译",
                checked = actionSkipAi,
                onCheckedChange = { checked ->
                    actionSkipAi = checked
                    if (checked) {
                        actionAutoSummary = false
                        actionAutoTranslate = false
                    }
                },
            )
            MiuixSwitchRow(
                title = "打开时自动总结",
                checked = actionAutoSummary,
                onCheckedChange = { checked ->
                    actionAutoSummary = checked
                    if (checked) actionSkipAi = false
                },
            )
            MiuixSwitchRow(
                title = "打开时自动翻译",
                checked = actionAutoTranslate,
                onCheckedChange = { checked ->
                    actionAutoTranslate = checked
                    if (checked) actionSkipAi = false
                },
            )
        }

        MiuixListSection(header = "应用与预览") {
            MiuixSwitchRow(
                title = "保存后立即回放存量文章",
                subtitle = "可随时停用或删除规则撤销",
                checked = replayAfter,
                onCheckedChange = { replayAfter = it },
            )
            MiuixListButton(
                text = if (previewing) "正在预览…" else "预览命中效果",
                onClick = ::runPreview,
            )
        }

        preview?.let { res ->
            MiuixListSection(
                header = "预览结果（最近 ${res.checked} 篇中命中 ${res.matched} 篇）",
            ) {
                if (res.samples.isEmpty()) {
                    MiuixListRow(title = "暂无命中示例")
                } else {
                    res.samples.forEach { sample ->
                        MiuixListRow(
                            title = sample.title.ifBlank { "无标题" },
                            subtitle = sample.feedTitle.ifBlank { "订阅源" },
                        )
                    }
                }
            }
        }

        if (!errorText.isNullOrBlank()) {
            SettingsErrorRow(
                title = "操作失败",
                message = errorText.orEmpty(),
            )
        }

        if (!isNew) {
            MiuixListSection {
                MiuixListButton(
                    text = "删除此规则",
                    destructive = true,
                    centered = true,
                    onClick = { confirmDelete = true },
                )
            }
        }
    }

    MiuixDialog(
        visible = confirmDelete,
        onDismissRequest = { confirmDelete = false },
        title = "删除规则「$name」？",
        message = "删除后将自动重新回放剩余规则，恢复历史文章状态。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                confirmDelete = false
            },
            MiuixDialogAction("删除", MiuixDialogActionRole.Destructive) {
                val id = ruleId ?: return@MiuixDialogAction
                confirmDelete = false
                scope.launch {
                    store.deleteRule(id)
                        .onSuccess {
                            toast.show("已删除并回放规则")
                            onDone()
                        }
                        .onFailure { toast.show("删除失败", subtitle = it.message) }
                }
            },
        ),
    )

    SettingsLeaveGuard(form = form, dirty = dirty, onDiscard = onDone)
}

@Composable
private fun RuleSegmentedRow(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
            color = MiuixTheme.colorScheme.onBackground,
        )
        AppSegmentedControl(
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            items = items,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
