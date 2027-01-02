package cn.coppea.rssreader.feature.rss

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListRow
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixListTrailingValue
import cn.coppea.rssreader.core.ui.MiuixTextFieldRow
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdatePhase
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun UpdateSettingsScreen(
    store: RssStore,
    updater: AppUpdater,
    toast: AppToastState,
    onSaved: () -> Unit = {},
) {
    val initialProxy = remember(store) { store.state.value.prefs.updateProxyCustomUrl }
    val savedProxy by remember(store) {
        store.state.map { it.prefs.updateProxyCustomUrl }.distinctUntilChanged()
    }.collectAsState(initial = initialProxy)
    val phase by updater.phase.collectAsState()
    val context = LocalContext.current

    var proxyInput by remember(savedProxy) {
        mutableStateOf(savedProxy)
    }
    val form = rememberSettingsFormState()
    val dirty = proxyInput.trim() != savedProxy.trim()

    fun submitSaveProxy() {
        AppUpdater.normalizeProxyPrefix(proxyInput)
            .onSuccess { normalized ->
                store.updatePrefs { it.copy(updateProxyCustomUrl = normalized) }
                proxyInput = normalized
                form.clearError()
                toast.show("已保存代理前缀")
            }
            .onFailure { err ->
                form.setError("更新线路配置有误", err.message ?: "代理前缀地址格式无效")
            }
    }

    val requestDownload: (UpdatePhase.Available) -> Unit = { available ->
        AppUpdater.normalizeProxyPrefix(proxyInput).onSuccess { normalized ->
            form.clearError()
            if (normalized != savedProxy) {
                store.updatePrefs { it.copy(updateProxyCustomUrl = normalized) }
                proxyInput = normalized
            }
            updater.startDownload(available, normalized)
        }.onFailure { err ->
            val msg = err.message ?: "代理前缀地址格式无效"
            form.setError("更新线路配置有误", msg)
            toast.show("代理前缀无效", subtitle = msg)
        }
    }

    val openReleases: () -> Unit = {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.LATEST_RELEASE_URL)))
        }.onFailure { err ->
            toast.show("无法打开浏览器", subtitle = err.message)
        }
    }

    SettingsFormScaffold(
        title = "版本与更新",
        dirty = dirty,
        form = form,
        actions = {
            MiuixBarButton(
                text = "保存",
                onClick = ::submitSaveProxy,
                enabled = dirty,
            )
        },
    ) {
        MiuixListSection(header = "版本信息") {
            MiuixListRow(
                title = "当前版本",
                subtitle = "仓库 coppea/RSS-Reader",
                trailing = {
                    MiuixListTrailingValue(updater.localTag)
                },
            )
            MiuixListButton(
                text = if (phase is UpdatePhase.Checking) "正在检查更新…" else "检查更新",
                onClick = {
                    if (phase is UpdatePhase.Checking) return@MiuixListButton
                    updater.check()
                },
            )
        }

        when (val p = phase) {
            UpdatePhase.Idle, UpdatePhase.Checking -> Unit
            is UpdatePhase.Latest -> MiuixListSection(header = "更新状态") {
                MiuixListRow(title = "已是最新版 ${p.tag}")
            }
            is UpdatePhase.Dev -> MiuixListSection(header = "更新状态") {
                MiuixListRow(title = "当前为测试版", subtitle = "远端最新 ${p.remoteTag}")
            }
            is UpdatePhase.Available -> MiuixListSection(header = "更新状态") {
                MiuixListRow(
                    title = "发现新版本 ${p.tag}",
                    subtitle = p.size?.takeIf { it > 0L }?.let { "安装包 ${RssFormatters.formatBytes(it)}" },
                )
                MiuixListButton(text = "下载", onClick = { requestDownload(p) })
                MiuixListButton(text = "在浏览器打开 Releases", onClick = openReleases)
            }
            is UpdatePhase.Started -> MiuixListSection(header = "更新状态") {
                MiuixListRow(
                    title = "已开始下载 ${p.tag}",
                    subtitle = "完成后在通知栏点下载完成通知安装",
                )
            }
            is UpdatePhase.Failed -> MiuixListSection(header = "更新状态") {
                MiuixListRow(title = p.message, subtitle = "可重新检查，或用浏览器打开 Releases")
                MiuixListButton(text = "在浏览器打开 Releases", onClick = openReleases)
            }
        }

        MiuixListSection(
            header = "下载线路",
            footer = "可选：填写 GitHub 代理前缀（如 https://gh-proxy.com/），留空直连。仅影响安装包下载，检查更新始终直连 GitHub API。",
        ) {
            MiuixTextFieldRow(
                title = "下载代理前缀",
                value = proxyInput,
                onValueChange = {
                    proxyInput = it
                    form.clearError()
                },
                placeholder = "https://gh-proxy.com/",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        }

        SettingsFormError(form)
    }

    SettingsLeaveGuard(form = form, dirty = dirty, onDiscard = onSaved)
}
