package cn.coppea.rssreader.feature.rss

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import cn.coppea.rssreader.core.ui.FeatureSettingsScaffold
import cn.coppea.rssreader.core.ui.MiuixBackButton
import cn.coppea.rssreader.core.ui.SettingsErrorRow
import cn.coppea.rssreader.core.ui.UnsavedChangesLeaveGuard
import cn.coppea.rssreader.core.ui.blockSwipeBack

/** 设置表单页共享的错误提示与离开确认状态。 */
@Stable
internal class SettingsFormState {
    var errorTitle by mutableStateOf("操作失败")
    var errorMessage by mutableStateOf<String?>(null)
    var errorRetry by mutableStateOf<(() -> Unit)?>(null)
    var showLeaveConfirm by mutableStateOf(false)

    fun clearError() {
        errorMessage = null
        errorRetry = null
    }

    fun setError(title: String, message: String, retry: (() -> Unit)? = null) {
        errorTitle = title
        errorMessage = message
        errorRetry = retry
    }

    fun requestLeave() {
        showLeaveConfirm = true
    }
}

@Composable
internal fun rememberSettingsFormState(): SettingsFormState = remember { SettingsFormState() }

/** 带脏状态保护的设置页外壳：未保存修改时禁止侧滑返回，返回键改为弹离开确认。 */
@Composable
internal fun SettingsFormScaffold(
    title: String,
    dirty: Boolean,
    backTitle: (String) -> String,
    form: SettingsFormState,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    FeatureSettingsScaffold(
        title = title,
        modifier = if (dirty) Modifier.blockSwipeBack() else Modifier,
        navigationIcon = {
            MiuixBackButton(
                history = if (dirty) null else backTitle,
                onClick = if (dirty) form::requestLeave else null,
            )
        },
        actions = actions,
        content = content,
    )
}

@Composable
internal fun SettingsFormError(form: SettingsFormState) {
    val message = form.errorMessage
    if (!message.isNullOrBlank()) {
        SettingsErrorRow(
            title = form.errorTitle,
            message = message,
            onRetry = form.errorRetry,
        )
    }
}

@Composable
internal fun SettingsLeaveGuard(
    form: SettingsFormState,
    dirty: Boolean,
    onDiscard: () -> Unit,
) {
    UnsavedChangesLeaveGuard(
        dirty = dirty,
        confirmVisible = form.showLeaveConfirm,
        onConfirmVisibleChange = { form.showLeaveConfirm = it },
        onDiscard = onDiscard,
    )
}
