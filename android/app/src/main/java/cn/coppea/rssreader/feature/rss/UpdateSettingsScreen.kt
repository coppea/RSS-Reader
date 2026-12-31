package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdateInstaller
import cn.coppea.rssreader.feature.update.UpdatePhase
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme
import java.io.File

@Composable
fun UpdateSettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: MochiToastState,
    backTitle: (String) -> String,
) {
    val state by store.state.collectAsState()
    val phase by updater.phase.collectAsState()
    val context = LocalContext.current

    val presets = remember { AppUpdater.PROXY_PRESETS }
    val presetLabels = remember { presets.map { it.label }.toImmutableList() }
    val selectedPresetIdx = presets.indexOfFirst { it.id == state.prefs.updateProxyPreset }
        .takeIf { it >= 0 } ?: 0
    val activePresetId = presets.getOrElse(selectedPresetIdx) { presets.first() }.id

    var customProxyInput by remember(state.prefs.updateProxyCustomUrl) {
        mutableStateOf(state.prefs.updateProxyCustomUrl)
    }
    var proxyError by remember { mutableStateOf<String?>(null) }

    val busy = phase is UpdatePhase.Checking ||
        phase is UpdatePhase.Downloading ||
        phase is UpdatePhase.Verifying

    val installApk: (String) -> Unit = { path ->
        runCatching {
            if (!UpdateInstaller.canInstall(context)) {
                context.startActivity(UpdateInstaller.unknownSourcesSettingsIntent(context))
                toast.show("请允许安装未知应用", subtitle = "授权后返回本页点击立即安装")
            } else {
                context.startActivity(UpdateInstaller.installIntent(context, File(path)))
            }
        }.onFailure { err ->
            toast.show("无法调起安装", subtitle = err.message ?: "请稍后重试")
        }
    }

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
                text = when (phase) {
                    UpdatePhase.Checking -> "正在检查更新…"
                    is UpdatePhase.Downloading -> "正在下载…"
                    is UpdatePhase.Verifying -> "正在校验安装包…"
                    is UpdatePhase.Failed -> "重试"
                    else -> "立即检查更新"
                },
                onClick = {
                    if (busy) return@MochiListButton
                    val resolved = AppUpdater.resolveProxyPrefix(
                        presetId = activePresetId,
                        customUrl = customProxyInput,
                    )
                    val normalizedPrefix = resolved.getOrElse { err ->
                        val msg = err.message ?: "代理前缀地址格式无效"
                        proxyError = msg
                        toast.show("代理前缀无效", subtitle = msg)
                        return@MochiListButton
                    }
                    proxyError = null
                    if (activePresetId == AppUpdater.PRESET_CUSTOM &&
                        normalizedPrefix != state.prefs.updateProxyCustomUrl
                    ) {
                        store.updatePrefs { it.copy(updateProxyCustomUrl = normalizedPrefix) }
                        customProxyInput = normalizedPrefix
                    }
                    updater.startUpdate(activePresetId, customProxyInput)
                },
            )
        }

        if (phase !is UpdatePhase.Idle) {
            MochiListSection(header = "更新状态") {
                when (val p = phase) {
                    UpdatePhase.Idle -> Unit
                    UpdatePhase.Checking -> {
                        MochiListRow(
                            title = "正在检查更新…",
                            subtitle = "同时尝试 GitHub API 与各加速线路",
                        )
                    }
                    is UpdatePhase.Latest -> {
                        MochiListRow(
                            title = "已是最新版 ${p.tag}",
                            subtitle = "检查线路：${p.line}",
                        )
                    }
                    is UpdatePhase.Dev -> {
                        MochiListRow(
                            title = "当前为测试版",
                            subtitle = "远端最新 ${p.remoteTag}",
                            value = p.line,
                        )
                    }
                    is UpdatePhase.Downloading -> {
                        val percent = p.totalBytes?.takeIf { it > 0L }?.let {
                            (p.bytes * 100L / it).coerceIn(0L, 100L)
                        }
                        val sizeText = if (p.totalBytes != null) {
                            "${AppUpdater.formatBytes(p.bytes)} / ${AppUpdater.formatBytes(p.totalBytes)}"
                        } else {
                            AppUpdater.formatBytes(p.bytes)
                        }
                        MochiListRow(
                            title = "正在下载 ${p.tag}",
                            subtitle = "线路：${p.line}",
                            value = if (percent != null) "$percent%" else null,
                        )
                        MochiListRow(
                            title = sizeText,
                            subtitle = if (p.speedBytesPerSec > 0L) {
                                "速度 ${AppUpdater.formatBytes(p.speedBytesPerSec)}/s"
                            } else {
                                "正在连接线路…"
                            },
                        )
                    }
                    is UpdatePhase.Verifying -> {
                        MochiListRow(
                            title = "正在校验安装包…",
                            subtitle = "线路：${p.line}",
                        )
                    }
                    is UpdatePhase.ReadyToInstall -> {
                        MochiListRow(
                            title = "已下载 ${p.tag}",
                            subtitle = "已通过大小、SHA-256 与签名校验",
                            value = "待安装",
                        )
                        MochiListRow(
                            title = "下载线路",
                            subtitle = p.line,
                        )
                        MochiListButton(
                            text = "立即安装",
                            onClick = { installApk(p.apkPath) },
                        )
                    }
                    is UpdatePhase.Failed -> {
                        MochiListRow(
                            title = p.message,
                            subtitle = "可点击上方「重试」重新检查",
                        )
                        if (p.details.isNotEmpty()) {
                            Text(
                                text = p.details.joinToString("\n"),
                                style = MochiTheme.textStyles.footnote,
                                color = MochiTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                if (phase is UpdatePhase.Checking ||
                    phase is UpdatePhase.Downloading ||
                    phase is UpdatePhase.Verifying
                ) {
                    MochiListButton(
                        text = "取消",
                        onClick = { updater.cancelUpdate() },
                    )
                }
            }
        }

        MochiListSection(
            header = "更新线路",
            footer = "「自动」会直连 GitHub API 并并发尝试各加速线路；下载时自动换线、支持断点续传，并在安装前校验大小、SHA-256 与签名。也可手动指定优先线路或填写自定义前缀（如 https://gh-proxy.com/）。",
        ) {
            MochiListPickerRow(
                title = "线路模式",
                options = presetLabels,
                selectedIndex = selectedPresetIdx,
                onSelect = { idx ->
                    val chosen = presets.getOrElse(idx) { presets.first() }
                    proxyError = null
                    store.updatePrefs { it.copy(updateProxyPreset = chosen.id) }
                },
            )
            val lastGood = state.prefs.updateLastGoodProxy
            if (lastGood.isNotBlank()) {
                MochiListRow(
                    title = "上次成功下载线路",
                    subtitle = AppUpdater.labelForPrefix(if (lastGood == "direct") "" else lastGood),
                )
            }
            if (activePresetId == AppUpdater.PRESET_CUSTOM) {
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
