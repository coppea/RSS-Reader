package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.MochiSheetState
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.theme.MochiTheme

@Composable
fun FeedEditorSheet(
    state: MochiSheetState,
    editingFeed: FeedDto?,
    initialUrl: String = "",
    store: RssStore,
    toast: MochiToastState,
    onCreateRuleForFeed: ((Long) -> Unit)? = null,
    onDeleted: () -> Unit = {},
    onDone: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val isNew = editingFeed == null

    var urlInput by remember(editingFeed?.id, initialUrl, state.isVisible) {
        mutableStateOf(editingFeed?.url ?: initialUrl)
    }
    var titleInput by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(editingFeed?.title.orEmpty())
    }
    var groupInput by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(editingFeed?.groupName?.takeIf { it.isNotBlank() } ?: "默认")
    }
    var useProxy by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(editingFeed?.useProxy ?: false)
    }
    var fetchFulltext by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(editingFeed?.fetchFulltextOnIngest ?: false)
    }
    var enabled by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(editingFeed?.enabled ?: true)
    }
    var saving by remember(state.isVisible) { mutableStateOf(false) }
    var errorText by remember(state.isVisible) { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun submit() {
        if (saving) return
        if (isNew && urlInput.trim().isEmpty()) {
            errorText = "请填写订阅源地址"
            return
        }
        saving = true
        errorText = null
        scope.launch {
            val result = if (isNew) {
                store.createFeed(
                    url = urlInput,
                    title = titleInput.takeIf { it.isNotBlank() },
                    groupName = groupInput.trim().ifEmpty { "默认" },
                    useProxy = useProxy,
                    fetchFulltext = fetchFulltext,
                ).map { it.feed }
            } else {
                store.updateFeed(
                    feedId = editingFeed.id,
                    title = titleInput.ifBlank { editingFeed.title },
                    groupName = groupInput.trim().ifEmpty { "默认" },
                    enabled = enabled,
                    useProxy = useProxy,
                    fetchFulltext = fetchFulltext,
                )
            }
            saving = false
            result
                .onSuccess {
                    toast.show(if (isNew) "已添加订阅源" else "已保存订阅设置")
                    state.hide()
                    onDone()
                }
                .onFailure { err ->
                    errorText = err.message ?: "保存失败"
                }
        }
    }

    MochiSheet(state = state) {
        MochiSheetHeader(
            title = if (isNew) "添加订阅源" else "编辑订阅源",
            navigationIcon = {
                MochiBarIconButton(
                    onClick = { state.hide() },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
            actions = {
                MochiBarButton(
                    text = if (saving) "保存中" else "保存",
                    onClick = ::submit,
                    enabled = !saving,
                    navId = "feed.editor.save",
                )
            },
        )
        MochiSheetContent {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                MochiListSection(header = "基本信息") {
                    if (isNew) {
                        MochiListTextFieldRow(
                            label = "地址",
                            value = urlInput,
                            onValueChange = {
                                urlInput = it
                                errorText = null
                            },
                            placeholder = "https://example.com/feed.xml",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                    } else {
                        MochiListRow(
                            title = "订阅地址",
                            subtitle = editingFeed.url,
                        )
                    }
                    MochiListTextFieldRow(
                        label = "名称",
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        placeholder = if (isNew) "留空自动读取" else "订阅源备注名称",
                    )
                    MochiListTextFieldRow(
                        label = "分组",
                        value = groupInput,
                        onValueChange = { groupInput = it },
                        placeholder = "默认",
                    )
                }

                MochiListSection(header = "抓取选项") {
                    MochiListRow(
                        title = "走海外代理/中继",
                        subtitle = "适用于国内直连超时的源",
                        trailing = {
                            MochiSwitch(
                                checked = useProxy,
                                onCheckedChange = { useProxy = it },
                            )
                        },
                    )
                    MochiListRow(
                        title = "入库自动抓全文",
                        trailing = {
                            MochiSwitch(
                                checked = fetchFulltext,
                                onCheckedChange = { fetchFulltext = it },
                            )
                        },
                    )
                    if (!isNew) {
                        MochiListRow(
                            title = "启用定时更新",
                            trailing = {
                                MochiSwitch(
                                    checked = enabled,
                                    onCheckedChange = { enabled = it },
                                )
                            },
                        )
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                if (!isNew) {
                    if (onCreateRuleForFeed != null) {
                        MochiListSection(header = "内容规则") {
                            MochiListButton(
                                text = "为此源新建内容规则",
                                onClick = {
                                    val feedId = editingFeed.id
                                    state.hide()
                                    onCreateRuleForFeed(feedId)
                                },
                            )
                        }
                    }
                    MochiListSection {
                        MochiListButton(
                            text = "删除此订阅源",
                            destructive = true,
                            centered = true,
                            onClick = { confirmDelete = true },
                        )
                    }
                }
            }
        }
    }

    MochiDialog(
        visible = confirmDelete,
        onDismissRequest = { confirmDelete = false },
        title = "删除「${editingFeed?.title.orEmpty()}」？",
        message = "该订阅源及其关联文章都会从服务端删除，无法恢复。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmDelete = false
            },
            MochiDialogAction("删除", MochiDialogActionRole.Destructive) {
                val id = editingFeed?.id ?: return@MochiDialogAction
                confirmDelete = false
                scope.launch {
                    store.deleteFeed(id)
                        .onSuccess {
                            toast.show("已删除订阅源")
                            state.hide()
                            onDeleted()
                            onDone()
                        }
                        .onFailure { toast.show("删除失败", subtitle = it.message) }
                }
            },
        ),
    )
}
