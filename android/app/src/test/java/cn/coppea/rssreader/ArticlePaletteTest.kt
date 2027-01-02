package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticlePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B1 红线验收：ArticlePalette 改为从 miuix 色槽派生后，
 * 27 个 CSS 变量名/数量不变，且取值都是合法 CSS 颜色。
 */
class ArticlePaletteTest {

    private val expectedKeys = listOf(
        "--bg", "--fg", "--tr-fg", "--muted", "--accent", "--quote-bg", "--border", "--code-bg",
        "--pull-bg", "--pull-armed-bg", "--status-fade-start", "--status-fade-mid", "--status-fade-end",
        "--meta-feed-bg", "--tr-border", "--link-border", "--warn-bg", "--warn-fg",
        "--ai-accent", "--ai-accent-soft", "--ai-border", "--ai-border-active", "--ai-bg",
        "--ai-bg-active", "--ai-btn-bg", "--ai-danger", "--ai-danger-soft",
    )

    private val cssColor = Regex("^(#[0-9A-F]{6}|rgba\\(\\d{1,3},\\d{1,3},\\d{1,3},(0|\\d\\.\\d{2})\\))$")

    @Test
    fun keepsAll27CssVariableNamesInOrder() {
        assertEquals(expectedKeys, ArticlePalette.of(false).cssVars().map { it.first })
        assertEquals(expectedKeys, ArticlePalette.of(true).cssVars().map { it.first })
    }

    @Test
    fun lightAndDarkPalettesUseValidCssColors() {
        for (isDark in listOf(false, true)) {
            for ((name, value) in ArticlePalette.of(isDark).cssVars()) {
                assertTrue("$name=$value 不是合法 CSS 颜色", cssColor.matches(value))
            }
        }
    }

    @Test
    fun lightAndDarkDeriveFromMiuixSurfaces() {
        val light = ArticlePalette.of(false).cssVars().toMap()
        val dark = ArticlePalette.of(true).cssVars().toMap()
        // 正文底色保持「浅色纯白 / 深色纯黑」：浅取 miuix background=#FFFFFF，深取 miuix surface=#000000
        assertEquals("#FFFFFF", light["--bg"])
        assertEquals("#000000", dark["--bg"])
        assertNotEquals(light["--fg"], dark["--fg"])
        // 主色来自 miuix primary：浅色 #3482FF、深色 #277AF7
        assertEquals("#3482FF", light["--accent"])
        assertEquals("#277AF7", dark["--accent"])
        // 全透明收尾沿用旧格式 rgba(...,0)，不带小数
        assertEquals("rgba(0,0,0,0)", dark["--status-fade-end"])
        assertEquals("rgba(255,255,255,0)", light["--status-fade-end"])
    }
}
