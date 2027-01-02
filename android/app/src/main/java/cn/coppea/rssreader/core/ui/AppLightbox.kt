package cn.coppea.rssreader.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.LocalContentColor

/**
 * B6 自建灯箱（替换旧 `MochiLightbox` / `rememberMochiLightboxState`）：
 * 全屏黑底查看图片，右上角关闭按钮 + 系统返回关闭，底部 `caption` 槽位（翻页按钮与页码由调用点提供）。
 * 相比旧组件少了「从缩略图放大/拖拽下滑关闭/双击缩放」这类共享元素动画与手势，只保留查看/翻页/关闭。
 */
@Stable
class AppLightboxState internal constructor() {
    /** 当前展示的资源键；`null` 表示已关闭。 */
    var activeKey: Any? by mutableStateOf(null)
        private set

    /** 打开指定键的媒体查看。 */
    fun open(key: Any) {
        activeKey = key
    }

    /** 关闭当前查看。 */
    fun dismiss() {
        activeKey = null
    }
}

@Composable
fun rememberAppLightboxState(): AppLightboxState = remember { AppLightboxState() }

@Composable
fun AppLightbox(
    state: AppLightboxState,
    modifier: Modifier = Modifier,
    caption: (@Composable (key: Any) -> Unit)? = null,
    content: @Composable (key: Any) -> Unit,
) {
    val key = state.activeKey ?: return
    BackHandler(enabled = true) { state.dismiss() }
    // 灯箱内容永远画在黑底上：内容色固定为白色，调用点里的图标/文字（含 LocalContentColor.current）跟着变白。
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            content(key)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                IconButton(
                    onClick = { state.dismiss() },
                    modifier = Modifier.semantics { contentDescription = "关闭图片查看器" },
                    backgroundColor = Color.Black.copy(alpha = 0.45f),
                ) {
                    AppIcon("x", size = 22.dp, tint = Color.White)
                }
            }
            if (caption != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    caption(key)
                }
            }
        }
    }
}
