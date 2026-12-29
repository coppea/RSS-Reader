package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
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
fun ShareIntakeSheet(
    state: MochiSheetState,
    url: String,
    initialTitle: String,
    store: RssStore,
    toast: MochiToastState,
    onSwitchToFeed: (String) -> Unit,
    onOpenArticle: (Long) -> Unit,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val defaultTab = remember(url, state.isVisible) {
        if (RssFormatters.looksLikeFeedUrl(url)) 1 else 0
    }
    var selectedTab by remember(url, state.isVisible) { mutableIntStateOf(defaultTab) }
    var titleInput by remember(url, initialTitle, state.isVisible) { mutableStateOf(initialTitle) }
    var useProxy by remember(url, state.isVisible) { mutableStateOf(false) }
    var star by remember(url, state.isVisible) { mutableStateOf(false) }
    var saving by remember(state.isVisible) { mutableStateOf(false) }
    var errorText by remember(state.isVisible) { mutableStateOf<String?>(null) }

    fun saveReadLater(openAfterSave: Boolean) {
        if (saving || url.isBlank()) return
        saving = true
        errorText = null
        scope.launch {
            store.saveUrl(
                url = url,
                title = titleInput.trim().takeIf { it.isNotEmpty() },
                useProxy = useProxy,
                star = star,
            ).onSuccess { outcome ->
                saving = false
                state.hide()
                onDone()
                when (outcome) {
                    is SaveUrlOutcome.Saved -> {
                        val msg = if (outcome.created) "已存入稍后阅读" else "已在稍后阅读中"
                        if (openAfterSave) {
                            toast.show(msg, subtitle = outcome.entry.title)
                            onOpenArticle(outcome.entry.id)
                        } else {
                            toast.show(msg, subtitle = outcome.entry.title)
                        }
                    }
                    is SaveUrlOutcome.QueuedOffline -> {
                        toast.show("当前离线，已加入稍后阅读队列", subtitle = "联网后将自动抓取并保存")
                    }
                }
            }.onFailure { err ->
                saving = false
                errorText = err.message ?: "保存失败"
            }
        }
    }

    MochiSheet(state = state) {
        MochiSheetHeader(
            title = "分享到 RSS 阅读器",
            actions = {
                MochiBarIconButton(
                    onClick = {
                        state.hide()
                        onDone()
                    },
                    modifier = Modifier.semantics { contentDescription = "关闭" },
                ) {
                    MochiLucideIcon("x")
                }
            },
        )
        MochiSheetContent {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(bottom = 18.dp),
            ) {
                MochiSegmentedControl(
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    items = persistentListOf("稍后阅读", "订阅源"),
                    behavior = MochiSegmentedDefaults.behavior(height = 34.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                MochiListSection(header = "分享链接") {
                    MochiListRow(
                        title = RssFormatters.hostOf(url).ifEmpty { "网页链接" },
                        subtitle = url,
                    )
                }

                if (selectedTab == 0) {
                    MochiListSection(
                        header = "保存选项",
                        footer = "保存后会自动抽取正文，并支持 AI 总结、双语翻译与离线阅读。",
                    ) {
                        MochiListTextFieldRow(
                            label = "标题",
                            value = titleInput,
                            onValueChange = { titleInput = it },
                            placeholder = "留空自动提取网页标题",
                        )
                        MochiListRow(
                            title = "走海外代理抓取",
                            subtitle = "适用于国内直连超时的网页",
                            trailing = {
                                MochiSwitch(
                                    checked = useProxy,
                                    onCheckedChange = { useProxy = it },
                                )
                            },
                        )
                        MochiListRow(
                            title = "同时加入星标",
                            trailing = {
                                MochiSwitch(
                                    checked = star,
                                    onCheckedChange = { star = it },
                                )
                            },
                        )
                    }

                    if (!errorText.isNullOrBlank()) {
                        Text(
                            text = errorText.orEmpty(),
                            style = MochiTheme.textStyles.footnote,
                            color = MochiTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }

                    MochiButton(
                        onClick = { saveReadLater(openAfterSave = false) },
                        enabled = !saving,
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (saving) "正在保存…" else "存入稍后阅读")
                    }

                    MochiListSection {
                        MochiListButton(
                            text = "存入并立即阅读",
                            centered = true,
                            onClick = { saveReadLater(openAfterSave = true) },
                        )
                    }
                } else {
                    MochiListSection(
                        header = "订阅源",
                        footer = "将此链接作为 RSS / Atom / JSON Feed 订阅源添加。",
                    ) {
                        MochiListRow(
                            title = if (RssFormatters.looksLikeFeedUrl(url)) "检测到可能是订阅源地址" else "按订阅源添加",
                            subtitle = "点击下方按钮继续配置名称与分组",
                        )
                    }

                    MochiButton(
                        onClick = {
                            val target = url
                            state.hide()
                            onSwitchToFeed(target)
                        },
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("继续添加为订阅源")
                    }
                }
            }
        }
    }
}
