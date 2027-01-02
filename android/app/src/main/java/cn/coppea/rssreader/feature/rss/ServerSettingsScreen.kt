package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import cn.coppea.rssreader.core.ui.AppToastState
import cn.coppea.rssreader.core.ui.MiuixBarButton
import cn.coppea.rssreader.core.ui.MiuixDialog
import cn.coppea.rssreader.core.ui.MiuixDialogAction
import cn.coppea.rssreader.core.ui.MiuixDialogActionRole
import cn.coppea.rssreader.core.ui.MiuixListButton
import cn.coppea.rssreader.core.ui.MiuixListSection
import cn.coppea.rssreader.core.ui.MiuixTextFieldRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun ServerSettingsScreen(
    store: RssStore,
    toast: AppToastState,
    onSaved: () -> Unit,
) {
    val initialConfig = remember(store) { store.state.value.config }
    val savedConfig by remember(store) {
        store.state.map { it.config }.distinctUntilChanged()
    }.collectAsState(initial = initialConfig)
    val scope = rememberCoroutineScope()

    var baseInput by remember(savedConfig.base) { mutableStateOf(savedConfig.base) }
    var tokenInput by remember(savedConfig.apiToken) { mutableStateOf(savedConfig.apiToken) }
    val form = rememberSettingsFormState()
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    // 脏状态：输入与已保存配置（按 trim 口径）不一致时，保存按钮才可点、离开需确认。
    val dirty = baseInput.trim() != savedConfig.base.trim() ||
        tokenInput.trim() != savedConfig.apiToken.trim()
    fun submitSave() {
        if (saving) return
        saving = true
        store.saveConfig(baseInput, tokenInput)
            .onSuccess {
                saving = false
                form.clearError()
                toast.show("已保存服务配置")
                onSaved()
            }
            .onFailure { err ->
                saving = false
                form.setError("保存失败", err.message ?: "保存失败") { submitSave() }
            }
    }

    fun submitTest() {
        if (testing) return
        testing = true
        form.clearError()
        scope.launch {
            try {
                store.testConnection(baseInput, tokenInput)
                    .onSuccess { res ->
                        if (!res.authenticated) {
                            form.setError("Token 验证未通过", "连接成功，但 Token 验证未通过") { submitTest() }
                            toast.show("Token 验证失败")
                        } else {
                            toast.show(
                                "连接成功",
                                subtitle = "${res.health.feedCount} 个订阅源，${res.health.unreadCount} 篇未读",
                            )
                        }
                    }
                    .onFailure { err ->
                        form.setError("连接失败", err.message ?: "连接失败") { submitTest() }
                        toast.show("连接失败", subtitle = err.message)
                    }
            } finally {
                testing = false
            }
        }
    }

    SettingsFormScaffold(
        title = "服务器连接",
        dirty = dirty,
        form = form,
        actions = {
            MiuixBarButton(
                text = if (saving) "保存中" else "保存",
                onClick = { submitSave() },
                enabled = dirty && !saving,
            )
        },
    ) {
        MiuixListSection(
            header = "服务配置",
            footer = "公网地址仅支持 https://，本机或内网可使用 http://。Token 仅加密保存在本机 Android Keystore 中。",
        ) {
            MiuixTextFieldRow(
                title = "地址",
                value = baseInput,
                onValueChange = {
                    baseInput = it
                    form.clearError()
                },
                placeholder = "https://rss.example.com",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            MiuixTextFieldRow(
                title = "Token",
                value = tokenInput,
                onValueChange = {
                    tokenInput = it
                    form.clearError()
                },
                placeholder = "APP_TOKEN",
                secure = true,
            )
            MiuixListButton(
                text = if (testing) "正在测试连接…" else "测试连接",
                onClick = { submitTest() },
            )
        }

        SettingsFormError(form)

        if (savedConfig.base.isNotBlank() || savedConfig.apiToken.isNotBlank()) {
            MiuixListSection {
                MiuixListButton(
                    text = "清空本地配置",
                    destructive = true,
                    centered = true,
                    onClick = { confirmClear = true },
                )
            }
        }
    }

    MiuixDialog(
        visible = confirmClear,
        onDismissRequest = { confirmClear = false },
        title = "清空服务配置？",
        message = "将删除本机安全存储的服务器地址、Token 以及本地文章缓存。",
        actions = persistentListOf(
            MiuixDialogAction("取消", MiuixDialogActionRole.Cancel) {
                confirmClear = false
            },
            MiuixDialogAction("清空", MiuixDialogActionRole.Destructive) {
                confirmClear = false
                store.clearConfig()
                    .onSuccess {
                        baseInput = ""
                        tokenInput = ""
                        form.clearError()
                        toast.show("已清空配置")
                    }
                    .onFailure { err ->
                        form.setError("清空失败", err.message ?: "清空失败")
                    }
            },
        ),
    )

    SettingsLeaveGuard(form = form, dirty = dirty, onDiscard = onSaved)
}
