package cn.coppea.rssreader.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/**
 * B3 起的底部面板状态：沿用原 `MochiSheetState` 的 `show()/hide()` 调用形态，
 * 内部只记一个可见标志，交给 miuix `WindowBottomSheet`（窗口级渲染，不需要 `Scaffold` 的 popup host）。
 */
@Stable
class AppSheetState internal constructor(initialVisible: Boolean = false) {
    var visible by mutableStateOf(initialVisible)
        private set

    /** 与旧 `MochiSheetState` 同名只读属性：调用点用它做 remember 键与条件判断。 */
    val isVisible: Boolean get() = visible

    fun show() {
        visible = true
    }

    fun hide() {
        visible = false
    }
}

@Composable
fun rememberAppSheetState(): AppSheetState = rememberSaveable(
    saver = Saver(
        save = { it.visible },
        restore = { AppSheetState(it) },
    ),
) { AppSheetState() }

/**
 * 底部面板：标题栏映射到 `WindowBottomSheet` 的 `title / startAction / endAction`，
 * 正文放在可滚动 Column 里（面板内容超过半屏时由内部滚动承接，拖拽关闭交给 miuix 的嵌套滚动）。
 */
@Composable
fun MiuixSheet(
    state: AppSheetState,
    title: String? = null,
    startAction: (@Composable () -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    WindowBottomSheet(
        show = state.visible,
        title = title,
        startAction = startAction,
        endAction = endAction,
        onDismissRequest = { state.hide() },
    ) {
        CompositionLocalProvider(LocalMiuixSectionHorizontalPadding provides 0.dp) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}
