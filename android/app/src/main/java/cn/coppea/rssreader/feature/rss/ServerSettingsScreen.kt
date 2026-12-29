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
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiListTextFieldRow
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.theme.MochiTheme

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
    var errorText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    FeatureSettingsScaffold(
        title = "服务器与连接",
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
                    errorText = null
                },
                placeholder = "https://rss.example.com",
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
                        errorText = null
                        toast.show("已清空配置")
                    }
                    .onFailure { err ->
                        errorText = err.message ?: "清空失败"
                    }
            },
        ),
    )
}
