package cn.coppea.rssreader

import cn.coppea.rssreader.feature.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun parsesReleaseTagsAndLocations() {
        assertEquals(2, AppUpdater.tagToBuild("V1.02"))
        assertEquals(105, AppUpdater.tagToBuild("V2.05"))
        assertNull(AppUpdater.tagToBuild("v1.02"))
        assertNull(AppUpdater.localBuild(1, "V1.00"))
        assertEquals(3, AppUpdater.localBuild(3, "V1.03"))

        assertEquals(
            "V1.04",
            AppUpdater.parseTagFromLocation("https://github.com/coppea/RSS-Reader/releases/tag/V1.04"),
        )
        assertEquals(
            "https://github.com/coppea/RSS-Reader/releases/download/V1.04/rss-reader-V1.04.apk",
            AppUpdater.downloadUrlFor("V1.04"),
        )
    }
}
