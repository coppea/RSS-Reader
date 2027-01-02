package cn.coppea.rssreader

import cn.coppea.rssreader.feature.rss.ArticlePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rebuilt reader palette contract: 100% derived from miuix color slots with
 * zero legacy purple `--ai-*`, `--pull-*`, or `--status-fade-*` variables.
 */
class ArticlePaletteTest {

    private val expectedKeys = listOf(
        "--bg", "--fg", "--fg-secondary", "--muted",
        "--accent", "--accent-soft", "--on-accent",
        "--card-bg", "--card-bg-elevated", "--summary-bg", "--summary-border", "--divider",
        "--tr-border", "--link-border", "--warn-bg", "--warn-fg",
    )

    private val cssColor = Regex("^(#[0-9A-F]{6}|rgba\\(\\d{1,3},\\d{1,3},\\d{1,3},(0|\\d\\.\\d{2})\\))$")

    @Test
    fun keepsAll16MiuixCssVariableNamesInOrder() {
        assertEquals(expectedKeys, ArticlePalette.of(false).cssVars().map { it.first })
        assertEquals(expectedKeys, ArticlePalette.of(true).cssVars().map { it.first })
    }

    @Test
    fun lightAndDarkPalettesUseValidCssColorsAndDropLegacyVars() {
        for (isDark in listOf(false, true)) {
            val vars = ArticlePalette.of(isDark).cssVars()
            val names = vars.map { it.first }.toSet()
            assertFalse(names.any { it.startsWith("--ai-") })
            assertFalse(names.any { it.startsWith("--pull-") })
            assertFalse(names.any { it.startsWith("--status-fade-") })
            for ((name, value) in vars) {
                assertTrue("$name=$value 不是合法 CSS 颜色", cssColor.matches(value))
            }
        }
    }

    @Test
    fun lightAndDarkDeriveFromMiuixSurfacesAndPrimary() {
        val light = ArticlePalette.of(false).cssVars().toMap()
        val dark = ArticlePalette.of(true).cssVars().toMap()
        // 正文底色保持浅色纯白 / 深色纯黑
        assertEquals("#FFFFFF", light["--bg"])
        assertEquals("#000000", dark["--bg"])
        assertNotEquals(light["--fg"], dark["--fg"])
        // 主色来自 miuix primary：浅色 #3482FF、深色 #277AF7
        assertEquals("#3482FF", light["--accent"])
        assertEquals("#277AF7", dark["--accent"])
        assertNotEquals(light["--card-bg"], dark["--card-bg"])
        assertNotEquals(light["--bg"], light["--card-bg"])
        assertNotEquals(dark["--bg"], dark["--card-bg"])
        assertNotEquals(light["--card-bg"], light["--card-bg-elevated"])
        assertNotEquals(dark["--card-bg"], dark["--card-bg-elevated"])
        assertEquals("rgba(52,130,255,0.06)", light["--summary-bg"])
        assertEquals("rgba(52,130,255,0.16)", light["--summary-border"])
        assertEquals("rgba(39,122,247,0.14)", dark["--summary-bg"])
        assertEquals("rgba(39,122,247,0.28)", dark["--summary-border"])
        assertNotEquals(light["--summary-bg"], light["--card-bg"])
        assertNotEquals(dark["--summary-bg"], dark["--card-bg"])
    }
}
