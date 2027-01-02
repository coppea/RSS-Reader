package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.AppChip
import cn.coppea.rssreader.core.ui.AppChipGroup
import cn.coppea.rssreader.core.ui.AppIcon
import cn.coppea.rssreader.core.ui.AppSheetState
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.ClipboardHelper
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixBarIconButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListDisclosure
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.MiuixSheet
import cn.coppea.rssreader.core.ui.MiuixSwitchRow
import cn.coppea.rssreader.core.ui.MiuixTextFieldRow
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun FeedEditorSheet(
    state: AppSheetState,
    editingFeed: FeedDto?,
    initialUrl: String = "",
    store: RssStore,
    toast: AppToastState,
    onCreateRuleForFeed: ((Long) -> Unit)? = null,
    onDeleted: () -> Unit = {},
    onDone: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = remember(context) { ClipboardHelper(context) }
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
    // 新增时默认收起高级选项，保持「贴地址 → 保存」的主流程轻量；编辑时默认展开，方便直接改。
    var advancedExpanded by remember(editingFeed?.id, state.isVisible) { mutableStateOf(!isNew) }

    val initialGroupNames = remember(store) { groupFeedNames(store.state.value.feeds) }
    val existingGroupNames by remember(store) {
        store.state.map { groupFeedNames(it.feeds) }.distinctUntilChanged()
    }.collectAsState(initial = initialGroupNames)

    fun submit() {
        if (saving) return
        if (isNew && urlInput.trim().isEmpty()) {
            errorText = "请填写订阅源地址"
            return
        }
        saving = true
        errorText = null
        scope.launch {
            if (isNew) {
                val result = store.createFeed(
                    url = urlInput,
                    title = titleInput.takeIf { it.isNotBlank() },
                    groupName = groupInput.trim().ifEmpty { "默认" },
                    useProxy = useProxy,
                    fetchFulltext = fetchFulltext,
                )
                saving = false
                result
                    .onSuccess { res ->
                        if (res.refresh?.status == "queued") {
                            toast.show("已添加订阅源", subtitle = "正在后台拉取文章…")
                        } else {
                            toast.show("已添加订阅源")
                        }
                        state.hide()
                        onDone()
                    }
                    .onFailure { err ->
                        val msg = err.message ?: "保存失败"
                        errorText = msg
                        toast.show("保存失败", subtitle = msg)
                    }
            } else {
                val result = store.updateFeed(
                    feedId = editingFeed.id,
                    title = titleInput.ifBlank { editingFeed.title },
                    groupName = groupInput.trim().ifEmpty { "默认" },
                    enabled = enabled,
                    useProxy = useProxy,
                    fetchFulltext = fetchFulltext,
                )
                saving = false
                result
                    .onSuccess {
                        toast.show("已保存订阅设置")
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
    }

    MiuixSheet(
        state = state,
        title = if (isNew) "添加订阅源" else "编辑订阅源",
        startAction = {
            MiuixBarIconButton(
                onClick = { state.hide() },
                modifier = Modifier.semantics { contentDescription = "关闭" },
            ) {
                AppIcon("x")
            }
        },
        endAction = {
            MiuixBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = ::submit,
                enabled = !saving,
            )
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(bottom = 18.dp),
        ) {
            MiuixListSection(header = "基本信息") {
                if (isNew) {
                    MiuixTextFieldRow(
                        title = "地址",
                        value = urlInput,
                        onValueChange = {
                            urlInput = it
                            errorText = null
                        },
                        placeholder = "https://example.com/feed.xml 或 rsshub://路由",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                } else {
                    MiuixListRow(
                        title = "订阅地址",
                        subtitle = editingFeed.url,
                        trailing = { MiuixListTrailingValue("复制") },
                        onClick = {
                            runCatching { clipboard.copy("订阅地址", editingFeed.url) }
                                .onSuccess { toast.show("已复制订阅地址") }
                                .onFailure { toast.show("复制失败", subtitle = it.message) }
                        },
                    )
                }
                MiuixTextFieldRow(
                    title = "名称",
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    placeholder = if (isNew) "留空自动读取" else "订阅源备注名称",
                )
                // 分组：支持直接输入新分组，或直接点选下方常驻 Squircle 分组标签。
                MiuixTextFieldRow(
                    title = "分组",
                    value = groupInput,
                    onValueChange = { groupInput = it },
                    placeholder = DEFAULT_FEED_GROUP,
                )
                if (existingGroupNames.isNotEmpty()) {
                    val selectedGroup = groupInput.trim()
                    AppChipGroup(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    ) {
                        existingGroupNames.forEach { name ->
                            AppChip(
                                label = name,
                                selected = selectedGroup == name,
                                onClick = { groupInput = name },
                            )
                        }
                    }
                }
            }

            if (!errorText.isNullOrBlank()) {
                SettingsErrorRow(
                    title = "保存失败",
                    message = errorText.orEmpty(),
                )
            }

            MiuixListSection {
                MiuixListDisclosure(
                    title = "高级选项",
                    subtitle = if (isNew) "代理、抓取原文" else "代理、抓取原文、定时更新",
                    expanded = advancedExpanded,
                    onExpandedChange = { advancedExpanded = it },
                ) {
                    MiuixSwitchRow(
                        title = "走海外代理/中继",
                        subtitle = "适用于国内直连超时的源",
                        checked = useProxy,
                        onCheckedChange = { useProxy = it },
                    )
                    MiuixSwitchRow(
                        title = "自动抓取原文",
                        subtitle = "新文章入库时提前抓取正文，只对之后入库的文章生效",
                        checked = fetchFulltext,
                        onCheckedChange = { fetchFulltext = it },
                    )
                    if (!isNew) {
                        MiuixSwitchRow(
                            title = "启用定时更新",
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                        )
                    }
                }
            }

            if (!isNew) {
                if (onCreateRuleForFeed != null) {
                    MiuixListSection(header = "内容规则") {
                        MiuixListButton(
                            text = "为此源新建内容规则",
                            onClick = {
                                val feedId = editingFeed.id
                                state.hide()
                                onCreateRuleForFeed(feedId)
                            },
                        )
                    }
                }
                MiuixListSection {
                    MiuixListButton(
                        text = "删除此订阅源",
                        destructive = true,
                        centered = true,
                        onClick = { confirmDelete = true },
                    )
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
