package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.theme.AppTone
import cn.coppea.rssreader.core.theme.appTone
import cn.coppea.rssreader.core.theme.softTint
import cn.coppea.rssreader.core.ui.AppEmptyState
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSwipeAction
import cn.coppea.rssreader.core.ui.AppSwipeRow
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixButton
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MiuixLazyScaffold
import cn.coppea.rssreader.core.ui.MiuixListIconTile
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.appRoundedShape
import cn.coppea.rssreader.core.ui.miuixErrorBanner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
private data class RulesScreenSlice(
    val rules: List<RuleDto>,
    val feeds: List<FeedDto>,
)

private val RuleSwipeActionWidth = 68.dp
private val RuleSwipeActionShape = appRoundedShape(14.dp)

@Composable
fun RulesScreen(
    store: RssStore,
    toast: AppToastState,
    onCreateRule: () -> Unit,
    onEditRule: (Long) -> Unit,
    onOpenHidden: () -> Unit = {},
) {
    val initialSlice = remember(store) {
        val s = store.state.value
        RulesScreenSlice(rules = s.rules, feeds = s.feeds)
    }
    val slice by remember(store) {
        store.state
            .map { s -> RulesScreenSlice(rules = s.rules, feeds = s.feeds) }
            .distinctUntilChanged()
    }.collectAsState(initial = initialSlice)

    val rowModels = remember(slice.rules, slice.feeds) {
        buildRuleRowModels(slice.rules, slice.feeds)
    }

    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(rowModels.isEmpty()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var replaying by remember { mutableStateOf(false) }
    var togglingRuleIds by remember { mutableStateOf(emptySet<Long>()) }
    var pendingDelete by remember { mutableStateOf<RuleDto?>(null) }

    val cs = MiuixTheme.colorScheme
    val red = appTone(AppTone.Red)
    val amber = appTone(AppTone.Amber)
    val slate = appTone(AppTone.Slate)

    suspend fun reload() {
        loading = true
        loadError = null
        if (store.state.value.feeds.isEmpty()) {
            store.reloadFeeds()
        }
        store.loadRules()
            .onFailure { err ->
                val msg = err.message ?: "请检查网络或服务连接"
                loadError = msg
                toast.show("加载规则失败", subtitle = msg)
            }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    MiuixLazyScaffold(
        title = "内容规则",
        navigationIcon = { MiuixBackButton() },
        contentSpacing = 10.dp,
        actions = {
            MiuixBarIconButton(
                onClick = {
                    if (replaying) return@MiuixBarIconButton
                    replaying = true
                    scope.launch {
                        try {
                            store.replayRules()
                                .onSuccess { res ->
                                    toast.show(
                                        "规则回放完成",
                                        subtitle = "处理 ${res.processed} 条，耗时 ${res.durationMs}ms",
                                    )
                                }
                                .onFailure { toast.show("回放失败", subtitle = it.message) }
                        } finally {
                            replaying = false
                        }
                    }
                },
                enabled = !replaying,
                modifier = Modifier.semantics { contentDescription = "重新回放规则" },
            ) {
                if (replaying) {
                    CircularProgressIndicator(size = 18.dp)
                } else {
                    AppIcon("play", size = 19.dp)
                }
            }
            MiuixBarIconButton(
                onClick = onCreateRule,
                modifier = Modifier.semantics { contentDescription = "新建规则" },
            ) {
                AppIcon("plus", size = 19.dp)
            }
        },
        onRefresh = { reload() },
    ) {
        if (loading && rowModels.isEmpty()) {
            item(key = "rules-skeleton", contentType = "skeleton") {
                RulesLoadingSkeleton()
            }
            return@MiuixLazyScaffold
        }

        if (loadError != null) {
            miuixErrorBanner(
                key = "rules-error",
                title = "加载规则失败",
                message = loadError.orEmpty(),
                onRetry = { scope.launch { reload() } },
            )
        }

        item(key = "rule-hidden", contentType = "hidden-entry") {
            Card(modifier = Modifier.fillMaxWidth()) {
                MiuixListRow(
                    title = "查看规则隐藏的文章",
                    subtitle = "检查被隐藏规则过滤掉的内容",
                    leading = {
                        MiuixListIconTile(
                            containerColor = softTint(slate),
                            contentColor = slate,
                            size = 32.dp,
                            cornerRadius = 9.dp,
                        ) {
                            AppIcon("eye-off", size = 17.dp, tint = slate)
                        }
                    },
                    chevron = true,
                    onClick = onOpenHidden,
                )
            }
        }

        if (rowModels.isEmpty()) {
            if (loadError == null) {
                item(key = "empty", contentType = "empty") {
                    AppEmptyState(
                        title = "暂无规则",
                        message = "点击右上角加号新建规则，可按关键词、域名或单源自动隐藏、折叠、打标或抓取原文。",
                        icon = { AppIcon("filter", size = 34.dp, tint = slate) },
                        action = {
                            MiuixButton(onClick = onCreateRule) {
                                Text("新建规则")
                            }
                        },
                        modifier = Modifier.padding(top = 40.dp),
                    )
                }
            }
            return@MiuixLazyScaffold
        }

        item(key = "rules-header", contentType = "section-header") {
            SmallTitle(
                text = "已配置规则（${rowModels.size}）",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        items(
            items = rowModels,
            key = { it.rule.id },
            contentType = { "rule-card" },
        ) { model ->
            val isToggling = model.rule.id in togglingRuleIds
            RuleCardItem(
                model = model,
                toggling = isToggling,
                red = red,
                amber = amber,
                onEdit = { onEditRule(model.rule.id) },
                onDelete = { pendingDelete = model.rule },
                onToggleEnabled = { checked ->
                    val ruleId = model.rule.id
                    if (ruleId in togglingRuleIds) return@RuleCardItem
                    togglingRuleIds = togglingRuleIds + ruleId
                    scope.launch {
                        try {
                            store.toggleRuleEnabled(ruleId, checked)
                                .onSuccess { out ->
                                    val msg = when {
                                        checked && out.replayQueued -> "已启用，后台回放中"
                                        !checked && out.replayQueued -> "已停用，后台回放中"
                                        checked -> "已启用并回放"
                                        else -> "已停用并回放"
                                    }
                                    toast.show(msg)
                                }
                                .onFailure { toast.show("更新失败", subtitle = it.message) }
                        } finally {
                            togglingRuleIds = togglingRuleIds - ruleId
                        }
                    }
                },
            )
        }

        item(key = "rules-footer", contentType = "section-footer") {
            Text(
                text = "点击规则可编辑，切换开关会自动回放，左滑可删除。",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                style = MiuixTheme.textStyles.footnote1,
                color = cs.onSurfaceVariantSummary,
            )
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

@Composable
private fun RuleCardItem(
    model: RuleRowModel,
    toggling: Boolean,
    red: Color,
    amber: Color,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val currentOnDelete by rememberUpdatedState(onDelete)
    val swipeActions = remember(model.rule.id, red) {
        listOf(
            AppSwipeAction(
                label = "删除",
                color = red,
                onTrigger = { currentOnDelete() },
                icon = { tint -> AppIcon("trash-2", size = 18.dp, tint = tint) },
            ),
        )
    }

    AppSwipeRow(
        actions = swipeActions,
        fullSwipe = false,
        actionWidth = RuleSwipeActionWidth,
        actionShape = RuleSwipeActionShape,
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            BasicComponent(
                modifier = Modifier.fillMaxWidth(),
                onClick = onEdit,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = model.name,
                            style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
                            color = if (model.enabled) cs.onSurface else cs.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = model.enabled,
                            onCheckedChange = { checked ->
                                if (!toggling) {
                                    onToggleEnabled(checked)
                                }
                            },
                            enabled = !toggling,
                        )
                    }

                    Text(
                        text = model.conditionSummary,
                        style = MiuixTheme.textStyles.footnote1,
                        color = cs.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RuleTagChip(
                            text = model.scopeLabel,
                            containerColor = softTint(cs.primary),
                            contentColor = cs.primary,
                            maxWidth = 112.dp,
                        )
                        model.visibleActionTags.forEach { tag ->
                            val isHideTag = tag == "隐藏"
                            RuleTagChip(
                                text = tag,
                                containerColor = if (isHideTag) softTint(amber) else cs.surfaceContainerHigh,
                                contentColor = if (isHideTag) amber else cs.onSurfaceVariantSummary,
                            )
                        }
                        if (model.extraActionCount > 0) {
                            Text(
                                text = "+${model.extraActionCount}",
                                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
                                color = cs.onSurfaceVariantSummary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleTagChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
    maxWidth: Dp = Dp.Unspecified,
) {
    val widthMod = if (maxWidth != Dp.Unspecified) Modifier.widthIn(max = maxWidth) else Modifier
    Box(
        modifier = widthMod
            .squircleBackground(
                color = containerColor,
                topStart = 7.dp,
                topEnd = 7.dp,
                bottomEnd = 7.dp,
                bottomStart = 7.dp,
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RulesLoadingSkeleton() {
    val placeholder = MiuixTheme.colorScheme.surfaceContainerHigh
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .squircleBackground(
                            color = placeholder,
                            topStart = 9.dp,
                            topEnd = 9.dp,
                            bottomEnd = 9.dp,
                            bottomStart = 9.dp,
                        ),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RuleSkeletonBar(color = placeholder, widthFraction = 0.46f, heightDp = 14)
                    RuleSkeletonBar(color = placeholder, widthFraction = 0.64f, heightDp = 11)
                }
            }
        }
        repeat(3) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RuleSkeletonBar(color = placeholder, widthFraction = 0.52f, heightDp = 15)
                        Box(
                            modifier = Modifier
                                .size(width = 44.dp, height = 24.dp)
                                .squircleBackground(
                                    color = placeholder,
                                    topStart = 12.dp,
                                    topEnd = 12.dp,
                                    bottomEnd = 12.dp,
                                    bottomStart = 12.dp,
                                ),
                        )
                    }
                    RuleSkeletonBar(color = placeholder, widthFraction = 0.78f, heightDp = 12)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(2) {
                            Box(
                                modifier = Modifier
                                    .size(width = 52.dp, height = 20.dp)
                                    .squircleBackground(
                                        color = placeholder,
                                        topStart = 7.dp,
                                        topEnd = 7.dp,
                                        bottomEnd = 7.dp,
                                        bottomStart = 7.dp,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleSkeletonBar(color: Color, widthFraction: Float, heightDp: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(heightDp.dp)
            .squircleBackground(
                color = color,
                topStart = 5.dp,
                topEnd = 5.dp,
                bottomEnd = 5.dp,
                bottomStart = 5.dp,
            ),
    )
}
