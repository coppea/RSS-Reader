package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MochiPill
import cn.coppea.rssreader.core.ui.UnsavedChangesLeaveGuard
import cn.coppea.rssreader.core.ui.blockSwipeBack
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme

private val RULE_SCOPES = listOf("global", "group", "feed")
private val RULE_SCOPE_LABELS = persistentListOf("全局", "按分组", "按单源")

private val RULE_MATCH_MODES = listOf("any", "all")
private val RULE_MATCH_MODE_LABELS = persistentListOf("任一 (OR)", "全部 (AND)")

private val RULE_FIELDS = listOf("title", "plain_text", "author", "url", "domain", "feed_title")
private val RULE_FIELD_LABELS = persistentListOf("标题", "正文", "作者", "URL", "域名", "源名称")

private val RULE_OPS = listOf("contains", "not_contains", "equals", "regex")
private val RULE_OP_LABELS = persistentListOf("包含", "不包含", "等于", "正则")

private val RULE_REWRITE_TARGETS = listOf("title", "html")
private val RULE_REWRITE_TARGET_LABELS = persistentListOf("标题", "正文 HTML")

internal fun ruleFieldLabel(field: String): String =
    RULE_FIELD_LABELS.getOrElse(RULE_FIELDS.indexOf(field)) { field }

internal fun ruleOpLabel(op: String): String =
    RULE_OP_LABELS.getOrElse(RULE_OPS.indexOf(op)) { op }

/** 规则编辑表单的可比较快照，用来判断有没有未保存的修改（与 buildInput 的 trim 口径一致）。 */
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
    val rewrites: List<RuleRewriteDto>,
    val replayAfter: Boolean,
)

@Composable
fun RuleEditorScreen(
    ruleId: Long?,
    presetFeedId: Long? = null,
    presetGroup: String? = null,
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onDone: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val isNew = ruleId == null

    val initialRule = remember(ruleId, state.rules) {
        if (ruleId == null) null else state.rules.firstOrNull { it.id == ruleId }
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
    var rewrites by remember(ruleId) { mutableStateOf(initialRule?.actions?.rewrites.orEmpty()) }

    var replayAfter by remember(ruleId) { mutableStateOf(true) }

    var preview by remember { mutableStateOf<RulePreviewResultDto?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val orange = appTone(AppTone.Orange)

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
        rewrites = a.rewrites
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
        rewrites = rewrites,
        replayAfter = replayAfter,
    )
    // 打开页面时的初始快照；编辑已有规则但本地还没有数据时为 null，等 loadRules 成功后补上
    var baseline by remember(ruleId) {
        mutableStateOf(if (hydrated) currentSnapshot() else null)
    }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    val dirty = baseline != null && currentSnapshot() != baseline
    val requestLeave: () -> Unit = { showLeaveConfirm = true }

    LaunchedEffect(ruleId) {
        if (state.feeds.isEmpty()) {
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

    val groups = remember(state.feeds) {
        state.feeds
            .map { it.groupName.trim().ifEmpty { "默认" } }
            .distinct()
            .sorted()
    }
    val feeds = state.feeds
    val feedLabels = remember(feeds) {
        feeds.map { RssFormatters.displayFeedName(it.title, it.siteUrl) }.toImmutableList()
    }

    fun buildInput(): RuleInputDto = RuleInputDto(
        name = name.trim(),
        scope = ruleScope,
        feedId = if (ruleScope == "feed") selectedFeedId else null,
        groupName = if (ruleScope == "group") selectedGroup.trim().takeIf { it.isNotEmpty() } else null,
        priority = priorityText.trim().toIntOrNull() ?: 100,
        enabled = enabled,
        match = RuleMatchDto(
            mode = matchMode,
            conditions = conditions.filter { it.value.trim().isNotEmpty() },
        ),
        actions = RuleActionsDto(
            hide = actionHide,
            collapse = actionCollapse,
            markRead = actionMarkRead,
            star = actionStar,
            label = actionLabel.trim().takeIf { it.isNotEmpty() },
            autoExtract = actionAutoExtract,
            skipAi = actionSkipAi,
            autoSummary = actionAutoSummary,
            autoTranslate = actionAutoTranslate,
            rewrites = rewrites.filter { it.pattern.isNotEmpty() },
        ),
        replayAfter = replayAfter,
    )

    fun save() {
        if (saving || loadingInitial) return
        if (name.trim().isEmpty()) {
            errorText = "请填写规则名称"
            return
        }
        if (ruleScope == "group" && selectedGroup.trim().isEmpty()) {
            errorText = "请选择生效分组"
            return
        }
        if (ruleScope == "feed" && selectedFeedId == null) {
            errorText = "请选择生效订阅源"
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
                val replayMsg = out.replay?.let { "并重放 ${it.processed} 篇" }.orEmpty()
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
        if (ruleScope == "group" && selectedGroup.trim().isEmpty()) {
            errorText = "请先选择生效分组"
            return
        }
        if (ruleScope == "feed" && selectedFeedId == null) {
            errorText = "请先选择生效订阅源"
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

    FeatureSettingsScaffold(
        title = if (isNew) "新建规则" else "编辑规则",
        modifier = if (dirty) Modifier.blockSwipeBack() else Modifier,
        navigationIcon = {
            MochiBackButton(
                history = if (dirty) null else backTitle,
                onClick = if (dirty) requestLeave else null,
            )
        },
        actions = {
            MochiBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = ::save,
                enabled = !saving && !loadingInitial && dirty,
                navId = "rule.editor.save",
            )
        },
    ) {
        if (loadingInitial) {
            MochiListSection {
                MochiListRow(title = "正在加载规则…", loading = true)
            }
            return@FeatureSettingsScaffold
        }

        MochiListSection(header = "基本信息") {
            MochiListTextFieldRow(
                label = "名称",
                value = name,
                onValueChange = {
                    name = it
                    errorText = null
                },
                placeholder = "例如：默认内嵌原页 / 屏蔽推广",
            )
            MochiListPickerRow(
                title = "作用域",
                options = RULE_SCOPE_LABELS,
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
                    MochiListRow(title = "选择分组", subtitle = "暂无可用分组，请先添加订阅源")
                } else {
                    MochiListPickerRow(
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
                    MochiListRow(title = "选择订阅源", subtitle = "暂无可用订阅源，请先添加订阅源")
                } else {
                    val feedIdx = feeds.indexOfFirst { it.id == selectedFeedId }.coerceAtLeast(0)
                    MochiListPickerRow(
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
            MochiListTextFieldRow(
                label = "优先级",
                value = priorityText,
                onValueChange = { priorityText = it.filter { ch -> ch.isDigit() || ch == '-' } },
                placeholder = "100（数字越小越先执行）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            MochiListRow(
                title = "启用此规则",
                trailing = {
                    MochiSwitch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                    )
                },
            )
        }

        MochiListSection(
            header = "匹配条件",
            footer = "留空条件时，将命中当前作用域内的全部文章。",
        ) {
            MochiListPickerRow(
                title = "组合逻辑",
                options = RULE_MATCH_MODE_LABELS,
                selectedIndex = RULE_MATCH_MODES.indexOf(matchMode).coerceAtLeast(0),
                onSelect = { idx -> matchMode = RULE_MATCH_MODES.getOrElse(idx) { "any" } },
            )
            MochiListButton(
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
            MochiListSection(header = "条件 ${idx + 1}") {
                MochiListPickerRow(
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
                MochiListPickerRow(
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
                MochiListTextFieldRow(
                    label = "匹配值",
                    value = cond.value,
                    onValueChange = { nextVal ->
                        conditions = conditions.mapIndexed { i, item ->
                            if (i == idx) item.copy(value = nextVal) else item
                        }
                    },
                    placeholder = if (cond.op == "regex") "输入正则表达式" else "输入关键词",
                )
                MochiListRow(
                    title = "区分大小写",
                    trailing = {
                        MochiSwitch(
                            checked = cond.caseSensitive,
                            onCheckedChange = { checked ->
                                conditions = conditions.mapIndexed { i, item ->
                                    if (i == idx) item.copy(caseSensitive = checked) else item
                                }
                            },
                        )
                    },
                )
                MochiListButton(
                    text = "删除此条件",
                    destructive = true,
                    onClick = {
                        conditions = conditions.filterIndexed { i, _ -> i != idx }
                    },
                )
            }
        }

        MochiListSection(header = "执行动作") {
            MochiListRow(
                title = "隐藏文章",
                subtitle = "从默认阅读列表移入「规则隐藏」",
                trailing = { MochiSwitch(checked = actionHide, onCheckedChange = { actionHide = it }) },
            )
            MochiListRow(
                title = "折叠显示",
                subtitle = "列表中收起为单行标题",
                trailing = { MochiSwitch(checked = actionCollapse, onCheckedChange = { actionCollapse = it }) },
            )
            MochiListRow(
                title = "自动标为已读",
                trailing = { MochiSwitch(checked = actionMarkRead, onCheckedChange = { actionMarkRead = it }) },
            )
            MochiListRow(
                title = "自动加星标",
                trailing = { MochiSwitch(checked = actionStar, onCheckedChange = { actionStar = it }) },
            )
            MochiListRow(
                title = "自动抓取原文",
                subtitle = "入库时自动抓取正文",
                trailing = { MochiSwitch(checked = actionAutoExtract, onCheckedChange = { actionAutoExtract = it }) },
            )
            MochiListRow(
                title = "跳过 AI 处理",
                subtitle = "不自动触发总结和翻译",
                trailing = { MochiSwitch(checked = actionSkipAi, onCheckedChange = { actionSkipAi = it }) },
            )
            MochiListRow(
                title = "打开时自动总结",
                trailing = { MochiSwitch(checked = actionAutoSummary, onCheckedChange = { actionAutoSummary = it }) },
            )
            MochiListRow(
                title = "打开时自动翻译",
                trailing = { MochiSwitch(checked = actionAutoTranslate, onCheckedChange = { actionAutoTranslate = it }) },
            )
            MochiListTextFieldRow(
                label = "打标签",
                value = actionLabel,
                onValueChange = { actionLabel = it },
                placeholder = "可选，如：推广 / 必读",
            )
        }

        MochiListSection(
            header = "内容改写（可选）",
            footer = "改写只改变阅读、摘要与翻译看到的文本，不会破坏服务端原文库。",
        ) {
            MochiListButton(
                text = "添加改写规则",
                onClick = {
                    rewrites = rewrites + RuleRewriteDto(
                        target = "html",
                        pattern = "",
                        replacement = "",
                        isRegex = false,
                    )
                },
            )
        }

        rewrites.forEachIndexed { idx, rw ->
            MochiListSection(header = "改写 ${idx + 1}") {
                MochiListPickerRow(
                    title = "改写目标",
                    options = RULE_REWRITE_TARGET_LABELS,
                    selectedIndex = RULE_REWRITE_TARGETS.indexOf(rw.target).coerceAtLeast(0),
                    onSelect = { tIdx ->
                        val nextTarget = RULE_REWRITE_TARGETS.getOrElse(tIdx) { "html" }
                        rewrites = rewrites.mapIndexed { i, item ->
                            if (i == idx) item.copy(target = nextTarget) else item
                        }
                    },
                )
                MochiListTextFieldRow(
                    label = "查找",
                    value = rw.pattern,
                    onValueChange = { nextPat ->
                        rewrites = rewrites.mapIndexed { i, item ->
                            if (i == idx) item.copy(pattern = nextPat) else item
                        }
                    },
                    placeholder = if (rw.isRegex) "正则表达式" else "要查找的内容",
                )
                MochiListTextFieldRow(
                    label = "替换为",
                    value = rw.replacement,
                    onValueChange = { nextRep ->
                        rewrites = rewrites.mapIndexed { i, item ->
                            if (i == idx) item.copy(replacement = nextRep) else item
                        }
                    },
                    placeholder = "留空表示删除匹配内容",
                )
                MochiListRow(
                    title = "使用正则",
                    trailing = {
                        MochiSwitch(
                            checked = rw.isRegex,
                            onCheckedChange = { checked ->
                                rewrites = rewrites.mapIndexed { i, item ->
                                    if (i == idx) item.copy(isRegex = checked) else item
                                }
                            },
                        )
                    },
                )
                MochiListButton(
                    text = "删除此改写",
                    destructive = true,
                    onClick = {
                        rewrites = rewrites.filterIndexed { i, _ -> i != idx }
                    },
                )
            }
        }

        MochiListSection(header = "应用与预览") {
            MochiListRow(
                title = "保存后立即回放存量文章",
                subtitle = "可随时停用或删除规则撤销",
                trailing = {
                    MochiSwitch(
                        checked = replayAfter,
                        onCheckedChange = { replayAfter = it },
                    )
                },
            )
            MochiListButton(
                text = if (previewing) "正在预览…" else "预览命中效果",
                onClick = ::runPreview,
            )
        }

        preview?.let { res ->
            MochiListSection(
                header = "预览结果（最近 ${res.checked} 篇中命中 ${res.matched} 篇）",
            ) {
                if (res.samples.isEmpty()) {
                    MochiListRow(title = "暂无命中示例")
                } else {
                    res.samples.forEach { sample ->
                        MochiListRow(
                            title = sample.title.ifBlank { "无标题" },
                            leading = {
                                MochiPill(
                                    text = sample.feedTitle.ifBlank { "订阅源" },
                                    tint = orange,
                                    maxWidth = 96.dp,
                                )
                            },
                        )
                    }
                }
            }
        }

        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText.orEmpty(),
                style = MochiTheme.textStyles.footnote,
                color = MochiTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (!isNew) {
            MochiListSection {
                MochiListButton(
                    text = "删除此规则",
                    destructive = true,
                    centered = true,
                    onClick = { confirmDelete = true },
                )
            }
        }
    }

    MochiDialog(
        visible = confirmDelete,
        onDismissRequest = { confirmDelete = false },
        title = "删除规则「$name」？",
        message = "删除后将自动重新回放剩余规则，恢复历史文章状态。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmDelete = false
            },
            MochiDialogAction("删除", MochiDialogActionRole.Destructive) {
                val id = ruleId ?: return@MochiDialogAction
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

    UnsavedChangesLeaveGuard(
        dirty = dirty,
        confirmVisible = showLeaveConfirm,
        onConfirmVisibleChange = { showLeaveConfirm = it },
        onDiscard = onDone,
    )
}
