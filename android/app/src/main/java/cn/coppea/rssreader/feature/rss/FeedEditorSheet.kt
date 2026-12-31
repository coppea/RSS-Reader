package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import kotlinx.collections.immutable.toImmutableList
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
import ui.feice.mochi.basic.MochiSuggestionField
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListDisclosure
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection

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
    var cleanupMode by remember(editingFeed?.id, state.isVisible) {
        mutableStateOf(ContentCleanupModes.normalize(editingFeed?.contentCleanupMode))
    }
    var saving by remember(state.isVisible) { mutableStateOf(false) }
    var errorText by remember(state.isVisible) { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // 新增时默认收起高级选项，保持「贴地址 → 保存」的主流程轻量；编辑时默认展开，方便直接改。
    var advancedExpanded by remember(editingFeed?.id, state.isVisible) { mutableStateOf(!isNew) }

    val rssState by store.state.collectAsState()
    val existingGroupNames = remember(rssState.feeds) { groupFeedNames(rssState.feeds) }
    val groupSuggestions = remember(existingGroupNames, groupInput) {
        val q = groupInput.trim()
        existingGroupNames
            .filter { it != q && (q.isEmpty() || it.contains(q, ignoreCase = true)) }
            .toImmutableList()
    }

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
                    contentCleanupMode = cleanupMode,
                ).map { it.feed }
            } else {
                store.updateFeed(
                    feedId = editingFeed.id,
                    title = titleInput.ifBlank { editingFeed.title },
                    groupName = groupInput.trim().ifEmpty { "默认" },
                    enabled = enabled,
                    useProxy = useProxy,
                    fetchFulltext = fetchFulltext,
                    contentCleanupMode = cleanupMode,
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
                    val msg = err.message ?: "保存失败"
                    errorText = msg
                    toast.show("保存失败", subtitle = msg)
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
                }

                // 分组：可自由输入，也带出已有分组候选，避免手输误差产生重复分组。
                MochiSuggestionField(
                    value = groupInput,
                    onValueChange = { groupInput = it },
                    suggestions = groupSuggestions,
                    placeholder = "分组（默认）",
                    modifier = Modifier.fillMaxWidth(),
                )

                if (!errorText.isNullOrBlank()) {
                    MochiListSection {
                        MochiListRow(
                            title = "保存失败",
                            subtitle = errorText,
                            destructive = true,
                        )
                    }
                }

                MochiListSection {
                    MochiListDisclosure(
                        title = "高级选项",
                        subtitle = if (isNew) "代理、抓取原文、文末清理" else "代理、抓取原文、文末清理、定时更新",
                        expanded = advancedExpanded,
                        onExpandedChange = { advancedExpanded = it },
                    ) {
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
                            title = "自动抓取原文",
                            subtitle = "新文章入库时提前抓取正文，只对之后入库的文章生效",
                            trailing = {
                                MochiSwitch(
                                    checked = fetchFulltext,
                                    onCheckedChange = { fetchFulltext = it },
                                )
                            },
                        )
                        MochiListPickerRow(
                            title = "文末声明清理",
                            options = ContentCleanupModes.labels.toImmutableList(),
                            selectedIndex = ContentCleanupModes.values.indexOf(cleanupMode).coerceAtLeast(0),
                            onSelect = { idx ->
                                cleanupMode = ContentCleanupModes.values.getOrElse(idx) { ContentCleanupModes.MARK }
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

    ConfirmDeleteFeedDialog(
        visible = confirmDelete,
        feedDisplayName = editingFeed?.let { RssFormatters.displayFeedName(it.title, it.siteUrl) }.orEmpty(),
        onDismiss = { confirmDelete = false },
        onConfirm = {
            val id = editingFeed?.id ?: return@ConfirmDeleteFeedDialog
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
    )
}
