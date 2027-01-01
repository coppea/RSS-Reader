package cn.coppea.rssreader.feature.rss

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MochiListTrailingValue
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import cn.coppea.rssreader.feature.update.AppUpdater
import cn.coppea.rssreader.feature.update.UpdatePhase
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton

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

    var proxyInput by remember(state.prefs.updateProxyCustomUrl) {
        mutableStateOf(state.prefs.updateProxyCustomUrl)
    }
    var proxyError by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<UpdatePhase.Available?>(null) }
    var pendingPrefix by remember { mutableStateOf("") }

    // Android 8/9 写入公共「下载」目录需要旧存储权限；Android 10+ 不需要。
    val storageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val target = pendingDownload
        pendingDownload = null
        if (target != null) {
            if (granted) {
                updater.startDownload(target, pendingPrefix)
            } else {
                toast.show("需要存储权限才能保存安装包")
            }
        }
    }

    val requestDownload: (UpdatePhase.Available) -> Unit = { available ->
        AppUpdater.normalizeProxyPrefix(proxyInput).onSuccess { normalized ->
            proxyError = null
            if (normalized != state.prefs.updateProxyCustomUrl) {
                store.updatePrefs { it.copy(updateProxyCustomUrl = normalized) }
                proxyInput = normalized
            }
            val legacyPermissionMissing = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            if (legacyPermissionMissing) {
                pendingDownload = available
                pendingPrefix = normalized
                storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                updater.startDownload(available, normalized)
            }
        }.onFailure { err ->
            val msg = err.message ?: "代理前缀地址格式无效"
            proxyError = msg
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

    FeatureSettingsScaffold(
        title = "版本与更新",
        navigationIcon = { MochiBackButton(history = backTitle) },
    ) {
        MochiListSection(header = "版本信息") {
            MochiListRow(
                title = "当前版本",
                subtitle = "仓库 coppea/RSS-Reader",
                trailing = {
                    MochiListTrailingValue(updater.localTag)
                },
            )
            MochiListButton(
                text = if (phase is UpdatePhase.Checking) "正在检查更新…" else "检查更新",
                onClick = {
                    if (phase is UpdatePhase.Checking) return@MochiListButton
                    updater.check()
                },
            )
        }

        when (val p = phase) {
            UpdatePhase.Idle, UpdatePhase.Checking -> Unit
            is UpdatePhase.Latest -> MochiListSection(header = "更新状态") {
                MochiListRow(title = "已是最新版 ${p.tag}")
            }
            is UpdatePhase.Dev -> MochiListSection(header = "更新状态") {
                MochiListRow(title = "当前为测试版", subtitle = "远端最新 ${p.remoteTag}")
            }
            is UpdatePhase.Available -> MochiListSection(header = "更新状态") {
                MochiListRow(
                    title = "发现新版本 ${p.tag}",
                    subtitle = p.size?.takeIf { it > 0L }?.let { "安装包 ${RssFormatters.formatBytes(it)}" },
                )
                MochiListButton(text = "下载", onClick = { requestDownload(p) })
                MochiListButton(text = "在浏览器打开 Releases", onClick = openReleases)
            }
            is UpdatePhase.Started -> MochiListSection(header = "更新状态") {
                MochiListRow(
                    title = "已开始下载 ${p.tag}",
                    subtitle = "完成后在通知栏，或「文件管理 → 下载」里点安装包安装",
                )
            }
            is UpdatePhase.Failed -> MochiListSection(header = "更新状态") {
                MochiListRow(title = p.message, subtitle = "可重新检查，或用浏览器打开 Releases")
                MochiListButton(text = "在浏览器打开 Releases", onClick = openReleases)
            }
        }

        MochiListSection(
            header = "下载线路",
            footer = "可选：填写 GitHub 代理前缀（如 https://gh-proxy.com/），留空直连。仅影响安装包下载，检查更新始终直连 GitHub API。",
        ) {
            MochiListTextFieldRow(
                label = "下载代理前缀",
                value = proxyInput,
                onValueChange = {
                    proxyInput = it
                    proxyError = null
                },
                placeholder = "https://gh-proxy.com/",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            MochiListButton(
                text = "保存代理前缀",
                onClick = {
                    AppUpdater.normalizeProxyPrefix(proxyInput)
                        .onSuccess { normalized ->
                            store.updatePrefs { it.copy(updateProxyCustomUrl = normalized) }
                            proxyInput = normalized
                            proxyError = null
                            toast.show("已保存代理前缀")
                        }
                        .onFailure { err ->
                            proxyError = err.message ?: "代理前缀地址格式无效"
                        }
                },
            )
        }

        if (!proxyError.isNullOrBlank()) {
            SettingsErrorRow(
                title = "更新线路配置有误",
                message = proxyError.orEmpty(),
            )
        }
    }
}
