package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.navigation.AppRoute
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSheetState
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixSheet
import cn.coppea.rssreader.core.ui.MiuixTextFieldRow
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun FeedActionSheet(
    state: AppSheetState,
    feed: FeedDto?,
    store: RssStore,
    scope: CoroutineScope,
    toast: AppToastState,
    onEdit: (FeedDto) -> Unit,
    onCreateRuleForFeed: (Long) -> Unit,
    onOpenRules: () -> Unit,
    onDelete: (FeedDto) -> Unit,
) {
    val title = feed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) } ?: "订阅源操作"
    MiuixSheet(
        state = state,
        title = title,
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
    ) {
        if (feed != null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                MiuixListSection(header = "订阅操作") {
                    MiuixListButton(
                        text = "编辑订阅源",
                        onClick = {
                            state.hide()
                            onEdit(feed)
                        },
                    )
                    MiuixListButton(
                        text = "刷新此订阅源",
                        onClick = {
                            state.hide()
                            scope.launch {
                                store.refreshSingleFeed(feed.id)
                                    .onSuccess { res ->
                                        toast.show(title, subtitle = formatFeedRefreshResult(res))
                                    }
                                    .onFailure { toast.show("刷新失败", subtitle = it.message) }
                            }
                        },
                    )
                    if (feed.unreadCount > 0) {
                        MiuixListButton(
                            text = "全部标为已读",
                            onClick = {
                                state.hide()
                                markAllReadWithUndo(
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                    feedId = feed.id,
                                )
                            },
                        )
                    }
                }

                MiuixListSection(header = "内容规则") {
                    MiuixListButton(
                        text = "为此源新建内容规则",
                        onClick = {
                            state.hide()
                            onCreateRuleForFeed(feed.id)
                        },
                    )
                    MiuixListButton(
                        text = "管理全部内容规则",
                        onClick = {
                            state.hide()
                            onOpenRules()
                        },
                    )
                }

                MiuixListSection {
                    MiuixListButton(
                        text = "删除此订阅源",
                        destructive = true,
                        centered = true,
                        onClick = {
                            state.hide()
                            onDelete(feed)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun GroupActionSheet(
    state: AppSheetState,
    group: FeedGroupSectionModel?,
    store: RssStore,
    scope: CoroutineScope,
    toast: AppToastState,
    onOpenScopedTimeline: (AppRoute.ScopedTimeline) -> Unit,
    onRenameGroup: (String) -> Unit,
    onDissolveGroup: (String) -> Unit,
    onCreateRuleForGroup: (String) -> Unit,
    onOpenRules: () -> Unit,
) {
    MiuixSheet(
        state = state,
        title = if (group != null) "分组「${group.name}」" else "分组操作",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
    ) {
        if (group != null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                MiuixListSection(header = "分组操作") {
                    MiuixListButton(
                        text = "查看全部文章",
                        onClick = {
                            state.hide()
                            onOpenScopedTimeline(
                                AppRoute.ScopedTimeline(group = group.name, title = group.name),
                            )
                        },
                    )
                    if (!group.isDefault) {
                        MiuixListButton(
                            text = "重命名分组",
                            onClick = {
                                state.hide()
                                onRenameGroup(group.name)
                            },
                        )
                    }
                    if (group.unreadCount > 0) {
                        MiuixListButton(
                            text = "分组全部标为已读",
                            onClick = {
                                state.hide()
                                markAllReadWithUndo(
                                    scope = scope,
                                    store = store,
                                    toast = toast,
                                    group = group.name,
                                )
                            },
                        )
                    }
                    if (!group.isDefault) {
                        MiuixListButton(
                            text = "解散分组",
                            onClick = {
                                state.hide()
                                onDissolveGroup(group.name)
                            },
                        )
                    }
                }

                MiuixListSection(header = "内容规则") {
                    MiuixListButton(
                        text = "为此分组新建内容规则",
                        onClick = {
                            state.hide()
                            onCreateRuleForGroup(group.name)
                        },
                    )
                    MiuixListButton(
                        text = "管理全部内容规则",
                        onClick = {
                            state.hide()
                            onOpenRules()
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun RenameGroupSheet(
    state: AppSheetState,
    targetGroup: String?,
    existingGroups: List<String>,
    store: RssStore,
    scope: CoroutineScope,
    toast: AppToastState,
) {
    val target = targetGroup ?: ""
    var input by remember(targetGroup, state.isVisible) { mutableStateOf(target) }
    var error by remember(targetGroup, state.isVisible) { mutableStateOf<String?>(null) }
    var saving by remember(targetGroup, state.isVisible) { mutableStateOf(false) }

    fun submit() {
        if (targetGroup == null || saving) return
        val validationError = validateRenameGroupInput(targetGroup, input, existingGroups)
        if (validationError != null) {
            error = validationError
            return
        }
        val next = input.trim()
        saving = true
        error = null
        scope.launch {
            store.renameGroup(targetGroup, next)
                .onSuccess { res ->
                    toast.show(
                        "已重命名分组",
                        subtitle = if (res.rulesFailed > 0) "${res.rulesFailed} 条分组规则未能同步更新" else null,
                    )
                    state.hide()
                }
                .onFailure { err ->
                    val msg = err.message ?: "重命名失败"
                    error = msg
                    toast.show("重命名失败", subtitle = msg)
                }
            saving = false
        }
    }

    MiuixSheet(
        state = state,
        title = "重命名分组",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
        endAction = {
            val trimmed = input.trim()
            MiuixBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = ::submit,
                enabled = !saving && trimmed.isNotEmpty() && trimmed != target,
            )
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(bottom = 18.dp),
        ) {
            MiuixListSection {
                MiuixTextFieldRow(
                    title = "名称",
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    placeholder = "分组名称",
                    enabled = !saving,
                )
            }
            if (!error.isNullOrBlank()) {
                SettingsErrorRow(
                    title = "无法重命名",
                    message = error.orEmpty(),
                )
            }
        }
    }
}

@Composable
internal fun DissolveGroupDialog(
    groupName: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    MiuixDialog(
        visible = groupName != null,
        onDismissRequest = onDismiss,
        title = "解散分组「${groupName.orEmpty()}」？",
        message = "该分组下的订阅源会移到「${DEFAULT_FEED_GROUP}」分组，订阅源和文章不会删除；分组专属的内容规则不会自动删除。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                onDismiss()
            },
            MiuixDialogAction("解散", MiuixDialogActionRole.Destructive) {
                val target = groupName
                onDismiss()
                if (target != null) {
                    onConfirm(target)
                }
            },
        ),
    )
}
