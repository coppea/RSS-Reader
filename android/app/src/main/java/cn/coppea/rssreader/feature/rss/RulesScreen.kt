package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MochiPill
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Switch
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiSwipeAction
import ui.feice.mochi.list.MochiSwipeRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RulesScreen(
    store: RssStore,
    toast: AppToastState,
    backTitle: (String) -> String,
    onCreateRule: () -> Unit,
    onEditRule: (Long) -> Unit,
    onOpenHidden: () -> Unit = {},
) {
    val state by store.state.collectAsState()
    val rules = state.rules
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(rules.isEmpty()) }
    var replaying by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<RuleDto?>(null) }

    val red = appTone(AppTone.Red)
    val blue = appTone(AppTone.Blue)
    val purple = appTone(AppTone.Purple)
    val slate = appTone(AppTone.Slate)

    suspend fun reload() {
        loading = true
        if (state.feeds.isEmpty()) {
            store.reloadFeeds()
        }
        store.loadRules()
            .onFailure { toast.show("加载规则失败", subtitle = it.message) }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    MochiLazyCompactTitleScaffold(
        title = "内容规则",
        navigationIcon = { MochiBackButton(history = backTitle) },
        actions = {
            MochiBarIconButton(
                onClick = {
                    if (replaying) return@MochiBarIconButton
                    replaying = true
                    scope.launch {
                        store.replayRules()
                            .onSuccess { res ->
                                toast.show(
                                    "规则回放完成",
                                    subtitle = "处理 ${res.processed} 条，耗时 ${res.durationMs}ms",
                                )
                            }
                            .onFailure { toast.show("回放失败", subtitle = it.message) }
                        replaying = false
                    }
                },
                navId = "rules.replay",
                contentKey = "replay",
                modifier = Modifier.semantics { contentDescription = "重新回放规则" },
            ) {
                MochiLucideIcon("play", size = 19.dp)
            }
            MochiBarIconButton(
                onClick = onCreateRule,
                navId = "rules.add",
                contentKey = "add",
                modifier = Modifier.semantics { contentDescription = "新建规则" },
            ) {
                MochiLucideIcon("plus", size = 19.dp)
            }
        },
        onRefresh = { reload() },
    ) {
        if (loading && rules.isEmpty()) {
            mochiListSection(key = "loading") {
                row(key = "spin") { MochiListRow(title = "正在加载规则…", loading = true) }
            }
            return@MochiLazyCompactTitleScaffold
        }

        mochiListSection(key = "rule-hidden") {
            row(key = "rule-hidden-row") {
                MochiListRow(
                    title = "查看规则隐藏的文章",
                    subtitle = "检查被隐藏规则过滤掉的内容",
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leading = {
                        MochiListIconTile(containerColor = slate) {
                            MochiLucideIcon("eye-off", size = 16.dp)
                        }
                    },
                    chevron = true,
                    onClick = onOpenHidden,
                )
            }
        }

        if (rules.isEmpty()) {
            item(key = "empty") {
                MochiEmptyState(
                    title = "暂无规则",
                    message = "点击右上角加号新建规则，可按关键词、域名或单源自动隐藏、折叠、打标或内嵌原页。",
                    icon = { MochiLucideIcon("filter", size = 34.dp, tint = slate) },
                    action = {
                        MochiButton(onClick = onCreateRule) {
                            Text("新建规则")
                        }
                    },
                    modifier = Modifier.padding(top = 40.dp),
                )
            }
            return@MochiLazyCompactTitleScaffold
        }

        mochiListSection(
            key = "rules",
            header = "已配置规则（${rules.size}）",
            footer = "点击规则可编辑，切换开关会自动回放，左滑可删除。",
        ) {
            rows(rules, key = { it.id }) { rule ->
                val scopeLabel = when (rule.scope) {
                    "feed" -> state.feeds.firstOrNull { it.id == rule.feedId }
                        ?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) }
                        ?: "单源"
                    "group" -> rule.groupName?.takeIf { it.isNotBlank() } ?: "分组"
                    else -> "全局"
                }
                val actionTags = buildList {
                    val a = rule.actions
                    if (a.hide) add("隐藏")
                    if (a.collapse) add("折叠")
                    if (a.markRead) add("标读")
                    if (a.star) add("星标")
                    if (!a.label.isNullOrBlank()) add(a.label)
                    if (a.autoExtract) add("抓原文")
                    if (a.skipAi) add("跳过AI")
                    if (a.autoSummary) add("自动总结")
                    if (a.autoTranslate) add("自动翻译")
                }
                val condSummary = if (rule.match.conditions.isEmpty()) {
                    "命中作用域内全部文章（优先级 ${rule.priority}）"
                } else {
                    val joiner = if (rule.match.mode == "all") " 且 " else " 或 "
                    rule.match.conditions.joinToString(joiner) { c ->
                        "${ruleFieldLabel(c.field)}${ruleOpLabel(c.op)}“${c.value}”"
                    }
                }

                val deleteAction = MochiSwipeAction(
                    label = "删除",
                    color = red,
                    onClick = { pendingDelete = rule },
                    icon = { tint -> MochiLucideIcon("trash-2", size = 18.dp, tint = tint) },
                )

                MochiSwipeRow(
                    actions = listOf(deleteAction),
                    fullSwipe = false,
                ) {
                    MochiListRow(
                        title = rule.name,
                        subtitle = condSummary,
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FlowRow(
                                    modifier = Modifier.weight(1f, fill = false),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    MochiPill(text = scopeLabel, tint = blue, maxWidth = 100.dp)
                                    actionTags.take(2).forEach { tag ->
                                        MochiPill(text = tag, tint = purple)
                                    }
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { checked ->
                                        scope.launch {
                                            store.toggleRuleEnabled(rule.id, checked)
                                                .onSuccess {
                                                    toast.show(if (checked) "已启用并回放" else "已停用并回放")
                                                }
                                                .onFailure { toast.show("更新失败", subtitle = it.message) }
                                        }
                                    },
                                )
                            }
                        },
                        onClick = { onEditRule(rule.id) },
                    )
                }
            }
        }
    }

    MiuixDialog(
        visible = pendingDelete != null,
        onDismissRequest = { pendingDelete = null },
        title = "删除规则「${pendingDelete?.name.orEmpty()}」？",
        message = "删除后将自动重新回放剩余规则，恢复历史文章状态。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                pendingDelete = null
            },
            MiuixDialogAction("删除", MiuixDialogActionRole.Destructive) {
                val target = pendingDelete ?: return@MiuixDialogAction
                pendingDelete = null
                scope.launch {
                    store.deleteRule(target.id)
                        .onSuccess {
                            toast.show("已删除并回放规则")
                        }
                        .onFailure { toast.show("删除失败", subtitle = it.message) }
                }
            },
        ),
    )
}
