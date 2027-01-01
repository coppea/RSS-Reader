package cn.coppea.rssreader.core.ui

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import kotlin.math.PI

/**
 * B6 动效档位：替换原 `MochiMotionTokens` 里项目用到的几档。
 * 弹簧公式沿用 mochi 的口径（`stiffness = (2π / response)²`，阈值默认 0.0005），
 * 参数值与 mochi 同名档位一致，保证动效节奏不因迁移改变。
 */
object AppMotion {
    /** 浮层出现：response 0.42s，阻尼比 0.86（约 1% 过冲）。对应旧 `MochiMotionTokens.Present`。 */
    val Present: SpringSpec<Float> = token(0.42f, 0.86f)

    /** 小浮层弹出：response 0.36s，阻尼比 0.78。对应旧 `MochiMotionTokens.Pop`。 */
    val Pop: SpringSpec<Float> = token(0.36f, 0.78f)

    /** 控件位移：response 0.34s，阻尼比 0.86，阈值 0.5px。对应旧 `MochiMotionTokens.Control`。 */
    val Control: SpringSpec<Float> = token(0.34f, 0.86f, visibilityThreshold = 0.5f)

    /** 收起与落定：response 0.28s，临界阻尼，阈值 0.5px。对应旧 `MochiMotionTokens.Settle`。 */
    val Settle: SpringSpec<Float> = token(0.28f, 1f, visibilityThreshold = 0.5f)

    /** 武装脉冲：response 0.25s，阻尼 0.8（滑行动作行过阈值时用）。 */
    val Pulse: SpringSpec<Float> = token(0.25f, 0.8f)

    /** 按响应时间与阻尼比生成弹簧（`visibilityThreshold` 按需覆盖）。 */
    fun spring(response: Float, damping: Float, visibilityThreshold: Float = 0.0005f): SpringSpec<Float> =
        token(response, damping, visibilityThreshold)

    private fun token(response: Float, damping: Float, visibilityThreshold: Float = 0.0005f): SpringSpec<Float> =
        spring(dampingRatio = damping, stiffness = stiffnessFor(response), visibilityThreshold = visibilityThreshold)

    private fun stiffnessFor(response: Float): Float {
        val omega = 2f * PI.toFloat() / response
        return omega * omega
    }
}
