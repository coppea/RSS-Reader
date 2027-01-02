package cn.coppea.rssreader.feature.rss

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

internal val RULE_SCOPES: List<String> = listOf("global", "group", "feed")
internal val RULE_SCOPE_LABELS: ImmutableList<String> = persistentListOf("全局", "按分组", "按单源")

internal val RULE_MATCH_MODES: List<String> = listOf("any", "all")
internal val RULE_MATCH_MODE_LABELS: ImmutableList<String> = persistentListOf("任一 (OR)", "全部 (AND)")

internal val RULE_FIELDS: List<String> = listOf("title", "plain_text", "author", "url", "domain", "feed_title")
internal val RULE_FIELD_LABELS: ImmutableList<String> = persistentListOf("标题", "正文", "作者", "URL", "域名", "源名称")

internal val RULE_OPS: List<String> = listOf("contains", "not_contains", "equals", "regex")
internal val RULE_OP_LABELS: ImmutableList<String> = persistentListOf("包含", "不包含", "等于", "正则")

internal fun ruleFieldLabel(field: String): String =
    RULE_FIELD_LABELS.getOrElse(RULE_FIELDS.indexOf(field)) { field }

internal fun ruleOpLabel(op: String): String =
    RULE_OP_LABELS.getOrElse(RULE_OPS.indexOf(op)) { op }

@Immutable
internal data class RuleRowModel(
    val rule: RuleDto,
    val name: String,
    val scopeLabel: String,
    val conditionSummary: String,
    val visibleActionTags: ImmutableList<String>,
    val extraActionCount: Int,
    val enabled: Boolean,
    val priority: Int,
)

private const val MAX_VISIBLE_ACTION_TAGS = 3

internal fun buildRuleActionTags(actions: RuleActionsDto): List<String> = buildList {
    if (actions.hide) add("隐藏")
    if (actions.collapse) add("折叠")
    if (actions.markRead) add("标读")
    if (actions.star) add("星标")
    actions.label?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
    if (actions.autoExtract) add("抓原文")
    if (actions.skipAi) add("跳过AI")
    if (actions.autoSummary) add("自动总结")
    if (actions.autoTranslate) add("自动翻译")
}

internal fun buildRuleRowModels(
    rules: List<RuleDto>,
    feeds: List<FeedDto>,
): ImmutableList<RuleRowModel> {
    if (rules.isEmpty()) return persistentListOf()
    val feedNamesById = feeds.associate { feed ->
        feed.id to RssFormatters.displayFeedName(feed.title, feed.siteUrl)
    }
    return rules.map { rule ->
        val scopeLabel = when (rule.scope) {
            "feed" -> feedNamesById[rule.feedId] ?: "单源"
            "group" -> rule.groupName?.takeIf { it.isNotBlank() } ?: "分组"
            else -> "全局"
        }
        val allActionTags = buildRuleActionTags(rule.actions)
        val visibleTags = allActionTags.take(MAX_VISIBLE_ACTION_TAGS).toImmutableList()
        val extraCount = (allActionTags.size - visibleTags.size).coerceAtLeast(0)
        val conditionSummary = if (rule.match.conditions.isEmpty()) {
            "命中作用域内全部文章（优先级 ${rule.priority}）"
        } else {
            val joiner = if (rule.match.mode == "all") " 且 " else " 或 "
            rule.match.conditions.joinToString(joiner) { c ->
                "${ruleFieldLabel(c.field)}${ruleOpLabel(c.op)}“${c.value}”"
            }
        }
        RuleRowModel(
            rule = rule,
            name = rule.name,
            scopeLabel = scopeLabel,
            conditionSummary = conditionSummary,
            visibleActionTags = visibleTags,
            extraActionCount = extraCount,
            enabled = rule.enabled,
            priority = rule.priority,
        )
    }.toImmutableList()
}

internal fun validateRuleEditorInput(
    name: String,
    scope: String,
    selectedGroup: String,
    selectedFeedId: Long?,
    requireName: Boolean = true,
): String? = when {
    requireName && name.trim().isEmpty() -> "请填写规则名称"
    scope == "group" && selectedGroup.trim().isEmpty() ->
        if (requireName) "请选择生效分组" else "请先选择生效分组"
    scope == "feed" && selectedFeedId == null ->
        if (requireName) "请选择生效订阅源" else "请先选择生效订阅源"
    else -> null
}

internal fun buildRuleInputDto(
    name: String,
    scope: String,
    selectedFeedId: Long?,
    selectedGroup: String,
    priorityText: String,
    enabled: Boolean,
    matchMode: String,
    conditions: List<RuleConditionDto>,
    hide: Boolean,
    collapse: Boolean,
    markRead: Boolean,
    star: Boolean,
    label: String,
    autoExtract: Boolean,
    skipAi: Boolean,
    autoSummary: Boolean,
    autoTranslate: Boolean,
    replayAfter: Boolean,
): RuleInputDto = RuleInputDto(
    name = name.trim(),
    scope = scope,
    feedId = if (scope == "feed") selectedFeedId else null,
    groupName = if (scope == "group") selectedGroup.trim().takeIf { it.isNotEmpty() } else null,
    priority = priorityText.trim().toIntOrNull() ?: 100,
    enabled = enabled,
    match = RuleMatchDto(
        mode = matchMode,
        conditions = conditions.filter { it.value.trim().isNotEmpty() },
    ),
    actions = RuleActionsDto(
        hide = hide,
        collapse = collapse,
        markRead = markRead,
        star = star,
        label = label.trim().takeIf { it.isNotEmpty() },
        autoExtract = autoExtract,
        skipAi = skipAi,
        autoSummary = autoSummary,
        autoTranslate = autoTranslate,
    ),
    replayAfter = replayAfter,
)
