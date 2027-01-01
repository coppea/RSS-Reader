package cn.coppea.rssreader.core.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 应用级语义色（订阅源头像底、标签色块、状态强调），不并入 MiuixTheme 的色槽。
 * 深浅判定跟随 miuix 主题（与官方 glass 指南同口径：背景亮度 < 0.5 视为深色）。
 */
enum class AppTone(
    val light: Color,
    val dark: Color,
) {
    Red(Color(0xFFFF3B30), Color(0xFFFF453A)),
    Amber(Color(0xFFD97706), Color(0xFFFF9F0A)),
    Green(Color(0xFF248A3D), Color(0xFF30D158)),
    Blue(Color(0xFF007AFF), Color(0xFF0A84FF)),
    Orange(Color(0xFFE67700), Color(0xFFFF9F0A)),
    Purple(Color(0xFFAF52DE), Color(0xFFBF5AF2)),
    Teal(Color(0xFF0D9488), Color(0xFF40C8E0)),
    Pink(Color(0xFFD6336C), Color(0xFFFF375F)),
    Indigo(Color(0xFF5856D6), Color(0xFF5E5CE6)),
    Slate(Color(0xFF636366), Color(0xFF98989D)),
}

@Composable
@ReadOnlyComposable
private fun miuixIsDark(): Boolean = MiuixTheme.colorScheme.background.luminance() < 0.5f

@Composable
@ReadOnlyComposable
fun appTone(tone: AppTone): Color =
    if (miuixIsDark()) tone.dark else tone.light

@Composable
@ReadOnlyComposable
fun softTint(color: Color): Color =
    color.copy(
        alpha = if (miuixIsDark()) 0.20f else 0.12f,
    )

@Composable
@ReadOnlyComposable
fun surfaceVariantTint(): Color =
    MiuixTheme.colorScheme.surfaceVariant.copy(
        alpha = if (miuixIsDark()) 0.55f else 0.70f,
    )
