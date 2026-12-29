package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.ui.MochiPill
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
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
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf<List<RuleDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var replaying by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<RuleDto?>(null) }

    val red = appTone(AppTone.Red)
    val blue = appTone(AppTone.Blue)
    val purple = appTone(AppTone.Purple)
    val slate = appTone(AppTone.Slate)

    suspend fun reload() {
        loading = true
        store.loadRules()
            .onSuccess { rules = it }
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
        },
        onRefresh = { reload() },
    ) {
        if (loading && rules.isEmpty()) {
            mochiListSection(key = "loading") {
                row(key = "spin") { MochiListRow(title = "正在加载规则…", loading = true) }
            }
            return@MochiLazyCompactTitleScaffold
        }

        if (rules.isEmpty()) {
            item(key = "empty") {
                MochiEmptyState(
                    title = "暂无规则",
                    message = "可在网页版编辑复杂匹配与正则规则，手机端支持启停、回放与删除。",
                    icon = { MochiLucideIcon("filter", size = 34.dp, tint = slate) },
                    modifier = Modifier.padding(top = 40.dp),
                )
            }
            return@MochiLazyCompactTitleScaffold
        }

        mochiListSection(
            key = "rules",
            header = "已配置规则（${rules.size}）",
            footer = "切换开关会自动回放规则；左滑可删除。新建复杂正则规则请在网页版操作。",
        ) {
            rows(rules, key = { it.id }) { rule ->
                val scopeLabel = when (rule.scope) {
                    "feed" -> "单源"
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
                    if (a.preferIframe) add("原页")
                    if (a.autoExtract) add("抓全文")
                    if (a.autoSummary) add("自动总结")
                    if (a.autoTranslate) add("自动翻译")
                    if (a.skipAi) add("跳过AI")
                }

                val deleteAction = MochiSwipeAction(
                    label = "删除",
                    color = red,
                    onClick = { pendingDelete = rule },
                    icon = { tint -> MochiLucideIcon("trash-2", size = 18.dp, tint = tint) },
                )

                MochiSwipeRow(actions = listOf(deleteAction)) {
                    MochiListRow(
                        title = rule.name,
                        status = {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                MochiPill(text = scopeLabel, tint = blue)
                                actionTags.take(2).forEach { tag ->
                                    MochiPill(text = tag, tint = purple)
                                }
                            }
                        },
                        trailing = {
                            MochiSwitch(
                                checked = rule.enabled,
                                onCheckedChange = { checked ->
                                    scope.launch {
                                        store.toggleRuleEnabled(rule.id, checked)
                                            .onSuccess { res ->
                                                val updated = res.rule
                                                if (updated != null) {
                                                    rules = rules.map { if (it.id == updated.id) updated else it }
                                                }
                                                toast.show(if (checked) "已启用并回放" else "已停用并回放")
                                            }
                                            .onFailure { toast.show("更新失败", subtitle = it.message) }
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    MochiDialog(
        visible = pendingDelete != null,
        onDismissRequest = { pendingDelete = null },
        title = "删除规则「${pendingDelete?.name.orEmpty()}」？",
        message = "删除后将自动重新回放剩余规则，恢复历史文章状态。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                pendingDelete = null
            },
            MochiDialogAction("删除", MochiDialogActionRole.Destructive) {
                val target = pendingDelete ?: return@MochiDialogAction
                pendingDelete = null
                scope.launch {
                    store.deleteRule(target.id)
                        .onSuccess {
                            rules = rules.filterNot { it.id == target.id }
                            toast.show("已删除并回放规则")
                        }
                        .onFailure { toast.show("删除失败", subtitle = it.message) }
                }
            },
        ),
    )
}
