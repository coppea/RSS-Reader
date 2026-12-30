package cn.coppea.rssreader.feature.rss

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdateResult
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme

@Composable
fun UpdateSettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    val presets = remember { AppUpdater.PROXY_PRESETS }
    val presetLabels = remember { presets.map { it.label }.toImmutableList() }
    val selectedPresetIdx = presets.indexOfFirst { it.id == state.prefs.updateProxyPreset }.coerceAtLeast(0)

    var checkingUpdate by remember { mutableStateOf(false) }
    var customProxyInput by remember(state.prefs.updateProxyCustomUrl) {
        mutableStateOf(state.prefs.updateProxyCustomUrl)
    }
    var proxyError by remember { mutableStateOf<String?>(null) }

    FeatureSettingsScaffold(
        title = "版本与更新",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(header = "版本信息") {
            MochiListRow(
                title = "当前版本",
                subtitle = "仓库 coppea/RSS-Reader",
                value = updater.localTag,
            )
            MochiListButton(
                text = if (checkingUpdate) "正在检查更新…" else "立即检查更新",
                onClick = {
                    if (checkingUpdate) return@MochiListButton
                    val resolved = AppUpdater.resolveProxyPrefix(
                        presetId = state.prefs.updateProxyPreset,
                        customUrl = customProxyInput,
                    )
                    val normalizedPrefix = resolved.getOrElse { err ->
                        val msg = err.message ?: "代理前缀地址格式无效"
                        proxyError = msg
                        toast.show("代理前缀无效", subtitle = msg)
                        return@MochiListButton
                    }
                    proxyError = null
                    if (state.prefs.updateProxyPreset == AppUpdater.PRESET_CUSTOM &&
                        normalizedPrefix != state.prefs.updateProxyCustomUrl
                    ) {
                        store.updatePrefs { it.copy(updateProxyCustomUrl = normalizedPrefix) }
                        customProxyInput = normalizedPrefix
                    }
                    checkingUpdate = true
                    scope.launch {
                        try {
                            updater.checkAndDownload(proxyPrefix = normalizedPrefix)
                                .onSuccess { result ->
                                    when (result) {
                                        is UpdateResult.Downloading ->
                                            toast.show(
                                                "发现新版本 ${result.tag}，已交由系统下载",
                                                subtitle = "完成后点通知安装",
                                            )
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
                },
            )
        }

        MochiListSection(
            header = "更新代理前缀",
            footer = "国内网络可选择预设的 GitHub 加速前缀或填写自定义前缀（如 https://gh-proxy.com/），用于检查版本与下载安装包。",
        ) {
            MochiListPickerRow(
                title = "加速线路",
                options = presetLabels,
                selectedIndex = selectedPresetIdx,
                onSelect = { idx ->
                    val chosen = presets.getOrElse(idx) { presets.first() }
                    proxyError = null
                    store.updatePrefs { it.copy(updateProxyPreset = chosen.id) }
                },
            )
            if (state.prefs.updateProxyPreset == AppUpdater.PRESET_CUSTOM) {
                MochiListTextFieldRow(
                    label = "自定义前缀",
                    value = customProxyInput,
                    onValueChange = {
                        customProxyInput = it
                        proxyError = null
                    },
                    placeholder = "https://gh-proxy.com/",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                MochiListButton(
                    text = "保存自定义前缀",
                    onClick = {
                        AppUpdater.resolveProxyPrefix(
                            presetId = AppUpdater.PRESET_CUSTOM,
                            customUrl = customProxyInput,
                        ).onSuccess { normalized ->
                            store.updatePrefs { it.copy(updateProxyCustomUrl = normalized) }
                            customProxyInput = normalized
                            proxyError = null
                            toast.show("已保存代理前缀")
                        }.onFailure { err ->
                            proxyError = err.message ?: "代理前缀地址格式无效"
                        }
                    },
                )
            }
        }

        if (!proxyError.isNullOrBlank()) {
            Text(
                text = proxyError.orEmpty(),
                style = MochiTheme.textStyles.footnote,
                color = MochiTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}
