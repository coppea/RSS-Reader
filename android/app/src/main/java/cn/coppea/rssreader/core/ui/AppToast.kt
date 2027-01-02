package cn.coppea.rssreader.core.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult

/** 普通提示停留时长，对齐原 Mochi Toast 默认值 2200ms。 */
private const val ToastDurationMillis = 2200L

/** 带撤销提示停留时长，对齐原 Mochi 撤销提示 5000ms。 */
private const val UndoDurationMillis = 5000L

/**
 * B3 起的页面提示状态：调用约定与原 `MochiToastState` 保持一致（各屏共用一个对象传参），
 * 实现换成 miuix `SnackbarHostState`：`show` 底部短提示，`showUndo` 带一个动作按钮。
 */
@Stable
class AppToastState internal constructor() {
    internal val hostState = SnackbarHostState()
    internal var scope: CoroutineScope? = null

    /**
     * 显示一条短提示。`title` 为第一行，`subtitle` 为第二行（Snackbar 文本最多两行，超出省略）。
     * 与原 Mochi Toast 的「替换当前提示」不同，miuix Snackbar 会排队/堆叠：连发多条时依次各自停留。
     */
    fun show(title: String, subtitle: String? = null) {
        val scope = scope ?: return
        val message = subtitle?.takeIf { it.isNotBlank() }?.let { "$title\n$it" } ?: title
        scope.launch {
            // 新提示顶掉旧提示，避免连续操作时排队连播。
            hostState.currentSnackbarData?.dismiss()
            hostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Custom(ToastDurationMillis),
            )
        }
    }

    /** 带「撤销」动作的提示：点动作执行 [onUndo]；自动消失、划走或被新提示顶掉时不执行。 */
    fun showUndo(title: String, actionLabel: String, onUndo: () -> Unit) {
        val scope = scope ?: return
        scope.launch {
            val result = hostState.showSnackbar(
                message = title,
                actionLabel = actionLabel,
                duration = SnackbarDuration.Custom(UndoDurationMillis),
            )
            if (result == SnackbarResult.ActionPerformed) onUndo()
        }
    }
}

@Composable
fun rememberAppToastState(): AppToastState = remember { AppToastState() }

/**
 * 根部的提示宿主：覆盖在全屏最上层、底部居中（miuix SnackbarHost 自带 12dp 底边距）。
 * 只有宿主自身占位，宿主之外的区域不拦触摸。
 */
@Composable
fun AppToastHost(
    state: AppToastState,
    bottomOffset: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val animatedBottom by animateDpAsState(
        targetValue = bottomOffset,
        animationSpec = tween(durationMillis = 180),
        label = "toastBottomOffset",
    )
    DisposableEffect(state, scope) {
        state.scope = scope
        onDispose { state.scope = null }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .padding(bottom = animatedBottom),
        contentAlignment = Alignment.BottomCenter,
    ) {
        SnackbarHost(state = state.hostState)
    }
}
