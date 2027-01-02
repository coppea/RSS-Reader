package cn.coppea.rssreader.feature.rss

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 正文 WebView 全部主题色的唯一来源，100% 从 miuix `Colors` 槽位派生。
 * 移除了旧版紫色 `--ai-*`、渐变 `--status-fade-*` 与上下拉 `--pull-*` 变量；
 * 卡片/引用/代码块在深色纯黑底上用 `surfaceContainer` / `surfaceContainerHigh`，
 * 在浅色纯白底上反转为 `surfaceContainerHigh` / `surfaceContainer`，确保与正文画布清晰分层；
 * AI 摘要卡片在浅/深色下统一使用基于 `primary` 的淡蓝底与细蓝描边（`--summary-bg` / `--summary-border`）。
 */
class ArticlePalette(
    val bg: String,
    val fg: String,
    val fgSecondary: String,
    val muted: String,
    val accent: String,
    val accentSoft: String,
    val onAccent: String,
    val cardBg: String,
    val cardBgElevated: String,
    val summaryBg: String,
    val summaryBorder: String,
    val divider: String,
    val trBorder: String,
    val linkBorder: String,
    val warnBg: String,
    val warnFg: String,
) {
    fun cssVars(): List<Pair<String, String>> = listOf(
        "--bg" to bg,
        "--fg" to fg,
        "--fg-secondary" to fgSecondary,
        "--muted" to muted,
        "--accent" to accent,
        "--accent-soft" to accentSoft,
        "--on-accent" to onAccent,
        "--card-bg" to cardBg,
        "--card-bg-elevated" to cardBgElevated,
        "--summary-bg" to summaryBg,
        "--summary-border" to summaryBorder,
        "--divider" to divider,
        "--tr-border" to trBorder,
        "--link-border" to linkBorder,
        "--warn-bg" to warnBg,
        "--warn-fg" to warnFg,
    )

    companion object {
        private val darkPalette: ArticlePalette by lazy { from(darkColorScheme()) }
        private val lightPalette: ArticlePalette by lazy { from(lightColorScheme()) }

        fun of(isDark: Boolean): ArticlePalette = if (isDark) darkPalette else lightPalette

        /** 深色底用 surface（#000000 纯黑）、浅色底用 background（#FFFFFF 纯白），其余取 miuix 语义槽。 */
        fun from(c: Colors): ArticlePalette {
            val dark = c.background.luminance() < 0.5f
            val page = if (dark) c.surface else c.background
            return ArticlePalette(
                bg = page.toCss(),
                fg = c.onSurface.toCss(),
                fgSecondary = c.onSurfaceSecondary.toCss(),
                muted = c.onSurfaceVariantSummary.toCss(),
                accent = c.primary.toCss(),
                accentSoft = c.primary.copy(alpha = if (dark) 0.20f else 0.10f).toCss(),
                onAccent = c.onPrimary.toCss(),
                cardBg = (if (dark) c.surfaceContainer else c.surfaceContainerHigh).toCss(),
                cardBgElevated = (if (dark) c.surfaceContainerHigh else c.surfaceContainer).toCss(),
                summaryBg = c.primary.copy(alpha = if (dark) 0.14f else 0.06f).toCss(),
                summaryBorder = c.primary.copy(alpha = if (dark) 0.28f else 0.16f).toCss(),
                divider = c.outline.copy(alpha = if (dark) 0.35f else 0.24f).toCss(),
                trBorder = c.primary.copy(alpha = 0.48f).toCss(),
                linkBorder = c.primary.copy(alpha = 0.32f).toCss(),
                warnBg = c.error.copy(alpha = if (dark) 0.18f else 0.10f).toCss(),
                warnFg = c.error.toCss(),
            )
        }

        private fun Color.toCss(): String {
            val r = (red * 255f).roundToInt().coerceIn(0, 255)
            val g = (green * 255f).roundToInt().coerceIn(0, 255)
            val b = (blue * 255f).roundToInt().coerceIn(0, 255)
            return if (alpha >= 0.999f) {
                String.format(Locale.US, "#%02X%02X%02X", r, g, b)
            } else if (alpha <= 0f) {
                String.format(Locale.US, "rgba(%d,%d,%d,0)", r, g, b)
            } else {
                String.format(Locale.US, "rgba(%d,%d,%d,%.2f)", r, g, b, alpha)
            }
        }
    }
}
