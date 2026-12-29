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
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdateResult
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme

private val RETENTION_OPTIONS = listOf(30, 90, 180, 0)
private val RETENTION_LABELS = persistentListOf("30天", "90天", "180天", "永久")

@Composable
fun SettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onOpenAiSettings: () -> Unit,
    onOpenRules: () -> Unit,
    onSaved: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    var baseInput by remember(state.config.base) {
        mutableStateOf(state.config.base.ifBlank { "https://rss.o9o.cn" })
    }
    var tokenInput by remember(state.config.apiToken) { mutableStateOf(state.config.apiToken) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf(false) }
    var retention by remember { mutableStateOf<RetentionStatusDto?>(null) }
    var purging by remember { mutableStateOf(false) }

    LaunchedEffect(state.config.isReady) {
        if (state.config.isReady) {
            store.loadRetention().onSuccess { retention = it }
        }
    }

    val fontLabels = remember { ReaderPrefs.FONT_SIZES.map { "$it" }.toImmutableList() }
    val selectedFontIdx = ReaderPrefs.FONT_SIZES.indexOf(state.prefs.fontSizeSp).coerceAtLeast(0)
    val lineHeightLabels = remember { ReaderPrefs.LINE_HEIGHT_LABELS.toImmutableList() }
    val selectedLhIdx = ReaderPrefs.LINE_HEIGHTS
        .indices
        .minByOrNull { kotlin.math.abs(ReaderPrefs.LINE_HEIGHTS[it] - state.prefs.lineHeight) }
        ?: 1

    FeatureSettingsScaffold(
        title = "设置",
        navigationIcon = { MochiBackButton(history = backTitle) },
        actions = {
            MochiBarButton(
                text = "保存",
                onClick = {
                    store.saveConfig(baseInput, tokenInput)
                        .onSuccess {
                            errorText = null
                            toast.show("已保存服务配置")
                            onSaved()
                        }
                        .onFailure { err ->
                            errorText = err.message ?: "保存失败"
                        }
                },
                navId = "rss.settings.save",
            )
        },
    ) {
        MochiListSection(
            header = "服务配置",
            footer = "公网地址仅支持 https://，本机或内网可使用 http://。Token 仅加密保存在本机 Android Keystore 中。",
        ) {
            MochiListTextFieldRow(
                label = "地址",
                value = baseInput,
                onValueChange = {
                    baseInput = it
                    errorText = null
                },
                placeholder = "https://rss.o9o.cn",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            MochiListTextFieldRow(
                label = "Token",
                value = tokenInput,
                onValueChange = {
                    tokenInput = it
                    errorText = null
                },
                placeholder = "APP_TOKEN",
                secure = true,
            )
            MochiListButton(
                text = if (testing) "正在测试连接…" else "测试连接",
                onClick = {
                    if (testing) return@MochiListButton
                    testing = true
                    errorText = null
                    scope.launch {
                        try {
                            store.testConnection(baseInput, tokenInput)
                                .onSuccess { res ->
                                    if (!res.authenticated) {
                                        errorText = "连接成功，但 Token 验证未通过"
                                        toast.show("Token 验证失败")
                                    } else {
                                        toast.show(
                                            "连接成功",
                                            subtitle = "${res.health.feedCount} 个订阅源，${res.health.unreadCount} 篇未读",
                                        )
                                    }
                                }
                                .onFailure { err ->
                                    errorText = err.message ?: "连接失败"
                                    toast.show("连接失败", subtitle = err.message)
                                }
                        } finally {
                            testing = false
                        }
                    }
                },
            )
        }

        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText.orEmpty(),
                style = MochiTheme.textStyles.footnote,
                color = MochiTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (state.config.isReady) {
            MochiListSection(header = "功能管理") {
                MochiListRow(
                    title = "AI 总结与翻译",
                    subtitle = "配置双通道模型与测试连通性",
                    trailing = { MochiLucideIcon("chevron-right", size = 16.dp) },
                    onClick = onOpenAiSettings,
                )
                MochiListRow(
                    title = "内容规则",
                    subtitle = "启停、回放与删除自动规则",
                    trailing = { MochiLucideIcon("chevron-right", size = 16.dp) },
                    onClick = onOpenRules,
                )
            }
        }

        MochiListSection(header = "阅读偏好") {
            MochiListRow(
                title = "列表显示缩略图",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.showThumbnails,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(showThumbnails = checked) }
                        },
                    )
                },
            )
            MochiListRow(
                title = "音量键翻页",
                subtitle = "阅读文章时用音量键上下翻屏",
                trailing = {
                    MochiSwitch(
                        checked = state.prefs.volumeKeyScroll,
                        onCheckedChange = { checked ->
                            store.updatePrefs { it.copy(volumeKeyScroll = checked) }
                        },
                    )
                },
            )
            MochiListRow(
                title = "正文字号",
                trailing = {
                    MochiSegmentedControl(
                        selectedIndex = selectedFontIdx,
                        onSelect = { idx ->
                            val sp = ReaderPrefs.FONT_SIZES.getOrElse(idx) { 16 }
                            store.updatePrefs { it.copy(fontSizeSp = sp) }
                        },
                        items = fontLabels,
                        behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                    )
                },
            )
            MochiListRow(
                title = "正文行距",
                trailing = {
                    MochiSegmentedControl(
                        selectedIndex = selectedLhIdx,
                        onSelect = { idx ->
                            val lh = ReaderPrefs.LINE_HEIGHTS.getOrElse(idx) { 1.75f }
                            store.updatePrefs { it.copy(lineHeight = lh) }
                        },
                        items = lineHeightLabels,
                        behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                    )
                },
            )
            MochiListRow(
                title = "默认视图",
                trailing = {
                    MochiSegmentedControl(
                        selectedIndex = if (state.prefs.defaultFilter == EntryFilter.ALL) 1 else 0,
                        onSelect = { idx ->
                            val target = if (idx == 1) EntryFilter.ALL else EntryFilter.UNREAD
                            store.updatePrefs { it.copy(defaultFilter = target) }
                        },
                        items = persistentListOf("未读", "全部"),
                        behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                    )
                },
            )
        }

        if (state.config.isReady) {
            val ret = retention
            val selectedRetIdx = ret?.let { r ->
                RETENTION_OPTIONS.indexOf(r.retentionDays).takeIf { it >= 0 } ?: 1
            } ?: 1
            MochiListSection(
                header = "数据清理与留存",
                footer = "自动清理仅删除超期且未加星标的旧文章，加星收藏会永久保留。",
            ) {
                MochiListRow(
                    title = "文章保留天数",
                    subtitle = if (ret != null) {
                        "共 ${ret.totalEntries} 篇，星标 ${ret.starredEntries} 篇，可清理 ${ret.expirableEntries} 篇"
                    } else {
                        "正在读取统计…"
                    },
                    trailing = {
                        MochiSegmentedControl(
                            selectedIndex = selectedRetIdx,
                            onSelect = { idx ->
                                val days = RETENTION_OPTIONS.getOrElse(idx) { 90 }
                                scope.launch {
                                    store.saveRetentionDays(days)
                                        .onSuccess {
                                            retention = it
                                            toast.show(if (days == 0) "已设为永久保留" else "已设为保留 $days 天")
                                        }
                                        .onFailure { toast.show("保存失败", subtitle = it.message) }
                                }
                            },
                            items = RETENTION_LABELS,
                            behavior = MochiSegmentedDefaults.behavior(height = 30.dp),
                        )
                    },
                )
                MochiListButton(
                    text = if (purging) "正在清理…" else "立即清理过期未星标文章",
                    destructive = true,
                    onClick = {
                        if (purging) return@MochiListButton
                        confirmPurge = true
                    },
                )
            }
        }

        MochiListSection(header = "关于与更新") {
            MochiListRow(
                title = "当前版本",
                subtitle = updater.localTag,
                trailing = {
                    Text(
                        text = if (checkingUpdate) "检查中…" else "检查更新",
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.primary,
                    )
                },
                onClick = if (!checkingUpdate) {
                    {
                        checkingUpdate = true
                        scope.launch {
                            try {
                                updater.checkAndDownload()
                                    .onSuccess { result ->
                                        when (result) {
                                            is UpdateResult.Downloading ->
                                                toast.show("发现新版本 ${result.tag}，已交由系统下载", subtitle = "完成后点通知安装")
                                            UpdateResult.Latest ->
                                                toast.show("已是最新版 ${updater.localTag}")
                                            is UpdateResult.Dev ->
                                                toast.show("当前为测试版，远端最新 ${result.remoteTag}")
                                        }
                                    }
                                    .onFailure { err ->
                                        toast.show("检查更新失败", subtitle = err.message)
                                    }
                            } finally {
                                checkingUpdate = false
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }

        if (state.config.base.isNotBlank() || state.config.apiToken.isNotBlank()) {
            MochiListSection {
                MochiListButton(
                    text = "清空配置",
                    destructive = true,
                    centered = true,
                    onClick = { confirmClear = true },
                )
            }
        }
    }

    MochiDialog(
        visible = confirmPurge,
        onDismissRequest = { confirmPurge = false },
        title = "清理过期文章？",
        message = "将立即删除超过当前留存天数且未加星标的旧文章，星标文章不受影响。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmPurge = false
            },
            MochiDialogAction("清理", MochiDialogActionRole.Destructive) {
                confirmPurge = false
                purging = true
                scope.launch {
                    store.purgeExpired()
                        .onSuccess { res ->
                            toast.show("已清理 ${res.deleted} 篇旧文章", subtitle = "剩余 ${res.remaining} 篇")
                            store.loadRetention().onSuccess { retention = it }
                        }
                        .onFailure { toast.show("清理失败", subtitle = it.message) }
                    purging = false
                }
            },
        ),
    )

    MochiDialog(
        visible = confirmClear,
        onDismissRequest = { confirmClear = false },
        title = "清空服务配置？",
        message = "将删除本机安全存储的服务器地址、Token 以及本地文章缓存。",
        actions = persistentListOf(
            MochiDialogAction("取消", MochiDialogActionRole.Cancel) {
                confirmClear = false
            },
            MochiDialogAction("清空", MochiDialogActionRole.Destructive) {
                confirmClear = false
                store.clearConfig()
                    .onSuccess {
                        baseInput = "https://rss.o9o.cn"
                        tokenInput = ""
                        errorText = null
                        retention = null
                        toast.show("已清空配置")
                    }
                    .onFailure { err ->
                        errorText = err.message ?: "清空失败"
                    }
            },
        ),
    )
}
