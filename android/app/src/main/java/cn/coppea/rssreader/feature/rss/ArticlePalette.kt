package cn.coppea.rssreader.feature.rss

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 正文 WebView 全部主题色的唯一来源。
 * `buildDocument` 的 `:root` 变量与 `buildStyleUpdateJs` 的运行时更新都从这里生成，避免两处手写漂移。
 *
 * B1 起取值不再手写 iOS hex，而是从 miuix 的 Colors 槽位派生（见 [from]），27 个 CSS 变量名保持不变；
 * 迁移期 `of(isDark)` 使用 miuix 默认浅/深色方案（与 MiuixTheme + ColorSchemeMode.System 一致，不启用 Monet）。
 * 唯一例外：`--ai-*` 的强调色（紫色）在 miuix 色板里没有对应槽位，保留应用级固定紫色，透明度由深浅色推导。
 */
class ArticlePalette(
    val bg: String,
    val fg: String,
    val trFg: String,
    val muted: String,
    val accent: String,
    val quoteBg: String,
    val border: String,
    val codeBg: String,
    val pullBg: String,
    val pullArmedBg: String,
    val statusFadeStart: String,
    val statusFadeMid: String,
    val statusFadeEnd: String,
    val metaFeedBg: String,
    val trBorder: String,
    val linkBorder: String,
    val warnBg: String,
    val warnFg: String,
    val aiAccent: String,
    val aiAccentSoft: String,
    val aiBorder: String,
    val aiBorderActive: String,
    val aiBg: String,
    val aiBgActive: String,
    val aiBtnBg: String,
    val aiDanger: String,
    val aiDangerSoft: String,
) {
    fun cssVars(): List<Pair<String, String>> = listOf(
        "--bg" to bg,
        "--fg" to fg,
        "--tr-fg" to trFg,
        "--muted" to muted,
        "--accent" to accent,
        "--quote-bg" to quoteBg,
        "--border" to border,
        "--code-bg" to codeBg,
        "--pull-bg" to pullBg,
        "--pull-armed-bg" to pullArmedBg,
        "--status-fade-start" to statusFadeStart,
        "--status-fade-mid" to statusFadeMid,
        "--status-fade-end" to statusFadeEnd,
        "--meta-feed-bg" to metaFeedBg,
        "--tr-border" to trBorder,
        "--link-border" to linkBorder,
        "--warn-bg" to warnBg,
        "--warn-fg" to warnFg,
        "--ai-accent" to aiAccent,
        "--ai-accent-soft" to aiAccentSoft,
        "--ai-border" to aiBorder,
        "--ai-border-active" to aiBorderActive,
        "--ai-bg" to aiBg,
        "--ai-bg-active" to aiBgActive,
        "--ai-btn-bg" to aiBtnBg,
        "--ai-danger" to aiDanger,
        "--ai-danger-soft" to aiDangerSoft,
    )

    companion object {
        /** 应用级 AI 强调色：miuix 色板无紫色槽位，固定取值，深浅色各一档。 */
        private val AiAccentLight = Color(0xFFAF52DE)
        private val AiAccentDark = Color(0xFFBF5AF2)

        private val darkPalette: ArticlePalette by lazy { from(darkColorScheme()) }
        private val lightPalette: ArticlePalette by lazy { from(lightColorScheme()) }

        fun of(isDark: Boolean): ArticlePalette = if (isDark) darkPalette else lightPalette

        /** 槽位映射：深色底用 surface（#000000 纯黑）、浅色底用 background（#FFFFFF 纯白），其余取 miuix 语义槽。 */
        fun from(c: Colors): ArticlePalette {
            val dark = c.background.luminance() < 0.5f
            val page = if (dark) c.surface else c.background
            val aiAccent = if (dark) AiAccentDark else AiAccentLight
            return ArticlePalette(
                bg = page.toCss(),
                fg = c.onSurface.toCss(),
                trFg = c.onSurfaceSecondary.toCss(),
                muted = c.onSurfaceVariantSummary.toCss(),
                accent = c.primary.toCss(),
                quoteBg = c.surfaceContainerHigh.toCss(),
                border = c.outline.toCss(),
                codeBg = c.surfaceContainer.toCss(),
                pullBg = page.copy(alpha = 0.94f).toCss(),
                pullArmedBg = c.primary.copy(alpha = 0.16f).toCss(),
                statusFadeStart = page.copy(alpha = 0.88f).toCss(),
                statusFadeMid = page.copy(alpha = 0.42f).toCss(),
                statusFadeEnd = page.copy(alpha = 0f).toCss(),
                metaFeedBg = c.primary.copy(alpha = 0.18f).toCss(),
                trBorder = c.primary.copy(alpha = 0.45f).toCss(),
                linkBorder = c.primary.copy(alpha = 0.35f).toCss(),
                warnBg = c.error.copy(alpha = 0.14f).toCss(),
                warnFg = c.error.toCss(),
                aiAccent = aiAccent.toCss(),
                aiAccentSoft = aiAccent.copy(alpha = if (dark) 0.22f else 0.12f).toCss(),
                aiBorder = aiAccent.copy(alpha = if (dark) 0.36f else 0.30f).toCss(),
                aiBorderActive = aiAccent.copy(alpha = if (dark) 0.62f else 0.55f).toCss(),
                aiBg = aiAccent.copy(alpha = if (dark) 0.08f else 0.05f).toCss(),
                aiBgActive = aiAccent.copy(alpha = if (dark) 0.13f else 0.08f).toCss(),
                aiBtnBg = c.onSurface.copy(alpha = if (dark) 0.14f else 0.08f).toCss(),
                aiDanger = c.error.toCss(),
                aiDangerSoft = c.error.copy(alpha = if (dark) 0.18f else 0.08f).toCss(),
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
