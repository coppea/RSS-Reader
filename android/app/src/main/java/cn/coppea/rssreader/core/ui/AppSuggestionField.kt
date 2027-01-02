package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TextField

/**
 * B6 自建「带候选的输入框」（替换旧 `MochiSuggestionField`）：
 * miuix `TextField`（胶囊输入框，`placeholder` 作为占位文案）+ 获得焦点且候选非空时在下方展开候选卡片。
 * 候选由调用点按当前输入筛好；选中候选会先收焦点（收起键盘）再回调 [onSuggestionSelect]。
 */
@Composable
fun AppSuggestionField(
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = "",
    onSuggestionSelect: (String) -> Unit = onValueChange,
) {
    val state = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.edit { replace(0, length, value) }
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { text ->
            if (text != currentValue) currentOnValueChange(text)
        }
    }

    Column(modifier = modifier) {
        TextField(
            state = state,
            modifier = Modifier.fillMaxWidth(),
            label = placeholder,
            useLabelAsPlaceholder = true,
            enabled = enabled,
            lineLimits = TextFieldLineLimits.SingleLine,
            interactionSource = interactionSource,
        )
        if (enabled && focused && suggestions.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                suggestions.forEach { item ->
                    BasicComponent(
                        title = item,
                        onClick = {
                            focusManager.clearFocus()
                            onSuggestionSelect(item)
                        },
                    )
                }
            }
        }
    }
}
