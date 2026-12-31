package cn.coppea.rssreader.feature.rss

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
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import cn.coppea.rssreader.core.ui.UnsavedChangesLeaveGuard
import cn.coppea.rssreader.core.ui.blockSwipeBack
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton

@Composable
fun ServerSettingsScreen(
    store: RssStore,
    toast: MochiToastState,
    backTitle: (String) -> String,
    onSaved: () -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()

    var baseInput by remember(state.config.base) { mutableStateOf(state.config.base) }
    var tokenInput by remember(state.config.apiToken) { mutableStateOf(state.config.apiToken) }
    var errorTitle by remember { mutableStateOf("操作失败") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var errorRetry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }

    // 脏状态：输入与已保存配置（按 trim 口径）不一致时，保存按钮才可点、离开需确认。
    val dirty = baseInput.trim() != state.config.base.trim() ||
        tokenInput.trim() != state.config.apiToken.trim()
    val requestLeave: () -> Unit = { showLeaveConfirm = true }

    fun clearError() {
        errorMessage = null
        errorRetry = null
    }

    fun submitSave() {
        if (saving) return
        saving = true
        store.saveConfig(baseInput, tokenInput)
            .onSuccess {
                saving = false
                clearError()
                toast.show("已保存服务配置")
                onSaved()
            }
            .onFailure { err ->
                saving = false
                errorTitle = "保存失败"
                errorMessage = err.message ?: "保存失败"
                errorRetry = { submitSave() }
            }
    }

    fun submitTest() {
        if (testing) return
        testing = true
        clearError()
        scope.launch {
            try {
                store.testConnection(baseInput, tokenInput)
                    .onSuccess { res ->
                        if (!res.authenticated) {
                            errorTitle = "Token 验证未通过"
                            errorMessage = "连接成功，但 Token 验证未通过"
                            errorRetry = { submitTest() }
                            toast.show("Token 验证失败")
                        } else {
                            toast.show(
                                "连接成功",
                                subtitle = "${res.health.feedCount} 个订阅源，${res.health.unreadCount} 篇未读",
                            )
                        }
                    }
                    .onFailure { err ->
                        errorTitle = "连接失败"
                        errorMessage = err.message ?: "连接失败"
                        errorRetry = { submitTest() }
                        toast.show("连接失败", subtitle = err.message)
                    }
            } finally {
                testing = false
            }
        }
    }

    FeatureSettingsScaffold(
        title = "服务器连接",
        modifier = if (dirty) Modifier.blockSwipeBack() else Modifier,
        navigationIcon = {
            MochiBackButton(
                history = if (dirty) null else backTitle,
                onClick = if (dirty) requestLeave else null,
            )
        },
        actions = {
            MochiBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = { submitSave() },
                enabled = dirty && !saving,
                navId = "server.settings.save",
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
                    clearError()
                },
                placeholder = "https://rss.example.com",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            MochiListTextFieldRow(
                label = "Token",
                value = tokenInput,
                onValueChange = {
                    tokenInput = it
                    clearError()
                },
                placeholder = "APP_TOKEN",
                secure = true,
            )
            MochiListButton(
                text = if (testing) "正在测试连接…" else "测试连接",
                onClick = { submitTest() },
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            SettingsErrorRow(
                title = errorTitle,
                message = errorMessage.orEmpty(),
                onRetry = errorRetry,
            )
        }

        if (state.config.base.isNotBlank() || state.config.apiToken.isNotBlank()) {
            MochiListSection {
                MochiListButton(
                    text = "清空本地配置",
                    destructive = true,
                    centered = true,
                    onClick = { confirmClear = true },
                )
            }
        }
    }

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
                        baseInput = ""
                        tokenInput = ""
                        clearError()
                        toast.show("已清空配置")
                    }
                    .onFailure { err ->
                        errorTitle = "清空失败"
                        errorMessage = err.message ?: "清空失败"
                        errorRetry = null
                    }
            },
        ),
    )

    UnsavedChangesLeaveGuard(
        dirty = dirty,
        confirmVisible = showLeaveConfirm,
        onConfirmVisibleChange = { showLeaveConfirm = it },
        onDiscard = onSaved,
    )
}
